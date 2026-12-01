// ProtocolMessage.java
package protocol.messages;

import protocol.util.MessageCheck;

import java.util.Objects;

public sealed interface ProtocolMessage {
    /** Result of handling a message, a suppressed reply never carries a message */
    record Reply(ProtocolMessage message, boolean suppressed){
        public Reply{
            if (suppressed && message != null)
                throw new IllegalArgumentException("A suppressed reply carries no message");
        }
        /** Nothing to send. */
        public static final Reply NONE = new Reply(null, false);
        /** A reply was due but deliberately withheld (ACK suppression). */
        public static final Reply SUPPRESSED = new Reply(null, true);

        public static Reply ofMessage(ProtocolMessage message) {
            return new Reply(message, false);
        }
    }
    enum MessageType {
        REGISTER, ACK, REJECT, DATA, RETRANSMIT, KEEPALIVE;

        public String wireName() {
            return name();
        }
    }

    int sequence();

    SensorType sensorType();

    int sensorId();

    default MessageType type() {
        return switch (this) {
            case Register ignored -> MessageType.REGISTER;
            case Ack ignored -> MessageType.ACK;
            case Reject ignored -> MessageType.REJECT;
            case Data ignored -> MessageType.DATA;
            case Retransmit ignored -> MessageType.RETRANSMIT;
            case Keepalive ignored -> MessageType.KEEPALIVE;
        };
    }

    //todo: refactor stype and sid into sensor key
    record Register(int sequence, SensorType sensorType, int sensorId) implements ProtocolMessage {
        public Register {
            checkHeader(sequence, sensorType, sensorId);
        }
    }

    record Ack(int sequence, SensorType sensorType, int sensorId, int token, int ackFor) implements ProtocolMessage {
        public Ack {
            checkHeader(sequence, sensorType, sensorId);
            MessageCheck.token(token);
            MessageCheck.sequence(ackFor);
        }
    }

    record Reject(int sequence, SensorType sensorType, int sensorId, int ackFor,
                  RejectReason reason) implements ProtocolMessage {
        public Reject {
            checkHeader(sequence, sensorType, sensorId);
            MessageCheck.sequence(ackFor);
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** The sensor type is the payload's type, so it cannot disagree with the payload. */
    record Data(int sequence, int sensorId, int token, SensorPayload payload) implements ProtocolMessage {
        public Data {
            Objects.requireNonNull(payload, "payload");
            checkHeader(sequence, payload.sensorType(), sensorId);
            MessageCheck.token(token);
        }

        @Override
        public SensorType sensorType() {
            return payload.sensorType();
        }
    }

    record Retransmit(int sequence, SensorType sensorType, int sensorId, int token,
                      int ackFor) implements ProtocolMessage {
        public Retransmit {
            checkHeader(sequence, sensorType, sensorId);
            MessageCheck.token(token);
            MessageCheck.sequence(ackFor);
        }
    }

    record Keepalive(int sequence, SensorType sensorType, int sensorId, int token) implements ProtocolMessage {
        public Keepalive {
            checkHeader(sequence, sensorType, sensorId);
            MessageCheck.token(token);
        }
    }

    /** Wire code is the position in this list, so only append new reasons */
    enum RejectReason {
        INVALID_TOKEN, MALFORMED, UNKNOWN_SENSOR, SENSOR_ID_IN_USE, SENSOR_TYPE_MISMATCH, ENDPOINT_MISMATCH, UNEXPECTED_MESSAGE;

        public String wireName() {
            return name();
        }
    }

    private static void checkHeader(int sequence, SensorType sensorType, int sensorId) {

        MessageCheck.sequence(sequence);
        Objects.requireNonNull(sensorType, "sensorType");
        MessageCheck.sensorId(sensorId);
    }

    enum SensorType {
        THERMO_NODE("ThermoNode"),
        WIND_SENSE("WindSense"),
        RAIN_DETECT("RainDetect"),
        AIR_QUALITY("AirQuality");

        private final String wireName;

        SensorType(String wireName) {
            this.wireName = wireName;
        }

        public String wireName() {
            return wireName;
        }
    }
}