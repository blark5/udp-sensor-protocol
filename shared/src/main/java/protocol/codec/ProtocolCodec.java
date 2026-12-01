package protocol.codec;

import protocol.messages.DecodeResult;
import protocol.messages.ProtocolMessage;

public interface ProtocolCodec {
    byte[] encode(ProtocolMessage message);

    DecodeResult decode(byte[] datagram);
}