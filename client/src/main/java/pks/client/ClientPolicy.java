package pks.client;

import java.util.concurrent.TimeUnit;

final class ClientPolicy {
    private ClientPolicy() {}

    static final long AUTO_INTERVAL = TimeUnit.SECONDS.toNanos(10);
    static final long ACK_TIMEOUT = TimeUnit.SECONDS.toNanos(3);
    static final long INACTIVITY_TIMEOUT = TimeUnit.SECONDS.toNanos(30);
    static final int MAX_TRANSMISSIONS = 3;
    static final int SCAN_MILLIS = 100;
    static final int SHUTDOWN_MILLIS = 2000;
    static final int COMMAND_TIMEOUT_SECONDS = 5;
    static final int MAX_SENSORS = 128;
    static final int MAX_RECEIVE_FAILURES = 3;
}
