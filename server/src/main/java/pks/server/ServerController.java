package pks.server;

import net.UdpReceiver;
import net.UdpSender;
import net.socket.bind.BindConfig;
import net.socket.bind.UdpSocketException;
import net.socket.bind.UdpSocketFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;
import pks.server.session.SessionManager;
import protocol.messages.SensorKey;
import protocol.util.ProtocolLimits;

import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.*;

public final class ServerController implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(ServerController.class);
    private static final Marker CONSOLE = MarkerFactory.getMarker("SERVER_CONSOLE");
    private final ServerConsole console;
    private final ServerConfig config;
    private Running running;

    public ServerController(ServerConsole console) {
        this(console, ServerConfig.DEFAULT);
    }

    public ServerController(ServerConsole console, ServerConfig config) {
        this.console = Objects.requireNonNull(console);
        this.config = Objects.requireNonNull(config);
    }

    // Called by the console thread. EOF leaves the server stopped.
    public boolean startInteractive() {
        stop();
        while (true) {
            Optional<BindConfig> binding = console.readBindConfig();
            if (binding.isEmpty()) return false;
            try {
                start(binding.get());
                console.showStarted(localAddress());
                return true;
            } catch (UdpSocketException e) {
                console.showStartupFailure(e.getMessage());
                if (e.reason() == UdpSocketException.Reason.CREATE_FAILED) return false;
                console.showMessage("Enter another address and port.");
            } catch (SocketException e) {
                console.showStartupFailure(e.getMessage());
                return false;
            }
        }
    }

    public synchronized void start(BindConfig binding) throws UdpSocketException, SocketException {
        if (isRunning()) throw new IllegalStateException("Server is already running");
        stop();
        DatagramSocket socket = UdpSocketFactory.open(binding);
        try {
            socket.setSoTimeout(config.receiveTimeoutMillis());
            running = new Running(socket, config);
        } catch (SocketException | RuntimeException e) {
            socket.close();
            throw e;
        }
        running.start();
        LOG.info("Server bound to {}", socket.getLocalSocketAddress());
    }

    public synchronized boolean isRunning() {
        return running != null && !running.socket.isClosed();
    }

    public synchronized InetSocketAddress localAddress() {
        if (!isRunning()) throw new IllegalStateException("Server is stopped");
        return (InetSocketAddress) running.socket.getLocalSocketAddress();
    }

    public synchronized List<SensorKey> registeredSensors() {
        return isRunning() ? running.sessions.registeredSensors() : List.of();
    }

    public synchronized boolean suppressNextDataAcks(SensorKey key, int count) {
        return isRunning() && running.sessions.suppressNextDataAcks(key, count);
    }

    public synchronized void stop() {
        if (running == null) return;
        running.stop(config.shutdownTimeoutSeconds());
        running = null;
        LOG.info("Server stopped");
    }

    @Override
    public void close() {
        stop();
    }

    /** Socket, worker threads and sessions of one binding */
    private static final class Running {
        final DatagramSocket socket;
        final UdpReceiver receiver;
        final UdpSender sender;
        final SessionManager sessions;
        final ExecutorService receiverExecutor = Executors.newSingleThreadExecutor();
        final ExecutorService handlerExecutor;
        final ExecutorService senderExecutor = Executors.newSingleThreadExecutor();
        /** Runs send callbacks, single thread, must outlive the sender thread */
        final ExecutorService callbackExecutor = Executors.newSingleThreadExecutor();

        /** Builds everything without starting a thread, executors create their threads on first use */
        Running(DatagramSocket socket, ServerConfig config) {
            this.socket = socket;
            sender = new UdpSender(socket, config.senderQueueCapacity(), callbackExecutor);
            Outbox outbox = new Outbox(sender, ServerCodec.INSTANCE);
            sessions = new SessionManager(outbox);
            handlerExecutor = new ThreadPoolExecutor(config.handlerThreads(), config.handlerThreads(), 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(config.handlerQueueCapacity()), new ThreadPoolExecutor.AbortPolicy());
            receiver = new UdpReceiver(socket, ProtocolLimits.MAX_DATAGRAM_BYTES + 1, config.maxReceiveFailures(), new ServerPacketHandler(ServerCodec.INSTANCE, sessions, outbox, handlerExecutor));
        }

        void start() {
            senderExecutor.execute(() -> runWorker(sender));
            receiverExecutor.execute(() -> runWorker(receiver));
        }

        private void runWorker(Runnable worker) {
            try {
                worker.run();
            } catch (RuntimeException e) {
                LOG.error(CONSOLE, "UDP worker failed, server stopped. Use bind to start it again. Cause: {}", e.toString());
                LOG.error("UDP worker failure", e);
                halt(false);
            }
        }

        /** Stops in order so queued packets and callbacks finish, then forces whatever is left */
        void stop(int timeoutSeconds) {
            try {
                receiver.requestStop();
                await(receiverExecutor, timeoutSeconds);
                await(handlerExecutor, timeoutSeconds);
                sessions.close();
                sender.requestStop();
                await(senderExecutor, timeoutSeconds);
                await(callbackExecutor, timeoutSeconds); // only after the sender thread is done, so no callback is rejected
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted during shutdown");
            } finally {
                halt(true);
            }
        }

        /** Stops everything at once without waiting. A worker failure keeps queued callbacks, stop interrupts them */
        private void halt(boolean interrupt) {
            receiver.requestStop();
            sessions.close();
            sender.requestStop();
            socket.close();
            for (ExecutorService executor : List.of(receiverExecutor, handlerExecutor, senderExecutor, callbackExecutor)) {
                if (interrupt) executor.shutdownNow();
                else executor.shutdown();
            }
        }

        private void await(ExecutorService executor, int timeoutSeconds) throws InterruptedException {
            executor.shutdown();
            if (!executor.awaitTermination(timeoutSeconds, TimeUnit.SECONDS)) {
                LOG.warn("Worker shutdown timed out; closing socket and interrupting remaining work");
                socket.close();
                executor.shutdownNow();
            }
        }
    }
}
