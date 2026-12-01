package protocol.util;

import static protocol.util.ProtocolLimits.*;

public class MessageCheck {
    public static void sensorId(int value) {
        requireRange("sensor_id", value, MIN_SENSOR_ID, MAX_SENSOR_ID);
    }

    public static void sequence(int value) {
        requireRange("seq", value, MIN_SEQUENCE, MAX_SEQUENCE);
    }

    public static void token(int value) {
        requireRange("token", value, MIN_TOKEN, MAX_TOKEN);
    }

    public static int nextSequence(int current) {
        sequence(current);
        return current == MAX_SEQUENCE ? MIN_SEQUENCE : current + 1;
    }

    private static void requireRange(String name, int value, int min, int max) {
        if (value < min || value > max)
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);

    }
}
