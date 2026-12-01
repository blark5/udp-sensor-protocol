package net.socket.bind;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;
import java.util.regex.Pattern;

/** IPv4 address and port to bind or send to */
public record BindConfig(InetAddress address, int port) {
    private static final String OCTET = "(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])";
    private static final Pattern IPV4 = Pattern.compile("(" + OCTET + "\\.){3}" + OCTET);

    public BindConfig {
        Objects.requireNonNull(address, "address is null");
        if (port < 0 || port > 65535) throw new IllegalArgumentException("Invalid port number. Port must be between 0 and 65535.");
        if (!(address instanceof Inet4Address)) throw new IllegalArgumentException("Only ipv4 addresses are supported");
    }

    /** Throws IllegalArgumentException for anything that is not a dotted IPv4 address */
    public static BindConfig fromIp(String ip, int port) {
        if (!isValidIp(ip)) throw new IllegalArgumentException("Invalid IP address format.");
        try {
            return new BindConfig(InetAddress.getByName(ip), port);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Validated IPv4 address could not be parsed: " + ip, e);
        }
    }

    public static boolean isValidIp(String ip) {
        return IPV4.matcher(Objects.requireNonNull(ip, "address is null")).matches();
    }
}
