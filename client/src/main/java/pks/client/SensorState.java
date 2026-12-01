package pks.client;

import protocol.messages.ProtocolMessage;
import protocol.messages.SensorKey;
import protocol.util.MessageCheck;
import protocol.util.ProtocolLimits;

import java.util.HashMap;
import java.util.Map;

final class SensorState {
    enum Registration {DISCONNECTED, REGISTERING, REGISTERED}

    final SensorKey key;
    Registration registration = Registration.DISCONNECTED;
    Integer token;
    int nextSequence = ProtocolLimits.MIN_SEQUENCE;
    boolean automatic;
    boolean corruptNext;
    long nextAutomatic;
    long lastServerContact;
    String lastEvent = "Configured";
    PendingRegistration pendingRegistration;
    final Map<Integer, PendingData> pendingData = new HashMap<>();

    SensorState(SensorKey key) {
        this.key = key;
    }

    boolean sequenceInUse(int sequence) {
        return pendingData.containsKey(sequence) || (pendingRegistration != null && pendingRegistration.message.sequence() == sequence);
    }

    int takeSequence() {
        int first = nextSequence;
        do {
            int candidate = nextSequence;
            nextSequence = MessageCheck.nextSequence(candidate);
            if (!sequenceInUse(candidate)) return candidate;
        } while (nextSequence != first);
        throw new IllegalStateException("Sequence space exhausted; wait for pending messages to finish.");
    }

    static final class PendingRegistration {
        final ProtocolMessage.Register message;
        final byte[] bytes;
        int transmissions;
        long deadline;

        PendingRegistration(ProtocolMessage.Register message, byte[] bytes) {
            this.message = message;
            this.bytes = bytes;
        }
    }

    static final class PendingData {
        final ProtocolMessage.Data message;
        final byte[] cleanBytes;
        int transmissions;
        long deadline;

        PendingData(ProtocolMessage.Data message, byte[] cleanBytes) {
            this.message = message;
            this.cleanBytes = cleanBytes;
        }
    }
}
