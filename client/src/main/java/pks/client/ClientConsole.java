package pks.client;

import net.socket.bind.BindConfig;
import protocol.messages.ProtocolMessage.SensorType;
import protocol.messages.SensorKey;
import protocol.messages.SensorPayload;
import protocol.util.ProtocolLimits;

import java.io.EOFException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HexFormat;
import java.util.List;
import java.util.Scanner;

public final class ClientConsole {
    private final Scanner input;

    public ClientConsole(Scanner input) {
        this.input = input;
    }

    public void run(ClientTester tester) {
        try {
            while (true) {
                System.out.println("""
                        1. Configure/start communication
                        2. Add and register a sensor
                        3. List sensors and state
                        4. Enable/disable automatic DATA
                        5. Send custom measurements
                        6. Corrupt next DATA
                        7. End local session
                        8. Register a disconnected sensor again
                        9. Enable/disable console logging
                        10. Stop communication or quit
                        11. Send raw packet as hex (no validation)
                        12. Delete sensor from tester
                        13. Add and register all 4 sensor types (automatic IDs)""");
                try {
                    switch (number("Select operation", 1, 13)) {
                        case 1 -> configure(tester);
                        case 2 -> System.out.println(tester.addAndRegister(readKey()));
                        case 3 -> showSensors(tester.status());
                        case 4 -> {
                            SensorKey key = select(tester, "REGISTERED");
                            System.out.println(tester.setAutomatic(key, yes("Enable automatic DATA?")));
                        }
                        case 5 -> custom(tester);
                        case 6 -> System.out.println(tester.corruptNext(select(tester, "REGISTERED")));
                        case 7 -> System.out.println(tester.endSession(select(tester, null)));
                        case 8 -> System.out.println(tester.registerAgain(select(tester, "DISCONNECTED")));
                        case 9 -> System.out.println(tester.setConsoleLogging(yes("Enable console logging?")));
                        case 10 -> {
                            if (number("1 = stop communication, 2 = quit", 1, 2) == 2) return;
                            System.out.println(tester.stop());
                        }
                        case 11 -> {
                            System.out.println("Enter the entire packet as hex bytes, nothing is added or validated");
                            System.out.println(tester.sendRaw(HexFormat.of().parseHex(line("Packet hex on one line").replaceAll("\\s", ""))));
                        }
                        //todo:refactor
                        case 12 -> System.out.println(tester.deleteSensor(select(tester, null)));
                        case 13 -> {
                            List<SensorKey> keys = tester.status().stream().map(ClientTester.SensorSnapshot::key).toList();
                            if (keys.size() + SensorType.values().length > ClientPolicy.MAX_SENSORS)
                                throw new IllegalStateException("Not enough room for " + SensorType.values().length + " sensors.");
                            for (SensorType type : SensorType.values()) {
                                int id = ProtocolLimits.MIN_SENSOR_ID;
                                while (keys.contains(new SensorKey(type, id))) id++;
                                System.out.println(type.wireName() + ":" + id + " | " + tester.addAndRegister(new SensorKey(type, id)));
                            }
                        }
                        default -> throw new IllegalStateException("Unexpected menu selection.");
                    }
                } catch (RuntimeException e) {
                    System.out.println("Error: " + (e.getMessage() != null ? e.getMessage() : e.toString()));
                }
            }
        } catch (EOFException e) {
            System.out.println("End of input; closing tester.");
        }
    }

    private void configure(ClientTester tester) throws EOFException {
        BindConfig local = BindConfig.fromIp(ip("Local IPv4 (0.0.0.0 binds all interfaces)"), number("Local port (0 chooses an available port)", 0, 65535));
        BindConfig server = BindConfig.fromIp(ip("Server IPv4"), number("Server port", 1, 65535));
        boolean logging = yes("Enable console logging?");
        System.out.println(tester.setConsoleLogging(logging));
        System.out.println(tester.start(local, server));
    }

    private SensorKey readKey() throws EOFException {
        SensorType[] types = SensorType.values();
        for (int i = 0; i < types.length; i++) System.out.println((i + 1) + ". " + types[i].wireName());
        SensorType type = types[number("Sensor type", 1, types.length) - 1];
        return new SensorKey(type, number("Sensor ID", ProtocolLimits.MIN_SENSOR_ID, ProtocolLimits.MAX_SENSOR_ID));
    }

    private SensorKey select(ClientTester tester, String requiredState) throws EOFException {
        List<ClientTester.SensorSnapshot> all = tester.status();
        List<ClientTester.SensorSnapshot> choices = all.stream().filter(s -> requiredState == null || s.state().equals(requiredState)).toList();
        if (choices.isEmpty()) throw new IllegalStateException("No eligible sensors; check option 3.");
        showSensors(choices);
        return choices.get(number("Select sensor number", 1, choices.size()) - 1).key();
    }

    private void showSensors(List<ClientTester.SensorSnapshot> sensors) {
        if (sensors.isEmpty()) System.out.println("No configured sensors.");
        for (int i = 0; i < sensors.size(); i++) {
            ClientTester.SensorSnapshot sensor = sensors.get(i);
            System.out.println((i + 1) + ". " + sensor.key().type().wireName() + ":" + sensor.key().id() + " | " + sensor.state() + " | token=" + sensor.token() + " | auto=" + sensor.automatic() + " | corrupt_next=" + sensor.corruptNext() + " | pending=" + sensor.pendingData() + " | " + sensor.lastEvent());
        }
    }

    private void custom(ClientTester tester) throws EOFException {
        SensorKey key = select(tester, "REGISTERED");
        SensorPayload payload = switch (key.type()) {
            case THERMO_NODE ->
                    new SensorPayload.ThermoNode(decimal("temperature", -50, 60, 1), decimal("humidity", 0, 100, 1), decimal("dew_point", -50, 60, 1), decimal("pressure", 800, 1100, 2));
            case WIND_SENSE ->
                    new SensorPayload.WindSense(decimal("wind_speed", 0, 50, 1), decimal("wind_gust", 0, 70, 1), number("wind_direction", 0, 359), decimal("turbulence", 0, 1, 1));
            case RAIN_DETECT ->
                    new SensorPayload.RainDetect(decimal("rainfall", 0, 500, 1), decimal("soil_moisture", 0, 100, 1), number("flood_risk", 0, 3), number("rain_duration", 0, 60));
            case AIR_QUALITY ->
                    new SensorPayload.AirQuality(number("co2", 300, 5000), decimal("ozone", 0, 500, 1), number("air_quality_index", 0, 500));
        };
        System.out.println(tester.sendCustom(key, payload));
    }

    private String line(String prompt) throws EOFException {
        System.out.print(prompt + ": ");
        System.out.flush();
        if (!input.hasNextLine()) throw new EOFException();
        return input.nextLine().trim();
    }

    private String ip(String prompt) throws EOFException {
        while (true) {
            String value = line(prompt);
            if (BindConfig.isValidIp(value)) return value;
            System.out.println("Enter an IPv4 address with four decimal octets, for example 192.168.1.20.");
        }
    }

    private int number(String prompt, int min, int max) throws EOFException {
        while (true) {
            String text = line(prompt + " [" + min + ".." + max + "]");
            try {
                int value = Integer.parseInt(text);
                if (value >= min && value <= max) return value;
            } catch (NumberFormatException ignored) {
            }
            System.out.println("Enter an integer between " + min + " and " + max + ".");
        }
    }

    private BigDecimal decimal(String name, int min, int max, int scale) throws EOFException {
        while (true) {
            String text = line(name + " [" + min + ".." + max + ", " + scale + " decimal places]");
            try {
                BigDecimal value = new BigDecimal(text);
                if (value.compareTo(BigDecimal.valueOf(min)) >= 0 && value.compareTo(BigDecimal.valueOf(max)) <= 0) {
                    return value.setScale(scale, RoundingMode.UNNECESSARY);
                }
            } catch (NumberFormatException | ArithmeticException ignored) {
            }
            System.out.println("Enter a value in range representable with " + scale + " decimal places; values are never rounded.");
        }
    }

    private boolean yes(String prompt) throws EOFException {
        while (true) {
            String value = line(prompt + " [y/n]");
            if (value.equalsIgnoreCase("y")) return true;
            if (value.equalsIgnoreCase("n")) return false;
            System.out.println("Enter y or n.");
        }
    }
}
