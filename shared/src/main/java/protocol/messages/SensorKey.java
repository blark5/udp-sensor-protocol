package protocol.messages;

import protocol.util.MessageCheck;

import java.util.Objects;

/** Identity of a sensor: its type together with its id. */
public record SensorKey(ProtocolMessage.SensorType type, int id) {
    public SensorKey {
        Objects.requireNonNull(type, "type");
        MessageCheck.sensorId(id);
    }

    public static SensorKey of(ProtocolMessage message) {
        return new SensorKey(message.sensorType(), message.sensorId());
    }
}
