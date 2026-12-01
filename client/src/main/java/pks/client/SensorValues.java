package pks.client;


import protocol.messages.ProtocolMessage;
import protocol.messages.SensorPayload;

import java.math.BigDecimal;
import java.util.Random;

final class SensorValues {
    private final Random random = new Random();
//todo: should not have these values hardcoded everywhere in my programy
    SensorPayload randomPayload(ProtocolMessage.SensorType type) {
        return switch (type) {
            case THERMO_NODE ->
                    new SensorPayload.ThermoNode(decimal(-500, 600, 1), decimal(0, 1000, 1), decimal(-500, 600, 1), decimal(80000, 110000, 2));
            case WIND_SENSE ->
                    new SensorPayload.WindSense(decimal(0, 500, 1), decimal(0, 700, 1), integer(0, 359), decimal(0, 10, 1));
            case RAIN_DETECT ->
                    new SensorPayload.RainDetect(decimal(0, 5000, 1), decimal(0, 1000, 1), integer(0, 3), integer(0, 60));
            case AIR_QUALITY -> new SensorPayload.AirQuality(integer(300, 5000), decimal(0, 5000, 1), integer(0, 500));
        };
    }

    private int integer(int min, int max) {
        return min + random.nextInt(max - min + 1);
    }

    private BigDecimal decimal(int minTicks, int maxTicks, int scale) {
        return BigDecimal.valueOf(integer(minTicks, maxTicks), scale);
    }
}
