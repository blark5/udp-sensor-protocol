package protocol.util;

import java.util.zip.CRC32;

public final class ChecksumCalculator {
    private ChecksumCalculator() {
    }

    public static int crc32(byte[] data, int off, int len) {
        CRC32 crc = new CRC32();
        crc.update(data, off, len);
        return (int) crc.getValue();
    }
}