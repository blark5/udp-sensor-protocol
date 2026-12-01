package protocol;

import java.net.InetSocketAddress;

//todo:
public interface MessageTransport {
    boolean send(byte[] message, String readable, InetSocketAddress destination, SendCallback callback);

    enum SendFailure {
        QUEUE_FULL, IO_ERROR, STOPPED, OBSOLETE
    }

    interface SendCallback {
        boolean isCurrent();

        void sent(long sentAtNanos);

        void failed(SendFailure reason);
    }
}