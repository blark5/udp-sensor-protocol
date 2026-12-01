package protocol.util;

import protocol.messages.ProtocolMessage;

final public class ProtocolLimits {
    private ProtocolLimits() {
    }

    /* server
     * sends 4 kinds of messages
     * writes in this order:
     * caps indicates that this changes depending on the client/server
     *  MESSAGE TYPE, seq, sensor type, sensor id length, sensor id:
     *      acK : token, ackfor
     *      ret : token, ackfor
     *      rej : ackfor, reason
     *      keep : token
     *
     *      reg :
     *      data : token, payload
     */
    //mtype bits are not there
    //server can send ack 0, keepalive 10/2,  retransmit 110/6, reject 111/7
    //client can send data 0, reg 10/2, ack 11/3
    /** Number of bits needed to store every value in 0..maxValue (at least 1). */
    private static int bitsFor(int maxValue) {
        return Math.max(Integer.SIZE - Integer.numberOfLeadingZeros(maxValue), 1);
    }

    /** Codes run from 0 to length - 1 so the width must cover length - 1 */
    public static final int SENSOR_TYPE_BITS = bitsFor(ProtocolMessage.SensorType.values().length - 1);
    public static final int REJECT_REASON_BITS = bitsFor(ProtocolMessage.RejectReason.values().length - 1);

    public static final int MIN_SENSOR_ID = 0;
    public static final int MAX_SENSOR_ID = 0x7FF_FFFF;
    /** Sensor id is a 1 or 2 bit length prefix followed by 4, 11 or 27 bits of id */
    public static final int SENSOR_ID_SHORT_BITS = 4;
    public static final int SENSOR_ID_MEDIUM_BITS = 11;
    public static final int SENSOR_ID_LONG_BITS = bitsFor(MAX_SENSOR_ID);
    public static final int MAX_SENSOR_ID_SHORT = (1 << SENSOR_ID_SHORT_BITS) - 1;
    public static final int MAX_SENSOR_ID_MEDIUM = (1 << SENSOR_ID_MEDIUM_BITS) - 1;

    public static final int MIN_SEQUENCE = 0;
    public static final int MAX_SEQUENCE = 7;
    public static final int SEQUENCE_BITS = bitsFor(MAX_SEQUENCE);

    public static final int MIN_TOKEN = 1;
    public static final int MAX_TOKEN = Integer.MAX_VALUE;
    public static final int TOKEN_BITS = bitsFor(MAX_TOKEN);

    public static final int MAX_CRC = 0x7FFFFFFF; //don't change (JSON-side range check for the crc field)
    // binary trailer is a full unsigned CRC-32: 32 bits = 4 bytes (rounded up, never truncated)
    public static final int CRC_BITS = Integer.SIZE;
    public static final int CRC_BYTES = (CRC_BITS + Byte.SIZE - 1) / Byte.SIZE;

    public static final int MIN_DATAGRAM_BYTES = 4;
    public static final int MAX_DATAGRAM_BYTES = 4_095;
}