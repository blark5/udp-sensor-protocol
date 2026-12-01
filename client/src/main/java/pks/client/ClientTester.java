package pks.client;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.filter.ThresholdFilter;
import net.socket.bind.BindConfig;
import net.socket.bind.UdpSocketFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import protocol.messages.DecodeResult;
import protocol.messages.ProtocolMessage;
import protocol.messages.SensorKey;
import protocol.messages.SensorPayload;
import protocol.util.MessageFormatter;
import protocol.util.ProtocolLimits;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
//todo: logging to console
public final class ClientTester implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(ClientTester.class);
    private static final Logger MESSAGES = LoggerFactory.getLogger("MESSAGE");
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledFuture<?> timer;
    private final ClientCodec codec = ClientCodec.INSTANCE;
    private final SensorValues values = new SensorValues();
    private final Map<SensorKey, SensorState> sensors = new HashMap<>();

    private DatagramSocket socket;
    private InetSocketAddress server;
    private Thread receiver;
    private boolean closed;

    public ClientTester() {
        timer = worker.scheduleWithFixedDelay(this::scanSafely, ClientPolicy.SCAN_MILLIS, ClientPolicy.SCAN_MILLIS, TimeUnit.MILLISECONDS);
        LOG.info("TESTER | Tester started");
    }

    public String start(BindConfig local, BindConfig destination) {
        if (destination.port() == 0 || destination.address().isAnyLocalAddress())
            throw new IllegalArgumentException("Server must have a nonzero port and a destination IPv4 address");

        return call(() -> {
            stopOnWorker();
            socket = UdpSocketFactory.open(local);
            server = new InetSocketAddress(destination.address(), destination.port());
            DatagramSocket runSocket = socket;
            receiver = new Thread(() -> receive(runSocket), "tester-receiver");
            receiver.start();
            String result = "Communication started: local " + socket.getLocalSocketAddress() + ", server " + server;
            LOG.info("TESTER | {}", result);
            return result;
        });
    }

    public String stop() {
        return call(() -> {
            stopOnWorker();
            return "Communication stopped; sensor info retained";
        });
    }

    public String addAndRegister(SensorKey key) {
        return call(() -> {
            requireCommunication();
            if (sensors.containsKey(key))
                throw new IllegalArgumentException("Sensor already exists; use register again.");
            if (sensors.size() >= ClientPolicy.MAX_SENSORS) throw new IllegalStateException("Sensor limit reached.");
            SensorState sensor = new SensorState(key);
            sensors.put(key, sensor);
            register(sensor);
            return sensor.lastEvent;
        });
    }

    public String registerAgain(SensorKey key) {
        return call(() -> {
            requireCommunication();
            SensorState sensor = sensor(key);
            if (sensor.registration != SensorState.Registration.DISCONNECTED)
                throw new IllegalStateException("End the current session before registering again.");

            register(sensor);
            return sensor.lastEvent;
        });
    }

    public String setAutomatic(SensorKey key, boolean enabled) {
        return call(() -> {
            SensorState sensor = registered(key);
            if (enabled && !sensor.automatic) sensor.nextAutomatic = System.nanoTime() + ClientPolicy.AUTO_INTERVAL;
            sensor.automatic = enabled;
            event(sensor, "Automatic DATA " + (enabled ? "enabled" : "disabled") + "; KEEPALIVE replies remain enabled.");
            return sensor.lastEvent;
        });
    }

    public String sendCustom(SensorKey key, SensorPayload payload) {
        return call(() -> {
            SensorState sensor = registered(key);
            if (payload.sensorType() != key.type())
                throw new IllegalArgumentException("Payload type does not match sensor.");
            return newData(sensor, new ProtocolMessage.Data(sensor.takeSequence(), key.id(), sensor.token, payload));
        });
    }

    public String sendRaw(byte[] bytes) {
        return call(() -> {
            requireCommunication();
            try {
                socket.send(new DatagramPacket(bytes, bytes.length, server));
                MESSAGES.info("TESTER | SENT RAW locally to {}: {}", server, MessageFormatter.raw(bytes));
                return "Raw packet sent locally (" + bytes.length + " bytes); no automatic retries.";
            } catch (IOException e) {
                MESSAGES.warn("TESTER | RAW SEND FAILED to {}: {} ({})", server, MessageFormatter.raw(bytes), e.getMessage());
                return "Raw send failed: " + e.getMessage();
            }
        });
    }

    public String corruptNext(SensorKey key) {
        return call(() -> {
            SensorState sensor = registered(key);
            sensor.corruptNext = true;
            event(sensor, "Next new DATA will have one CRC or payload bit flipped.");
            return sensor.lastEvent;
        });
    }

    public String endSession(SensorKey key) {
        return call(() -> {
            SensorState sensor = sensor(key);
            disconnect(sensor, "Local session ended; registration required.");
            return sensor.lastEvent;
        });
    }
    public String deleteSensor(SensorKey key) {
        return call(() -> {
            SensorState sensor = sensor(key);
            disconnect(sensor, "Sensor deleted from tester.");
            sensors.remove(key);
            return sensor.lastEvent;
        });
    }

    //this exists so i don't pass mutable sensorState to console
    public record SensorSnapshot(SensorKey key, String state, Integer token, boolean automatic, boolean corruptNext,
                                 int pendingData, String lastEvent) {
    }

    public List<SensorSnapshot> status() {
        return call(() -> {
            List<SensorSnapshot> result = new ArrayList<>();
            for (SensorState sensor : sensors.values()) {
                result.add(new SensorSnapshot(sensor.key, sensor.registration.name(), sensor.token, sensor.automatic, sensor.corruptNext, sensor.pendingData.size(), sensor.lastEvent));
            }
            result.sort(Comparator.comparing((SensorSnapshot s) -> s.key().type().wireName()).thenComparingInt(s -> s.key().id()));
            return List.copyOf(result);
        });
    }

    public String setConsoleLogging(boolean enabled) {
        return call(() -> {
            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            var appender = context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender("CONSOLE");
            if (appender == null) throw new IllegalStateException("console appender missing, check xml");
            for (var filter : appender.getCopyOfAttachedFiltersList()) {
                if (filter instanceof ThresholdFilter threshold) threshold.setLevel(enabled ? "INFO" : "OFF");
            }
            LOG.info("TESTER | Console logging {}", enabled ? "enabled" : "disabled");
            return "Console logging " + (enabled ? "enabled." : "disabled.");
        });
    }

    private void register(SensorState sensor) {
        ProtocolMessage.Register message = new ProtocolMessage.Register(sensor.takeSequence(), sensor.key.type(), sensor.key.id());
        sensor.pendingRegistration = new SensorState.PendingRegistration(message, codec.encode(message));
        sensor.registration = SensorState.Registration.REGISTERING;
        event(sensor, "Registration requested.");
        transmitRegistration(sensor);
    }

    private void transmitRegistration(SensorState sensor) {
        SensorState.PendingRegistration pending = sensor.pendingRegistration;
        Long sentAt = send(pending.message, pending.bytes, pending.transmissions == 0 ? "REGISTER" : "REGISTER retry");
        if (sentAt == null) {
            disconnect(sensor, "Registration failed: local send error");
            return;
        }
        pending.transmissions++;
        pending.deadline = sentAt + ClientPolicy.ACK_TIMEOUT;
    }

    private String newData(SensorState sensor, ProtocolMessage.Data message) {
        SensorState.PendingData pending = new SensorState.PendingData(message, codec.encode(message));
        sensor.pendingData.put(message.sequence(), pending);
        byte[] outgoing = pending.cleanBytes;
        boolean corrupt = sensor.corruptNext;
        if (corrupt) {
            outgoing = codec.corrupt(pending.cleanBytes, message);
            sensor.corruptNext = false;
        }
        boolean sent = transmitData(sensor, pending, outgoing, corrupt ? "DATA corrupted" : "DATA");
        return sent ? "DATA seq=" + message.sequence() + " sent; awaiting ACK." : "DATA seq=" + message.sequence() + " discarded after local send failure.";
    }

    private boolean transmitData(SensorState sensor, SensorState.PendingData pending, byte[] bytes, String description) {
        if (pending.transmissions >= ClientPolicy.MAX_TRANSMISSIONS) return false;
        Long sentAt = send(pending.message, bytes, description + " transmission=" + (pending.transmissions + 1));
        if (sentAt == null) {
            sensor.pendingData.remove(pending.message.sequence());
            event(sensor, "DATA discarded after local send failure, seq=" + pending.message.sequence());
            return false;
        }
        pending.transmissions++;
        pending.deadline = sentAt + ClientPolicy.ACK_TIMEOUT;
        return true;
    }

    private Long send(ProtocolMessage message, byte[] bytes, String description) {
        try {
            socket.send(new DatagramPacket(bytes, bytes.length, server));
            long sentAt = System.nanoTime();
            MESSAGES.info("{} | SENT locally to {} [{}]: {}", source(SensorKey.of(message)), server, description, MessageFormatter.format(message, bytes));
            return sentAt;
        } catch (IOException e) {
            MESSAGES.warn("{} | SEND FAILED to {} [{}]: {} ({})", source(SensorKey.of(message)), server, description, MessageFormatter.format(message, bytes), e.getMessage());
            return null;
        }
    }

    private void receive(DatagramSocket runSocket) {
        byte[] buffer = new byte[ProtocolLimits.MAX_DATAGRAM_BYTES + 1];
        int failures = 0;
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (!runSocket.isClosed()) {
            try {
                packet.setLength(buffer.length);
                runSocket.receive(packet);
                failures = 0;
                byte[] copy = Arrays.copyOf(buffer, packet.getLength());
                InetSocketAddress peer = (InetSocketAddress) packet.getSocketAddress();
                worker.execute(() -> {
                    if (socket == runSocket) process(copy, peer);
                });
            } catch (IOException e) {
                if (runSocket.isClosed()) return;
                LOG.warn("TESTER | UDP receive failed: {}", e.getMessage());
                if (++failures >= ClientPolicy.MAX_RECEIVE_FAILURES) {
                    runSocket.close();
                    try {
                        worker.execute(() -> {
                            if (socket == runSocket) stopOnWorker();
                        });
                    } catch (RejectedExecutionException ignored) {}
                    return;
                }
            } catch (RejectedExecutionException ignored) {
                return;
            }
        }
    }

    private void process(byte[] bytes, InetSocketAddress peer) {
        try {
            if (!peer.equals(server)) {
                LOG.warn("TESTER | Ignored datagram from unconfigured endpoint {}", peer);
                return;
            }
            DecodeResult result = codec.decode(bytes);
            //todo: add retransmission request
            if (!(result instanceof DecodeResult.Decoded(ProtocolMessage message))) {
                MESSAGES.info("TESTER | RECEIVED invalid packet from {}: {}", peer, MessageFormatter.raw(bytes));
                LOG.warn("TESTER | Rejected invalid datagram from {}: {}", peer, result);
                return;
            }
            SensorKey key = SensorKey.of(message);
            MESSAGES.info("{} | RECEIVED from {}: {}", source(key), peer, MessageFormatter.format(message, bytes));
            SensorState sensor = sensors.get(key);
            if (sensor == null) return;
            switch (message) {
                case ProtocolMessage.Ack ack -> acknowledge(sensor, ack);
                case ProtocolMessage.Reject reject -> reject(sensor, reject);
                case ProtocolMessage.Retransmit retransmit -> retransmit(sensor, retransmit);
                case ProtocolMessage.Keepalive keepalive -> keepalive(sensor, keepalive);
                default -> LOG.warn("{} | Ignored unexpected server message: {}", source(key), message.type());
            }
        } catch (RuntimeException e) {
            LOG.warn("TESTER | Could not process datagram from {}: {}", peer, e.toString());
        }
    }

    private void acknowledge(SensorState sensor, ProtocolMessage.Ack ack) {
        SensorState.PendingRegistration registration = sensor.pendingRegistration;
        if (sensor.registration == SensorState.Registration.REGISTERING && registration != null && registration.transmissions > 0 && ack.ackFor() == registration.message.sequence()) {
            sensor.pendingRegistration = null;
            sensor.registration = SensorState.Registration.REGISTERED;
            sensor.token = ack.token();
            sensor.automatic = true;
            sensor.lastServerContact = System.nanoTime();
            sensor.nextAutomatic = sensor.lastServerContact + ClientPolicy.AUTO_INTERVAL;
            event(sensor, "SENSOR REGISTERED; automatic DATA enabled.");
        } else if (authenticated(sensor, ack.token()) && sensor.pendingData.remove(ack.ackFor()) != null) {
            sensor.lastServerContact = System.nanoTime();
            event(sensor, "DATA acknowledged, seq=" + ack.ackFor());
        }
    }

    private void keepalive(SensorState sensor, ProtocolMessage.Keepalive keepalive) {
        if (!authenticated(sensor, keepalive.token())) return;
        sensor.lastServerContact = System.nanoTime();
        ProtocolMessage.Ack ack = new ProtocolMessage.Ack(sensor.takeSequence(), sensor.key.type(), sensor.key.id(), sensor.token, keepalive.sequence());
        send(ack, codec.encode(ack), "KEEPALIVE reply");
    }

    private void retransmit(SensorState sensor, ProtocolMessage.Retransmit request) {
        if (!authenticated(sensor, request.token())) return;
        SensorState.PendingData pending = sensor.pendingData.get(request.ackFor());
        if (pending == null) return;
        if (pending.transmissions >= ClientPolicy.MAX_TRANSMISSIONS) {
            event(sensor, "RETRANSMIT limit reached; retaining final ACK deadline, seq=" + pending.message.sequence());
            return;
        }
        transmitData(sensor, pending, pending.cleanBytes, "DATA retransmission requested by server");
    }

    private void reject(SensorState sensor, ProtocolMessage.Reject rejection) {
        if (sensor.pendingRegistration != null && sensor.pendingRegistration.message.sequence() == rejection.ackFor()) {
            disconnect(sensor, "Registration rejected: " + rejection.reason().wireName());
            return;
        }
        if (sensor.registration != SensorState.Registration.REGISTERED || sensor.pendingData.remove(rejection.ackFor()) == null)
            return;
        switch (rejection.reason()) {
            case INVALID_TOKEN, UNKNOWN_SENSOR, ENDPOINT_MISMATCH, SENSOR_TYPE_MISMATCH ->
                    disconnect(sensor, "Session invalid: " + rejection.reason() + "; registration required.");
            default -> event(sensor, "DATA rejected, seq=" + rejection.ackFor() + ": " + rejection.reason());
        }
    }

    private void scanSafely() {
        for (SensorState sensor : sensors.values()) {
            try {
                scan(sensor, System.nanoTime());
            } catch (RuntimeException e) {
                LOG.warn("{} | Timer operation failed: {}", source(sensor.key), e.toString());
            }
        }
    }

    private void scan(SensorState sensor, long now) {
        SensorState.PendingRegistration registration = sensor.pendingRegistration;
        if (registration != null && now - registration.deadline >= 0) {
            if (registration.transmissions >= ClientPolicy.MAX_TRANSMISSIONS) {
                disconnect(sensor, "no ACK after three registration transmissions");
            } else {
                transmitRegistration(sensor);
            }
        }
        if (sensor.registration != SensorState.Registration.REGISTERED) return;
        if (now - sensor.lastServerContact >= ClientPolicy.INACTIVITY_TIMEOUT) {
            disconnect(sensor, "SENSOR DISCONNECTED: no valid server ACK or KEEPALIVE for 30 seconds.");
            return;
        }

        for (SensorState.PendingData pending : new ArrayList<>(sensor.pendingData.values())) {
            if (now - pending.deadline < 0) continue;
            if (pending.transmissions >= ClientPolicy.MAX_TRANSMISSIONS) {
                sensor.pendingData.remove(pending.message.sequence());
                event(sensor, "DATA discarded after final ACK timeout, seq=" + pending.message.sequence());
            } else {
                transmitData(sensor, pending, pending.cleanBytes, "DATA ACK-timeout retransmission");
            }
        }
        if (sensor.automatic && now - sensor.nextAutomatic >= 0) {
            sensor.nextAutomatic = now + ClientPolicy.AUTO_INTERVAL;
            newData(sensor, new ProtocolMessage.Data(sensor.takeSequence(), sensor.key.id(), sensor.token, values.randomPayload(sensor.key.type())));
        }
    }

    private boolean authenticated(SensorState sensor, int token) {
        return sensor.registration == SensorState.Registration.REGISTERED && sensor.token != null && sensor.token == token;
    }

    private SensorState sensor(SensorKey key) {
        SensorState sensor = sensors.get(key);
        if (sensor == null) throw new IllegalArgumentException("Unknown sensor.");
        return sensor;
    }

    private SensorState registered(SensorKey key) {
        requireCommunication();
        SensorState sensor = sensor(key);
        if (sensor.registration != SensorState.Registration.REGISTERED)
            throw new IllegalStateException("Sensor is not registered.");
        return sensor;
    }

    private void requireCommunication() {
        if (socket == null || socket.isClosed())
            throw new IllegalStateException("Configure/start communication first.");
    }

    private void disconnect(SensorState sensor, String reason) {
        sensor.registration = SensorState.Registration.DISCONNECTED;
        sensor.token = null;
        sensor.automatic = false;
        sensor.corruptNext = false;
        sensor.pendingRegistration = null;
        sensor.pendingData.clear();
        sensor.nextAutomatic = 0;
        sensor.lastServerContact = 0;
        event(sensor, reason);
    }

    private void event(SensorState sensor, String message) {
        sensor.lastEvent = message;
        LOG.info("{} | {}", source(sensor.key), message);
    }

    private static String source(SensorKey key) {
        return "TESTER:" + key.type().wireName() + ":" + key.id();
    }

    private void stopOnWorker() {
        if (socket != null) socket.close();
        socket = null;
        server = null;
        if (receiver != null) {
            try {
                receiver.join(ClientPolicy.SHUTDOWN_MILLIS);
                if (receiver.isAlive()) LOG.warn("TESTER | Receiver did not finish within shutdown timeout.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            receiver = null;
        }
        for (SensorState sensor : sensors.values()) disconnect(sensor, "Communication stopped; local session cleared.");
        LOG.info("TESTER | Communication stopped");
    }

    // The console waits only for a short command/snapshot, never for user input on the worker.
    private <T> T call(Callable<T> action) {
        if (closed) throw new IllegalStateException("Tester is closed.");
        Future<T> future = worker.submit(action);
        try {
            return future.get(ClientPolicy.COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            future.cancel(false);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for tester.", e);
        } catch (TimeoutException e) {
            future.cancel(false);
            throw new IllegalStateException("Tester is busy; command outcome may be unknown. Check status.", e);
        } catch (ExecutionException e) {
            LOG.warn("TESTER | Command failed: {}", e.getCause().toString());
            if (e.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(e.getCause().getMessage(), e.getCause());
        }
    }

    @Override
    public void close() {
        if (closed) return;
        timer.cancel(false);
        try {
            stop();
        } finally {
            closed = true;
            worker.shutdown();
            try {
                if (!worker.awaitTermination(ClientPolicy.SHUTDOWN_MILLIS, TimeUnit.MILLISECONDS)) worker.shutdownNow();
            } catch (InterruptedException e) {
                worker.shutdownNow();
                Thread.currentThread().interrupt();
            }
            LOG.info("TESTER | Tester closed");
        }
    }
}
