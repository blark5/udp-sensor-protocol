package net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.*;
import java.util.Arrays;
import java.util.Objects;

public class UdpReceiver implements Runnable {
    private static final Logger LOG = LoggerFactory.getLogger(UdpReceiver.class);
    private static final Marker CONSOLE = MarkerFactory.getMarker("SERVER_CONSOLE");

    private final DatagramSocket socket;
    private final DatagramPacket packet;
    private final PacketHandler handler;
    private final int maxFailures;
    private volatile boolean stopRequested = false;

    /** The caller must set a socket timeout, otherwise run cannot notice requestStop */
    public UdpReceiver(DatagramSocket socket, int packetSize, int maxFailures, PacketHandler handler) {
        this.socket = Objects.requireNonNull(socket, "socket");
        this.handler = Objects.requireNonNull(handler, "handler");
        if (packetSize <= 0 || packetSize > 65535) throw new IllegalArgumentException("packetSize is invalid.");
        if (maxFailures <= 0) throw new IllegalArgumentException("maxFailures must be positive.");
        this.maxFailures = maxFailures;

        this.packet = new DatagramPacket(new byte[packetSize], packetSize);
    }

    public void requestStop() {
        stopRequested = true;
    }

    /** Gives up only after maxFailures receive errors in a row */
    @Override
    public void run() {
        int failures = 0;
        while (!stopRequested) {
            try {
                socket.receive(packet);
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (stopRequested || socket.isClosed()) return;
                LOG.warn(CONSOLE, "UDP receive failed ({} of {}): {}", ++failures, maxFailures, e.toString());
                if (failures >= maxFailures) throw new UncheckedIOException(e);
                continue;
            }
            failures = 0;
            if (stopRequested) {
                break;
            }
            byte[] data = Arrays.copyOfRange(packet.getData(), packet.getOffset(), packet.getLength() + packet.getOffset());
            SocketAddress address = packet.getSocketAddress();
            handler.handle(data, address);
        }
    }
}
