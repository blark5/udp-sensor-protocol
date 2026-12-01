package net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;
import protocol.MessageTransport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

public final class UdpSender implements Runnable, MessageTransport {
    private static final Logger LOG = LoggerFactory.getLogger(UdpSender.class);
    private static final Marker CONSOLE = MarkerFactory.getMarker("SERVER_CONSOLE");
    private static final Logger MESSAGES = LoggerFactory.getLogger("MESSAGE");

    private interface Item {
    }

    private record Send(byte[] message, String readable, InetSocketAddress peer,
                        SendCallback callback) implements Item {
    }

    private enum Stop implements Item {INSTANCE}

    private final Object lock = new Object();
    private final DatagramSocket socket;
    private final BlockingQueue<Item> queue;
    private boolean accepting = true;
    private boolean started;
    private final Executor callbackExecutor;

    /**
     * @param callbackExecutor runs send callbacks. Should be single-threaded. Shut it down only after the sender thread has finished.
     */
    public UdpSender(DatagramSocket socket, int capacity, Executor callbackExecutor) {
        this.socket = Objects.requireNonNull(socket);
        this.callbackExecutor = Objects.requireNonNull(callbackExecutor);
        if (capacity <= 0 || capacity == Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid sender capacity");
        queue = new ArrayBlockingQueue<>(capacity + 1); // Reserve one slot for Stop.
    }

    /**
     * The caller must not modify {@code message} after this call; the array is sent as-is.
     */
    @Override
    public boolean send(byte[] message, String readable, InetSocketAddress peer, SendCallback callback) {
        Send request = new Send(Objects.requireNonNull(message), Objects.requireNonNull(readable),
                Objects.requireNonNull(peer), callback);
        SendFailure failure = null;
        synchronized (lock) {
            if (!accepting) failure = SendFailure.STOPPED;
            else if (queue.remainingCapacity() <= 1) failure = SendFailure.QUEUE_FULL;
            else queue.add(request);
        }
        if (failure != null) {
            complete(request, failure, 0);
            return false;
        }
        return true;
    }

    public void requestStop() {
        synchronized (lock) {
            if (!accepting) return;
            accepting = false;
            queue.add(Stop.INSTANCE);
        }
    }

    @Override
    public void run() {
        synchronized (lock) {
            if (started) throw new IllegalStateException("Sender can only run once");
            started = true;
        }
        try {
            while (true) {
                Item item = queue.take();
                if (item == Stop.INSTANCE) return;
                transmit((Send) item);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (lock) {
                accepting = false;
            }
            Item item;
            while ((item = queue.poll()) != null) {
                if (item instanceof Send request) complete(request, SendFailure.STOPPED, 0);
            }
        }
    }

    private void transmit(Send request) {
        SendFailure failure = null;
        RuntimeException fatal = null;
        long sentAt = 0;
        try {
            if (request.callback() != null && !request.callback().isCurrent()) {
                failure = SendFailure.OBSOLETE;
            } else {
                socket.send(new DatagramPacket(request.message(), request.message().length, request.peer()));
                sentAt = System.nanoTime();
            }
        } catch (IOException e) {
            failure = socket.isClosed() ? SendFailure.STOPPED : SendFailure.IO_ERROR;
            if (failure == SendFailure.STOPPED) fatal = new UncheckedIOException(e);
        } catch (RuntimeException e) {
            failure = SendFailure.STOPPED;
            fatal = e;
        }
        complete(request, failure, sentAt);
        if (fatal != null) {
            LOG.warn(CONSOLE, "SEND FAILED to {}. Fatal error: {}", request.peer(), fatal.toString());
            requestStop();
            throw fatal;
        }
    }

    private void complete(Send request, SendFailure failure, long sentAt) {
        if (failure == null) MESSAGES.info("SENT to {}: {}", request.peer(), request.readable());
        else MESSAGES.info("NOT SENT ({}) to {}: {}", failure, request.peer(), request.readable());

        SendCallback callback = request.callback();
        if (callback == null) return;
        Runnable task = (failure == null) ? () -> callback.sent(sentAt) : () -> callback.failed(failure);
        try {
            callbackExecutor.execute(task);
        } catch (RejectedExecutionException e) {
            LOG.warn("Callback for {} dropped: callback executor is shut down", request.peer());
        }
    }
}
