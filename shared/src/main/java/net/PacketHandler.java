package net;

import java.net.SocketAddress;

public interface PacketHandler{
     void handle(byte[] data, SocketAddress address);
}
