package protocol.codec;

import protocol.messages.DecodeResult;
import protocol.messages.ProtocolMessage;
import protocol.messages.SensorKey;
import protocol.messages.SensorPayload;
import protocol.util.ChecksumCalculator;
import protocol.util.ProtocolLimits;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;


public abstract class BinaryCodec implements ProtocolCodec {
    private static final ProtocolMessage.RejectReason[] REASONS = ProtocolMessage.RejectReason.values();

    @Override
    public byte[] encode(ProtocolMessage message) {
        Objects.requireNonNull(message, "message");
        BitWriter bits = new BitWriter();

        writeMessageType(message.type(), bits);
        bits.write(message.sequence(), ProtocolLimits.SEQUENCE_BITS);
        bits.write(sensorCode(message.sensorType()), ProtocolLimits.SENSOR_TYPE_BITS);
        writeLengthAndID(message.sensorId(), bits);
        switch (message) {
            case ProtocolMessage.Ack ack -> {
                bits.write(ack.token(), ProtocolLimits.TOKEN_BITS);
                bits.write(ack.ackFor(), ProtocolLimits.SEQUENCE_BITS);
            }
            case ProtocolMessage.Reject reject -> {
                bits.write(reject.ackFor(), ProtocolLimits.SEQUENCE_BITS);
                bits.write(writeReasonCode(reject.reason()), ProtocolLimits.REJECT_REASON_BITS);
            }
            case ProtocolMessage.Retransmit request -> {
                bits.write(request.token(), ProtocolLimits.TOKEN_BITS);
                bits.write(request.ackFor(), ProtocolLimits.SEQUENCE_BITS);
            }
            case ProtocolMessage.Keepalive keepalive -> bits.write(keepalive.token(), ProtocolLimits.TOKEN_BITS);
            case ProtocolMessage.Register _ -> {
            }
            case ProtocolMessage.Data data -> {
                bits.write(data.token(), ProtocolLimits.TOKEN_BITS);
                writePayload(data.payload(), bits);
            }
        }
        //todo: avoidable allocation, may refactor later to make crc16 and 32 more interchangable
        byte[] content = bits.finish();
        int crc = ChecksumCalculator.crc32(content, 0, content.length);
        byte[] datagram = Arrays.copyOf(content, content.length + ProtocolLimits.CRC_BYTES);
        datagram[content.length] = (byte) (crc >>> 24);
        datagram[content.length + 1] = (byte) (crc >>> 16);
        datagram[content.length + 2] = (byte) (crc >>> 8);
        datagram[content.length + 3] = (byte) crc;
        return datagram;
    }

    /** Width in bits of a payload as written on the wire */
    protected static int payloadBits(SensorPayload payload) {
        BitWriter bits = new BitWriter();
        writePayload(payload, bits);
        return bits.bitLength();
    }

    private static long ticks(BigDecimal value, int scale, int offset) {
        return value.movePointRight(scale).longValueExact() - offset;
    }

    private static void writePayload(SensorPayload payload, BitWriter bits) {
        switch (payload) {
            case SensorPayload.ThermoNode p -> {
                bits.write(ticks(p.temperature(), 1, -500), 11);
                bits.write(ticks(p.humidity(), 1, 0), 10);
                bits.write(ticks(p.dewPoint(), 1, -500), 11);
                bits.write(ticks(p.pressure(), 2, 80000), 15);
            }
            case SensorPayload.WindSense p -> {
                bits.write(ticks(p.windSpeed(), 1, 0), 9);
                bits.write(ticks(p.windGust(), 1, 0), 10);
                bits.write(p.windDirection(), 9);
                bits.write(ticks(p.turbulence(), 1, 0), 4);
            }
            case SensorPayload.RainDetect p -> {
                bits.write(ticks(p.rainfall(), 1, 0), 13);
                bits.write(ticks(p.soilMoisture(), 1, 0), 10);
                bits.write(p.floodRisk(), 2);
                bits.write(p.rainDuration(), 6);
            }
            case SensorPayload.AirQuality p -> {
                bits.write(p.co2() - 300, 13);
                bits.write(ticks(p.ozone(), 1, 0), 13);
                bits.write(p.airQualityIndex(), 9);
            }
        }
    }


    private static int writeReasonCode(ProtocolMessage.RejectReason reason) {
        for (int i = 0; i < REASONS.length; i++) if (REASONS[i] == reason) return i;
        throw new IllegalArgumentException("Unknown rejection reason");
    }

    /** Writes the type code this role uses and throws for types it never sends */
    public abstract void writeMessageType(ProtocolMessage.MessageType type, BitWriter bits);

    private static void writeLengthAndID(int wireId, BitWriter bits) {
        if (wireId < ProtocolLimits.MIN_SENSOR_ID || wireId > ProtocolLimits.MAX_SENSOR_ID)
            throw new IllegalArgumentException("sensor id out of range: " + wireId);
        if (wireId <= ProtocolLimits.MAX_SENSOR_ID_SHORT) {
            bits.write(0b0, 1);
            bits.write(wireId, ProtocolLimits.SENSOR_ID_SHORT_BITS);
        } else if (wireId <= ProtocolLimits.MAX_SENSOR_ID_MEDIUM) {
            bits.write(0b10, 2);
            bits.write(wireId, ProtocolLimits.SENSOR_ID_MEDIUM_BITS);
        } else {
            bits.write(0b11, 2);
            bits.write(wireId, ProtocolLimits.SENSOR_ID_LONG_BITS);
        }
    }

    private static int sensorCode(ProtocolMessage.SensorType type) {
        return switch (type) {
            case THERMO_NODE -> 0;
            case WIND_SENSE -> 1;
            case RAIN_DETECT -> 2;
            case AIR_QUALITY -> 3;
        };
    }




    private static ProtocolMessage.SensorType sensorType(int code) {
        return switch (code) {
            case 0 -> ProtocolMessage.SensorType.THERMO_NODE;
            case 1 -> ProtocolMessage.SensorType.WIND_SENSE;
            case 2 -> ProtocolMessage.SensorType.RAIN_DETECT;
            case 3 -> ProtocolMessage.SensorType.AIR_QUALITY;
            default ->
                    throw new IllegalArgumentException("Unknown error, could not have possibly read value greater than 3 " + code);
        };
    }


    private static BigDecimal decimal(BitReader bits, int width, int scale, int offset) {
        return BigDecimal.valueOf(bits.read(width) + offset, scale);
    }

    private static ProtocolMessage.RejectReason readReason(int code) {
        if (code >= REASONS.length) throw new IllegalArgumentException("Reserved rejection reason");
        return REASONS[code];
    }

    /** Reads the type code and returns empty when it is unassigned */
    public abstract Optional<ProtocolMessage.MessageType> readMessageType(BitReader bits);

    private static SensorPayload readPayload(BitReader bits, ProtocolMessage.SensorType type) {
        return switch (type) {
            case THERMO_NODE ->
                    new SensorPayload.ThermoNode(decimal(bits, 11, 1, -500), decimal(bits, 10, 1, 0), decimal(bits, 11, 1, -500), decimal(bits, 15, 2, 80000));
            case WIND_SENSE ->
                    new SensorPayload.WindSense(decimal(bits, 9, 1, 0), decimal(bits, 10, 1, 0), (int) bits.read(9), decimal(bits, 4, 1, 0));
            case RAIN_DETECT ->
                    new SensorPayload.RainDetect(decimal(bits, 13, 1, 0), decimal(bits, 10, 1, 0), (int) bits.read(2), (int) bits.read(6));
            case AIR_QUALITY ->
                    new SensorPayload.AirQuality((int) bits.read(13) + 300, decimal(bits, 13, 1, 0), (int) bits.read(9));
        };
    }

    public DecodeResult decode(byte[] datagram) {
        //error in parsing head returns first. crc failure returns 2nd
        Objects.requireNonNull(datagram, "datagram");
        if (datagram.length < ProtocolLimits.MIN_DATAGRAM_BYTES || datagram.length > ProtocolLimits.MAX_DATAGRAM_BYTES)
            return new DecodeResult.InvalidMessage(DecodeResult.Problem.DATAGRAM_SIZE, "Binary datagram must contain " + ProtocolLimits.MIN_DATAGRAM_BYTES + " to " + ProtocolLimits.MAX_DATAGRAM_BYTES + " bytes");
        BitReader bits = new BitReader(datagram, datagram.length - ProtocolLimits.CRC_BYTES);

        // head: message type, seq, sensor type, sensor id, then token for every type but REGISTER and REJECT
        ProtocolMessage.MessageType type;
        int sequence;
        ProtocolMessage.SensorType sensorType;
        int sensorId;
        int token;
        try {
            Optional<ProtocolMessage.MessageType> readType = readMessageType(bits);
            if (readType.isEmpty())
                return new DecodeResult.InvalidMessage(DecodeResult.Problem.MALFORMED_MESSAGE, "Unknown message type");
            type = readType.get();
            sequence = (int) bits.read(ProtocolLimits.SEQUENCE_BITS);
            sensorType = sensorType((int) bits.read(ProtocolLimits.SENSOR_TYPE_BITS));
            sensorId = readId(bits);
            boolean hasToken = type != ProtocolMessage.MessageType.REGISTER && type != ProtocolMessage.MessageType.REJECT;
            token = hasToken ? (int) bits.read(ProtocolLimits.TOKEN_BITS) : 0;
        } catch (IllegalArgumentException ignored) {
            return new DecodeResult.InvalidMessage(DecodeResult.Problem.MALFORMED_MESSAGE, "Error when parsing message head. Malformed fields");
        }

        if (!matchingCRC32(datagram))
            return new DecodeResult.IntegrityFailure(new DecodeResult.MessageReference(new SensorKey(sensorType, sensorId), sequence));

        try {
            ProtocolMessage message = switch (type) {
                case REGISTER -> new ProtocolMessage.Register(sequence, sensorType, sensorId);
                case ACK ->
                        new ProtocolMessage.Ack(sequence, sensorType, sensorId, token, (int) bits.read(ProtocolLimits.SEQUENCE_BITS));
                case REJECT ->
                        new ProtocolMessage.Reject(sequence, sensorType, sensorId, (int) bits.read(ProtocolLimits.SEQUENCE_BITS), readReason((int) bits.read(ProtocolLimits.REJECT_REASON_BITS)));
                case DATA ->
                        new ProtocolMessage.Data(sequence, sensorId, token, readPayload(bits, sensorType));
                case RETRANSMIT ->
                        new ProtocolMessage.Retransmit(sequence, sensorType, sensorId, token, (int) bits.read(ProtocolLimits.SEQUENCE_BITS));
                case KEEPALIVE -> new ProtocolMessage.Keepalive(sequence, sensorType, sensorId, token);
            };
            bits.requireEnd();
            return new DecodeResult.Decoded(message);
        } catch (IllegalArgumentException | ArithmeticException e) {
            return new DecodeResult.InvalidMessage(DecodeResult.Problem.MALFORMED_MESSAGE, Objects.requireNonNullElse(e.getMessage(), "Malformed binary message"));
        }
    }
    private boolean matchingCRC32(byte[] datagram) {
        int contentBytes = datagram.length - ProtocolLimits.CRC_BYTES;
        //todo: hardcoded to accept crc32 only
        int crcReceived = ((datagram[contentBytes] & 0xff) << 24) | ((datagram[contentBytes + 1] & 0xff) << 16)
                | (datagram[contentBytes + 2] & 0xff) << 8 | (datagram[contentBytes + 3] & 0xff);
        return crcReceived == ChecksumCalculator.crc32(datagram, 0, contentBytes);
    }
    private static int readId(BitReader bits) throws IllegalArgumentException {
        // id limit : code for it, how many bits to read
        //id < 16 : 0, read 4 next bits
        // id < 2048 : 10, read 11 next bits
        // id < 134 217 728 : 11, readd 27 next bits
        int lengthFirst = (int) bits.read(1);
        if (lengthFirst == 0) return (int) bits.read(ProtocolLimits.SENSOR_ID_SHORT_BITS);
        int lengthSecond = (int) bits.read(1);
        if (lengthSecond == 0) return (int) bits.read(ProtocolLimits.SENSOR_ID_MEDIUM_BITS);
        return (int) bits.read(ProtocolLimits.SENSOR_ID_LONG_BITS);
    }
}