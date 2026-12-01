package protocol.codec;

import java.io.ByteArrayOutputStream;

/**single use helper. don't reuse after finish (the buffer will contain stale bytes from previous writes)*/
public final class BitWriter {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private int current;
    private int used;
    //todo:  make sure 32 bits is our max attempted write width
    /** writes value into width bits
     * width < 1 || width > 32 || value < 0 || value >= (1L << width) otherwise illegalArgEx*/
    public void write(long value, int width) {
        if (width < 1 || width > 32 || value < 0 || value >= (1L << width))
            throw new IllegalArgumentException("Value does not fit an unsigned " + width + "-bit field");
        for (int bit = width - 1; bit >= 0; bit--) {
            current = current << 1 | (int) (value >>> bit & 1);
            if (++used == 8) {
                bytes.write(current);
                current = 0;
                used = 0;
            }
        }
    }
    /** Number of bits written so far, before any padding. */
    public int bitLength() {
        return bytes.size() * Byte.SIZE + used;
    }

    /** zero pads  the end */
    byte[] finish() {
        if (used != 0) {
            bytes.write(current << (8 - used));
            current = 0;
            used = 0;
        }
        return bytes.toByteArray();
    }
}
