package protocol.messages;


import protocol.util.PayloadCheck;

import java.math.BigDecimal;

public sealed interface SensorPayload {
    ProtocolMessage.SensorType sensorType();

    record ThermoNode(BigDecimal temperature, BigDecimal humidity, BigDecimal dewPoint,
                      BigDecimal pressure) implements SensorPayload {

        public ThermoNode {
            temperature = PayloadCheck.decimal(temperature, -50, 60, 1, "temperature");
            humidity = PayloadCheck.decimal(humidity, 0, 100, 1, "humidity");
            dewPoint = PayloadCheck.decimal(dewPoint, -50, 60, 1, "dew_point");
            pressure = PayloadCheck.decimal(pressure, 800, 1100, 2, "pressure");
        }

        @Override
        public ProtocolMessage.SensorType sensorType() {
            return ProtocolMessage.SensorType.THERMO_NODE;
        }
    }

    record WindSense(BigDecimal windSpeed, BigDecimal windGust, int windDirection,
                     BigDecimal turbulence) implements SensorPayload {

        public WindSense {
            windSpeed = PayloadCheck.decimal(windSpeed, 0, 50, 1, "wind_speed");
            windGust = PayloadCheck.decimal(windGust, 0, 70, 1, "wind_gust");
            PayloadCheck.integer(windDirection, 0, 359, "wind_direction");
            turbulence = PayloadCheck.decimal(turbulence, 0, 1, 1, "turbulence");
        }

        @Override
        public ProtocolMessage.SensorType sensorType() {
            return ProtocolMessage.SensorType.WIND_SENSE;
        }
    }

    record RainDetect(BigDecimal rainfall, BigDecimal soilMoisture, int floodRisk,
                      int rainDuration) implements SensorPayload {

        public RainDetect {
            rainfall = PayloadCheck.decimal(rainfall, 0, 500, 1, "rainfall");
            soilMoisture = PayloadCheck.decimal(soilMoisture, 0, 100, 1, "soil_moisture");
            PayloadCheck.integer(floodRisk, 0, 3, "flood_risk");
            PayloadCheck.integer(rainDuration, 0, 60, "rain_duration");
        }

        @Override
        public ProtocolMessage.SensorType sensorType() {
            return ProtocolMessage.SensorType.RAIN_DETECT;
        }
    }

    record AirQuality(int co2, BigDecimal ozone, int airQualityIndex) implements SensorPayload {

        public AirQuality {
            PayloadCheck.integer(co2, 300, 5000, "co2");
            ozone = PayloadCheck.decimal(ozone, 0, 500, 1, "ozone");
            PayloadCheck.integer(airQualityIndex, 0, 500, "air_quality_index");
        }

        @Override
        public ProtocolMessage.SensorType sensorType() {
            return ProtocolMessage.SensorType.AIR_QUALITY;
        }
    }
}