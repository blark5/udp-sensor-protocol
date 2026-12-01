package protocol.messages;

import java.util.Objects;

public sealed interface DecodeResult {
    record Decoded(ProtocolMessage message) implements DecodeResult {
        public Decoded {
            Objects.requireNonNull(message, "message");
        }
    }

    record IntegrityFailure(MessageReference reference) implements DecodeResult {
        public IntegrityFailure {
            Objects.requireNonNull(reference, "reference");
        }
    }
    record InvalidMessage(Problem problem, String detail) implements DecodeResult {
        public InvalidMessage {
            Objects.requireNonNull(problem, "problem");
            Objects.requireNonNull(detail, "detail");
        }
    }

    enum Problem {
        DATAGRAM_SIZE, MALFORMED_MESSAGE
    }

    /** Sensor and sequence read from the head of a datagram that failed its checksum, enough to ask for a retransmit */
    record MessageReference(SensorKey key, int seq) {
        public MessageReference {
            Objects.requireNonNull(key, "key");
        }
    }
}