package pks.server;

public record ServerConfig(int handlerThreads, int handlerQueueCapacity, int senderQueueCapacity,
                           int receiveTimeoutMillis, int maxReceiveFailures, int shutdownTimeoutSeconds) {
    public static final ServerConfig DEFAULT = new ServerConfig(2, 256, 256, 250, 3, 5);

    public ServerConfig {
        if (handlerThreads <= 0 || handlerQueueCapacity <= 0 || senderQueueCapacity <= 0 || senderQueueCapacity == Integer.MAX_VALUE || receiveTimeoutMillis <= 0 || maxReceiveFailures <= 0 || shutdownTimeoutSeconds <= 0) {
            throw new IllegalArgumentException("Server settings must be positive");
        }
    }
}
