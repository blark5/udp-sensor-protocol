package pks.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import protocol.MessageTransport;
import protocol.codec.ProtocolCodec;
import protocol.messages.ProtocolMessage;
import protocol.util.MessageFormatter;

import java.net.InetSocketAddress;
import java.util.Objects;

/** Encodes messages with the injected codec and passes them to the transport */
public final class Outbox {
    private static final Logger LOG = LoggerFactory.getLogger(Outbox.class);

    private final MessageTransport transport;
    private final ProtocolCodec codec;

    public Outbox(MessageTransport transport, ProtocolCodec codec) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    public boolean send(ProtocolMessage message, InetSocketAddress peer) {
        return send(message, peer, null);
    }

    /** Returns true if the transport accepted the datagram */
    public boolean send(ProtocolMessage message, InetSocketAddress peer, MessageTransport.SendCallback callback) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(peer, "peer");
        byte[] bytes;
        try {
            bytes = codec.encode(message);
        } catch (RuntimeException e) {
            LOG.warn("Encoding failed for {}", message, e);
            if (callback != null) callback.failed(MessageTransport.SendFailure.IO_ERROR);
            return false;
        }
        return transport.send(bytes, MessageFormatter.format(message, bytes), peer, callback);
    }
}
