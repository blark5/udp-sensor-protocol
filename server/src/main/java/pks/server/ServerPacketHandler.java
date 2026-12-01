package pks.server;

import net.PacketHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;
import pks.server.session.SessionManager;
import protocol.codec.ProtocolCodec;
import protocol.messages.DecodeResult;
import protocol.messages.ProtocolMessage.Reply;
import protocol.util.MessageFormatter;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

public final class ServerPacketHandler implements PacketHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ServerPacketHandler.class);
    private static final Logger MESSAGES = LoggerFactory.getLogger("MESSAGE");
    private static final Marker CONSOLE = MarkerFactory.getMarker("SERVER_CONSOLE");
    private final ProtocolCodec codec;
    private final SessionManager sessions;
    private final Outbox outbox;
    private final Executor executor;

    /** The executor runs the processing so the receiver thread only reads the socket */
    public ServerPacketHandler(ProtocolCodec codec, SessionManager sessions, Outbox outbox, Executor executor) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** Queues the packet for processing and drops it when the queue is full */
    @Override
    public void handle(byte[] data, SocketAddress address) {
        if (!(address instanceof InetSocketAddress peer)) return;
        try {
            executor.execute(() -> process(data, peer));
        } catch (RejectedExecutionException e) {
            LOG.warn("Handler queue full or stopping; dropped packet from {}", peer);
        }
    }

    /** Runs on an executor thread. Never throws. */
    private void process(byte[] data, InetSocketAddress peer) {
        try {
            switch (codec.decode(data)) {
                case DecodeResult.Decoded result -> {
                    Reply reply = sessions.handle(result.message(), peer);
                    String readable = MessageFormatter.format(result.message(), data);
                    if (reply.suppressed()) MESSAGES.info(CONSOLE, "RECEIVED from {} [ACK SUPPRESSED]: {}", peer, readable);
                    else MESSAGES.info("RECEIVED from {}: {}", peer, readable);
                    send(reply, peer);
                }
                case DecodeResult.IntegrityFailure result -> {
                    logInvalid(data, peer);
                    LOG.warn(CONSOLE, "Checksum failure from {}", peer);
                    send(sessions.requestRetransmission(result.reference(), peer), peer);
                }
                case DecodeResult.InvalidMessage result -> {
                    logInvalid(data, peer);
                    LOG.warn(CONSOLE, "Invalid packet from {}: {} ({})", peer, result.problem(), result.detail());
                }
            }
        } catch (RuntimeException e) {
            LOG.error("Could not process packet from {}", peer, e);
        }
    }

    private void send(Reply reply, InetSocketAddress peer) {
        if (reply.message() != null) outbox.send(reply.message(), peer);
    }

    private void logInvalid(byte[] data, InetSocketAddress peer) {
        MESSAGES.info(CONSOLE, "RECEIVED invalid packet from {}: {}", peer, MessageFormatter.raw(data));
    }
}
