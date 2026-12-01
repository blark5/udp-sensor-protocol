package protocol.util;

import protocol.messages.ProtocolMessage;
import protocol.messages.SensorPayload;

import java.math.BigDecimal;
import java.util.HexFormat;

/** Builds the one line JSON shaped log text for a message without a JSON library */
public final class MessageFormatter {
    private static final HexFormat HEX = HexFormat.of();

    private MessageFormatter() {
    }

    /** The decoded message followed by the exact bytes that were sent or received. */
    public static String format(ProtocolMessage message, byte[] wire) {
        StringBuilder out = new StringBuilder(160 + wire.length * 2);
        out.append('{');
        text(out, "type", message.type().wireName());
        number(out, "seq", message.sequence());
        text(out, "sensor_type", message.sensorType().wireName());
        number(out, "sensor_id", message.sensorId());
        switch (message) {
            case ProtocolMessage.Register _ -> {
            }
            case ProtocolMessage.Ack m -> {
                number(out, "token", m.token());
                number(out, "ack_for", m.ackFor());
            }
            case ProtocolMessage.Reject m -> {
                number(out, "ack_for", m.ackFor());
                text(out, "reason", m.reason().wireName());
            }
            case ProtocolMessage.Retransmit m -> {
                number(out, "token", m.token());
                number(out, "ack_for", m.ackFor());
            }
            case ProtocolMessage.Keepalive m -> number(out, "token", m.token());
            case ProtocolMessage.Data m -> {
                number(out, "token", m.token());
                payload(out, m.payload());
            }
        }
        hex(out, wire);
        return out.append('}').toString();
    }

    /** For datagrams that could not be decoded into a message. */
    public static String raw(byte[] wire) {
        StringBuilder out = new StringBuilder(20 + wire.length * 2).append('{');
        hex(out, wire);
        return out.append('}').toString();
    }

    private static void payload(StringBuilder out, SensorPayload payload) {
        switch (payload) {
            case SensorPayload.ThermoNode p -> {
                number(out, "temperature", p.temperature());
                number(out, "humidity", p.humidity());
                number(out, "dew_point", p.dewPoint());
                number(out, "pressure", p.pressure());
            }
            case SensorPayload.WindSense p -> {
                number(out, "wind_speed", p.windSpeed());
                number(out, "wind_gust", p.windGust());
                number(out, "wind_direction", p.windDirection());
                number(out, "turbulence", p.turbulence());
            }
            case SensorPayload.RainDetect p -> {
                number(out, "rainfall", p.rainfall());
                number(out, "soil_moisture", p.soilMoisture());
                number(out, "flood_risk", p.floodRisk());
                number(out, "rain_duration", p.rainDuration());
            }
            case SensorPayload.AirQuality p -> {
                number(out, "co2", p.co2());
                number(out, "ozone", p.ozone());
                number(out, "air_quality_index", p.airQualityIndex());
            }
        }
    }

    private static void hex(StringBuilder out, byte[] wire) {
        key(out, "wire_hex");
        out.append('"');
        HEX.formatHex(out, wire); // appends straight into the builder, no intermediate String
        out.append('"');
    }

    private static void key(StringBuilder out, String name) {
        if (out.length() > 1) out.append(',');
        out.append('"').append(name).append("\":");
    }

    private static void text(StringBuilder out, String name, String value) {
        key(out, name);
        out.append('"').append(value).append('"');
    }

    private static void number(StringBuilder out, String name, int value) {
        key(out, name);
        out.append(value);
    }

    private static void number(StringBuilder out, String name, BigDecimal value) {
        key(out, name);
        out.append(value.toPlainString());
    }
}
