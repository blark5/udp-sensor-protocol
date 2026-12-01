package pks.client;

import protocol.codec.BinaryCodec;
import protocol.codec.BitReader;
import protocol.codec.BitWriter;
import protocol.messages.ProtocolMessage;
import protocol.messages.ProtocolMessage.MessageType;
import protocol.util.ProtocolLimits;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Client side of the binary protocol
 * Sends DATA 0, REGISTER 10, ACK 11 and receives ACK 0, KEEPALIVE 10, RETRANSMIT 110, REJECT 111
 */
public final class ClientCodec extends BinaryCodec {
    public static final ClientCodec INSTANCE = new ClientCodec();

    private ClientCodec() {
    }

    @Override
    public void writeMessageType(MessageType type, BitWriter bits) {
        switch (type) {
            case DATA -> bits.write(0b0, 1);
            case REGISTER -> bits.write(0b10, 2);
            case ACK -> bits.write(0b11, 2);
            default -> throw new IllegalArgumentException("Client cannot send " + type);
        }
    }

    @Override
    public Optional<MessageType> readMessageType(BitReader bits) {
        if (bits.read(1) == 0) return Optional.of(MessageType.ACK);
        if (bits.read(1) == 0) return Optional.of(MessageType.KEEPALIVE);
        return Optional.of(bits.read(1) == 0 ? MessageType.RETRANSMIT : MessageType.REJECT);
    }

    /**
     * Flips one random bit in the CRC or payload bytes at the end of an encoded DATA datagram
     * The payload byte count is rounded down so the header is never touched
     */
    public byte[] corrupt(byte[] encoded, ProtocolMessage.Data message) {
        return corrupt(encoded, message, ThreadLocalRandom.current());
    }

    /** Same as above with a given source of randomness */
    public byte[] corrupt(byte[] encoded, ProtocolMessage.Data message, RandomGenerator random) {
        Objects.requireNonNull(encoded, "encoded");
        int payloadBytes = payloadBits(message.payload()) / Byte.SIZE;
        int windowBits = (ProtocolLimits.CRC_BYTES + payloadBytes) * Byte.SIZE;
        return flipBitFromEnd(encoded, random.nextInt(windowBits));
    }

    /** Copy of the datagram with one bit flipped, counted from the last bit */
    static byte[] flipBitFromEnd(byte[] datagram, int bitFromEnd) {
        if (bitFromEnd < 0 || bitFromEnd >= datagram.length * Byte.SIZE)
            throw new IllegalArgumentException("Bit " + bitFromEnd + " is outside the datagram");
        byte[] copy = datagram.clone();
        copy[copy.length - 1 - bitFromEnd / Byte.SIZE] ^= (byte) (1 << (bitFromEnd % Byte.SIZE));
        return copy;
    }
}
