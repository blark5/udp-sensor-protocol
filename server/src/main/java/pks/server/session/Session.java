package pks.server.session;

import protocol.messages.ProtocolMessage;
import protocol.messages.SensorKey;
import protocol.util.MessageCheck;
import protocol.util.ProtocolLimits;

import java.net.InetSocketAddress;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;

final class  Session {
    final SensorKey key;
    final int token;
    final InetSocketAddress peer;
    final long registeredAtNanos;
    final ProtocolMessage.Ack registrationAck;

    SessionPhase phase = SessionPhase.ACTIVE;
    long deadlineNanos;
    int sentProbes;
    int failedProbeSends; //locally failed unsent probes
    private final AtomicInteger sequence = new AtomicInteger(ProtocolLimits.MIN_SEQUENCE);
    int suppressedDataAcks;

    volatile PendingProbe pendingProbe;
    ScheduledFuture<?> timeout;

    Session(SensorKey key, int token, InetSocketAddress peer, long now, int registrationSequence) {

        this.key = key;
        this.token = token;
        this.peer = peer;
        this.registeredAtNanos = now;

        this.registrationAck = new ProtocolMessage.Ack(takeSequence(), key.type(), key.id(), token, registrationSequence);
    }

    /** Forgets unanswered and failed probes once the sensor has shown it is alive */
    void resetProbes() {
        sentProbes = 0;
        failedProbeSends = 0;
    }

    int takeSequence() {
        return sequence.getAndUpdate(MessageCheck::nextSequence); // wraps 7 -> 0; raw increment overflows the 3-bit field
    }

    static final class PendingProbe {
        final int sequence;
        boolean acknowledged;

        PendingProbe(int sequence) {
            this.sequence = sequence;
        }
    }

    enum SessionPhase {
        ACTIVE,
        IDLE
    }
}
