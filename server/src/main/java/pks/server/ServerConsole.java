package pks.server;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.filter.EvaluatorFilter;
import ch.qos.logback.core.filter.Filter;
import ch.qos.logback.core.spi.FilterReply;
import net.socket.bind.BindConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import protocol.messages.SensorKey;

import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Scanner;

public final class ServerConsole {
    private final Scanner scanner;
    private final PrintStream out;

    public ServerConsole(Scanner scanner) {
        this(scanner, System.out);
    }

    public ServerConsole(Scanner scanner, PrintStream out) {
        this.scanner = scanner;
        this.out = out;
    }

    public void showMessage(String message) {
        out.println(message);
    }
    public void showStartupFailure(String message) {
        out.println("Could not start server: " + message);
    }
    public void showStarted(InetSocketAddress address) {
        out.println("Server listening on " + address.getAddress().getHostAddress() + ":" + address.getPort());
    }

    public Optional<BindConfig> readBindConfig() {
        Optional<String> ip = readIp();
        if (ip.isEmpty()) return Optional.empty();
        OptionalInt port = readNumber("Enter port (Enter or 0 chooses an available port):", 0, 65535, 0);
        return port.isEmpty() ? Optional.empty() : Optional.of(BindConfig.fromIp(ip.get(), port.getAsInt()));
    }

    private Optional<String> readIp() {
        while (true) {
            out.println("Enter IPv4 address (Enter uses 0.0.0.0):");
            if (!scanner.hasNextLine()) return Optional.empty();
            String ip = scanner.nextLine().trim();
            if (ip.isEmpty()) return Optional.of("0.0.0.0");
            if (BindConfig.isValidIp(ip)) return Optional.of(ip);
            out.println("Enter a valid IPv4 address.");
        }
    }

    public void run(ServerController server) {
        while (true) {
            out.println("Commands: sensors, suppress, logging, bind, quit");
            if (!scanner.hasNextLine()) return;
            switch (scanner.nextLine().trim().toLowerCase(java.util.Locale.ROOT)) {
                case "sensors" -> showSensors(server.registeredSensors());
                case "suppress" -> suppress(server);
                case "logging" -> {
                    OptionalInt choice = readNumber("1 = all logs to console, 0 = console events only:", 0, 1, -1);
                    if (choice.isPresent()) out.println(setConsoleLogging(choice.getAsInt() == 1));
                }
                case "bind" -> {
                    if (!server.startInteractive()) return;
                }
                case "quit" -> {
                    return;
                }
                default -> out.println("Unknown command.");
            }
        }
    }

    private List<SensorKey> showSensors(List<SensorKey> sensors) {
        List<SensorKey> sorted = sensors.stream().sorted(Comparator.comparing((SensorKey key) -> key.type().wireName()).thenComparingInt(SensorKey::id)).toList();
        if (sorted.isEmpty()) out.println("No registered sensors.");
        for (int i = 0; i < sorted.size(); i++) {
            SensorKey key = sorted.get(i);
            out.println((i + 1) + ". " + key.type().wireName() + ":" + key.id());
        }
        return sorted;
    }

    private void suppress(ServerController server) {
        List<SensorKey> sensors = showSensors(server.registeredSensors());
        if (sensors.isEmpty()) return;
        OptionalInt selection = readNumber("Select sensor number:", 1, sensors.size(), -1);
        if (selection.isEmpty()) return;
        OptionalInt count = readNumber("Number of DATA ACKs to suppress (0 cancels suppression):", 0, Integer.MAX_VALUE, -1);
        if (count.isEmpty()) return;
        SensorKey key = sensors.get(selection.getAsInt() - 1);
        out.println(server.suppressNextDataAcks(key, count.getAsInt()) ? "Suppression set to " + count.getAsInt() + " DATA ACKs." : "That sensor is no longer registered.");
    }

    /** Enabled sends every log line to the terminal too, disabled keeps only SERVER_CONSOLE lines. The file always gets everything */
    private static String setConsoleLogging(boolean enabled) {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) return "Logback is not active, console logging unchanged.";
        Appender<ILoggingEvent> appender = context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender("ASYNC_CONSOLE");
        if (appender == null) return "ASYNC_CONSOLE appender missing, check logback.xml.";
        boolean changed = false;
        for (Filter<ILoggingEvent> filter : appender.getCopyOfAttachedFiltersList()) {
            if (filter instanceof EvaluatorFilter<ILoggingEvent> markerFilter) {
                markerFilter.setOnMismatch(enabled ? FilterReply.NEUTRAL : FilterReply.DENY);
                changed = true;
            }
        }
        if (!changed) return "Marker filter missing on ASYNC_CONSOLE, check logback.xml.";
        return enabled ? "Console logging on, all log lines go to the terminal and the file." : "Console logging off, only console events go to the terminal.";
    }

    private OptionalInt readNumber(String prompt, int min, int max, int defaultValue) {
        while (true) {
            out.println(prompt);
            if (!scanner.hasNextLine()) return OptionalInt.empty();
            String input = scanner.nextLine().trim();
            if (input.isEmpty() && defaultValue >= min) return OptionalInt.of(defaultValue);
            try {
                int value = Integer.parseInt(input);
                if (value >= min && value <= max) return OptionalInt.of(value);
            } catch (NumberFormatException ignored) {
            }
            out.println("Enter an integer between " + min + " and " + max + ".");
        }
    }
}
