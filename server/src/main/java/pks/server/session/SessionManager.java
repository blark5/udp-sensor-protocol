package pks.server.session;

import pks.server.Outbox;
import protocol.MessageTransport.SendCallback;
import protocol.MessageTransport.SendFailure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;

import protocol.messages.DecodeResult;
import protocol.messages.ProtocolMessage;
import protocol.messages.ProtocolMessage.Reply;
import protocol.util.MessageCheck;
import protocol.util.ProtocolLimits;
import protocol.messages.SensorKey;

import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static protocol.messages.ProtocolMessage.RejectReason.*;


//todo: better lock
//todo: possible : thread affinity - executors[Math.floorMod(key.hashCode(), n)] with n single-threaded executors. to keep one sensor handling by one thread only
public final class SessionManager implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SessionManager.class);
    private static final Marker CONSOLE = MarkerFactory.getMarker("SERVER_CONSOLE");

    private final ConcurrentHashMap<SensorKey, Session> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<SensorKey, Integer> keyToken = new ConcurrentHashMap<>();

    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1);
    private final SecureRandom random = new SecureRandom();
    private final Outbox outbox;

    private final AtomicInteger rejectionSequence = new AtomicInteger(ProtocolLimits.MIN_SEQUENCE);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public SessionManager(Outbox outbox) {
        this.outbox = outbox;
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    /** Returns the finished reply, NONE when nothing is sent and SUPPRESSED when an ack was withheld */
    public Reply handle(ProtocolMessage message, InetSocketAddress peer) {
        if (closed.get()) return Reply.NONE;

        return switch (message) {
            case ProtocolMessage.Register request -> register(request, peer);
            case ProtocolMessage.Data data -> withSession(data, data.token(), peer, session -> receiveData(session, data));
            case ProtocolMessage.Ack ack -> withSession(ack, ack.token(), peer, session -> receiveAck(session, ack));
            default -> reject(message, UNEXPECTED_MESSAGE);
        };
    }

    private Reply register(ProtocolMessage.Register request, InetSocketAddress peer) {
        SensorKey key = SensorKey.of(request);
        long now = System.nanoTime();
        // created once; it only goes into the map if this call wins the key
        Session fresh = new Session(key, newToken(), peer, now, request.sequence());

        for (int attempt = 0; attempt < 3; attempt++) {
            Session old;

            synchronized (fresh) {
                old = sessions.putIfAbsent(key, fresh);
                if (old == null) {
                    if (closed.get()) { // close() may have already gone through the map
                        sessions.remove(key, fresh);
                        return Reply.NONE;
                    }
                    Integer oldToken = keyToken.get(fresh.key); //is it safe?
                    if (oldToken == null) {
                        LOG.info(CONSOLE, "Sensor registration:{}:{} NEW", key.type().wireName(), key.id());
                        keyToken.put(fresh.key, fresh.token);
                    } else{
                        LOG.info(CONSOLE, "Sensor registration:{}:{} RETURNING (old token {}, new token {})", key.type().wireName(), key.id(), oldToken, fresh.token);
                        keyToken.put(fresh.key, fresh.token);
                    }
                    schedule(fresh, now + SessionPolicy.IDLE_NANOS);
                }
            } // fresh is unlocked before old is locked

            if (old == null) {
                LOG.info("SENSOR REGISTERED: {}:{}", key.type().wireName(), key.id());
                return Reply.ofMessage(fresh.registrationAck);
            }

            synchronized (old) {
                if (current(old)) {
                    return isRetry(old, request, peer, now) ? Reply.ofMessage(old.registrationAck) : reject(request, SENSOR_ID_IN_USE);
                }
            }

            if (closed.get()) return Reply.NONE;
            // old was removed between putIfAbsent and taking its lock: try again
        }
        return reject(request, SENSOR_ID_IN_USE);
    }

    private static boolean isRetry(Session old, ProtocolMessage.Register request, InetSocketAddress peer, long now) {
        return old.peer.equals(peer) && old.registrationAck.ackFor() == request.sequence() && now - old.registeredAtNanos < SessionPolicy.REGISTRATION_RETRY_NANOS;
    }


    /** Finds and checks the session of a message, then runs the action on it with the session lock held */
    private Reply withSession(ProtocolMessage message, int token, InetSocketAddress peer, Function<Session, Reply> action) {
        Session session = sessions.get(SensorKey.of(message));
        if (session == null) return reject(message, UNKNOWN_SENSOR);
        if (!session.peer.equals(peer)) return reject(message, ENDPOINT_MISMATCH);
        if (session.token != token) return reject(message, INVALID_TOKEN);
        synchronized (session) {
            if (!current(session)) {
                return closed.get() ? Reply.NONE : reject(message, UNKNOWN_SENSOR); // removed after the lookup
            }
            return action.apply(session);
        }
    }

    private Reply receiveData(Session session, ProtocolMessage.Data data) {
        session.phase = Session.SessionPhase.ACTIVE;
        session.resetProbes();
        session.pendingProbe = null;

        schedule(session, System.nanoTime() + SessionPolicy.IDLE_NANOS);

        if (session.suppressedDataAcks > 0) {
            session.suppressedDataAcks--;
            return Reply.SUPPRESSED;
        }

        return Reply.ofMessage(new ProtocolMessage.Ack(session.takeSequence(), data.sensorType(), data.sensorId(), session.token, data.sequence()));
    }

    private Reply receiveAck(Session session, ProtocolMessage.Ack ack) {
        Session.PendingProbe probe = session.pendingProbe;
        if (probe != null && !probe.acknowledged && probe.sequence == ack.ackFor()) {
            probe.acknowledged = true;
            session.resetProbes();
        }
        return Reply.NONE;
    }

    private Reply reject(ProtocolMessage message, ProtocolMessage.RejectReason reason) {
        int sequence = rejectionSequence.getAndUpdate(MessageCheck::nextSequence);
        return Reply.ofMessage(new ProtocolMessage.Reject(sequence, message.sensorType(), message.sensorId(), message.sequence(), reason));
    }

    public Reply requestRetransmission(DecodeResult.MessageReference reference, InetSocketAddress peer) {
        SensorKey key = reference.key();
        Session session = sessions.get(key);
        if (session == null || !session.peer.equals(peer)) return Reply.NONE;
        // no lock needed, takeSequence is atomic and the session can end right after any check anyway
        if (!current(session)) return Reply.NONE;
        return Reply.ofMessage(new ProtocolMessage.Retransmit(session.takeSequence(), key.type(), key.id(), session.token, reference.seq()));
    }

    public boolean suppressNextDataAcks(SensorKey key, int count) {
        if (count < 0) throw new IllegalArgumentException("Negative ACK count");
        Session session = sessions.get(key);
        if (session == null) return false;
        synchronized (session) {
            if (!current(session)) return false;

            session.suppressedDataAcks = count;
            return true;
        }
    }

    public List<SensorKey> registeredSensors() {
        return List.copyOf(sessions.keySet());
    }

    // timer helpers also run with lock held
    private void schedule(Session session, long deadline) {
        cancelTimer(session);
        session.deadlineNanos = deadline;
        try {
            session.timeout = scheduler.schedule(() -> onDeadlineSafely(session, deadline), Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException e) {
            session.timeout = null;
        }
    }


    private void cancelTimer(Session session) {
        if (session.timeout != null) session.timeout.cancel(false);
        session.timeout = null;
    }

    /** A failed timer drops the session so the sensor can register again instead of staying in use forever */
    private void onDeadlineSafely(Session session, long expectedDeadline) {
        try {
            onDeadline(session, expectedDeadline);
        } catch (RuntimeException e) {
            synchronized (session) {
                cancelTimer(session);
                sessions.remove(session.key, session);
            }
            LOG.error(CONSOLE, "Timer failed, SENSOR DISCONNECTED: {}:{} ({})", session.key.type().wireName(), session.key.id(), e.toString());
            LOG.error("Timer failure", e);
        }
    }

    private void onDeadline(Session session, long expectedDeadline) {
        Session.PendingProbe probe = null;
        boolean becameIdle = false;
        boolean disconnected;
        boolean probeTimedOut;

        synchronized (session) {
            if (!current(session) || session.timeout == null || session.deadlineNanos != expectedDeadline) return;

            if (System.nanoTime() - expectedDeadline < 0) {
                schedule(session, expectedDeadline);
                return;
            }

            cancelTimer(session);

            // judged on the probe that was outstanding when the deadline hit, not on the one created below
            Session.PendingProbe previous = session.pendingProbe;
            probeTimedOut = previous != null && !previous.acknowledged;

            disconnected = session.sentProbes >= SessionPolicy.MAX_UNANSWERED_PROBES || session.failedProbeSends >= SessionPolicy.MAX_FAILED_PROBE_SENDS;

            if (disconnected) {
                sessions.remove(session.key, session);
            } else {
                becameIdle = session.phase == Session.SessionPhase.ACTIVE;
                session.phase = Session.SessionPhase.IDLE;

                probe = new Session.PendingProbe(session.takeSequence());
                session.pendingProbe = probe;

            }
        }
        if (probeTimedOut) {
            LOG.info(CONSOLE, "ACK TIMEOUT: no response: peer {}", session.peer);
        }
        if (disconnected) {
            LOG.info(CONSOLE, "SENSOR DISCONNECTED: {}:{}", session.key.type().wireName(), session.key.id());
            return;
        }

        if (becameIdle) {
            LOG.info(CONSOLE, "SENSOR IDLE: {}:{}", session.key.type().wireName(), session.key.id());
        }

        outbox.send(new ProtocolMessage.Keepalive(probe.sequence, session.key.type(), session.key.id(), session.token), session.peer, new ProbeCallback(session, probe));
    }

    private boolean current(Session session) {
        return !closed.get() && sessions.get(session.key) == session;
    }

    private boolean current(Session session, Session.PendingProbe probe) {
        return current(session) && session.pendingProbe == probe;
    }

    private int newToken() {
        return (int) random.nextLong(ProtocolLimits.MIN_TOKEN, (long) ProtocolLimits.MAX_TOKEN + 1);
    }

    private final class ProbeCallback implements SendCallback {
        private final Session session;
        private final Session.PendingProbe probe;

        ProbeCallback(Session session, Session.PendingProbe probe) {
            this.session = session;
            this.probe = probe;
        }

        @Override
        public boolean isCurrent() {
            return current(session, probe);
        }

        @Override
        public void sent(long sentAtNanos) {
            synchronized (session) {
                if (!current(session, probe)) return;

                if (!probe.acknowledged) {
                    session.sentProbes++;
                }

                schedule(session, sentAtNanos + SessionPolicy.PROBE_INTERVAL_NANOS);
            }
        }

        @Override
        public void failed(SendFailure reason) {
            //LOG.warn(CONSOLE, "Outgoing packet to {} rejected locally: {} - {}", peer, failure, message);
            if (reason == SendFailure.STOPPED) {
                SessionManager.this.close();
                return;
            }

            synchronized (session) {
                if (!current(session, probe) || reason == SendFailure.OBSOLETE) return;
                session.failedProbeSends++;
                session.pendingProbe = null;

                // QUEUE_FULL or IO_ERROR - retry
                schedule(session, System.nanoTime() + SessionPolicy.PROBE_INTERVAL_NANOS);
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        for (Session s : sessions.values()) {
            synchronized (s) {
                cancelTimer(s);
            }
        }
        sessions.clear();
        scheduler.shutdownNow();
    }
}