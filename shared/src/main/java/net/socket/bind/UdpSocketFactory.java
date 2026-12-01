package net.socket.bind;

import java.io.IOException;
import java.net.*;
import java.nio.channels.DatagramChannel;
import java.util.Objects;

public class UdpSocketFactory {
    private UdpSocketFactory() {}

    public static DatagramSocket open(BindConfig config) throws UdpSocketException {
        Objects.requireNonNull(config, "config is null");
        DatagramSocket socket = createUnboundSocket();
        boolean success = false;

        try {
            socket.bind(new InetSocketAddress(config.address(), config.port()));
            success = true;
            return socket;
        } catch (SocketException e) {
            throw diagnoseBindFailure(config.address(), e);
        }finally {
            if (!success) {
                socket.close();
            }
        }
    }
    private static DatagramSocket createUnboundSocket() throws UdpSocketException {
        try {
            return DatagramChannel.open(StandardProtocolFamily.INET).socket();
        } catch (IOException e) {
            throw new UdpSocketException(UdpSocketException.Reason.CREATE_FAILED, "Could not create an unbound socket. ", e);
        }
    }
    private static UdpSocketException diagnoseBindFailure(InetAddress ip, SocketException bindError) {
        try {
            if (!ip.isAnyLocalAddress() && NetworkInterface.getByInetAddress(ip) == null) {
                return new UdpSocketException( UdpSocketException.Reason.ADDRESS_NOT_LOCAL, "Binding failed. The requested address" +
                        " is not currently assigned to a local interface.",  bindError
                );
            }
        } catch (SocketException diagnosticError) {
            bindError.addSuppressed(diagnosticError);
        }

        return new UdpSocketException(UdpSocketException.Reason.BIND_FAILED, "Could not bind to the requested address and port. Requested socket may be already in use.", bindError);
    }
}
