package net.socket.bind;

public class UdpSocketException extends Exception {
    public enum Reason {
        CREATE_FAILED,
        BIND_FAILED,
        ADDRESS_NOT_LOCAL
    }

    private final Reason reason;

    public UdpSocketException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}