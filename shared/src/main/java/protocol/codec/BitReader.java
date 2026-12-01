package protocol.codec;

public final class BitReader {
    private final byte[] bytes;
    private final int limit;
    private int position;

    BitReader(byte[] bytes, int contentBytes) {
        this.bytes = bytes;
        limit = contentBytes * 8;
    }

    public long read(int width) {
        if (width < 1 || width > 32 || position + width > limit)
            throw new IllegalArgumentException("Truncated binary field");
        long value = 0;
        for (int i = 0; i < width; i++, position++)
            value = value << 1 | bytes[position / 8] >>> 7 - position % 8 & 1;
        return value;
    }

    void requireEnd() {
        int remaining = limit - position;
        if (remaining > 7) throw new IllegalArgumentException("Trailing binary bytes");
        if (remaining > 0 && read(remaining) != 0)
            throw new IllegalArgumentException("Nonzero binary padding");
    }
}
