package pks.server.session;

import java.util.concurrent.TimeUnit;

final class SessionPolicy {
    private SessionPolicy() {
    }

    static final long IDLE_NANOS = TimeUnit.SECONDS.toNanos(15);
    static final long PROBE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);
    static final int MAX_UNANSWERED_PROBES = 3;
    static final int MAX_FAILED_PROBE_SENDS = 3;
    static final long REGISTRATION_RETRY_NANOS = TimeUnit.SECONDS.toNanos(9);
}