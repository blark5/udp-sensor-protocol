package pks.server;

import protocol.codec.BinaryCodec;
import protocol.codec.BitReader;
import protocol.codec.BitWriter;
import protocol.messages.ProtocolMessage.MessageType;

import java.util.Optional;

/**
 * Server side of the binary protocol
 * Sends ACK 0, KEEPALIVE 10, RETRANSMIT 110, REJECT 111 and receives DATA 0, REGISTER 10, ACK 11
 */
public final class ServerCodec extends BinaryCodec {
    public static final ServerCodec INSTANCE = new ServerCodec();

    private ServerCodec() {
    }

    @Override
    public void writeMessageType(MessageType type, BitWriter bits) {
        switch (type) {
            case ACK -> bits.write(0b0, 1);
            case KEEPALIVE -> bits.write(0b10, 2);
            case RETRANSMIT -> bits.write(0b110, 3);
            case REJECT -> bits.write(0b111, 3);
            default -> throw new IllegalArgumentException("Server cannot send " + type);
        }
    }

    @Override
    public Optional<MessageType> readMessageType(BitReader bits) {
        if (bits.read(1) == 0) return Optional.of(MessageType.DATA);
        return Optional.of(bits.read(1) == 0 ? MessageType.REGISTER : MessageType.ACK);
    }
}
