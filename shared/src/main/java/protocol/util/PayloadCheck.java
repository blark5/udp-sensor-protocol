package protocol.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

public final class PayloadCheck {
    private PayloadCheck() {
    }

    public static void integer(int value, int min, int max, String name) throws IllegalArgumentException {
        if (value < min || value > max) throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
    }

    public static BigDecimal decimal(BigDecimal value, int min, int max, int scale, String name) throws IllegalArgumentException {
        Objects.requireNonNull(value, name);

        if (value.compareTo(BigDecimal.valueOf(min)) < 0 || value.compareTo(BigDecimal.valueOf(max)) > 0) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }

        try {
            return value.setScale(scale, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(name + " must be representable with " + scale + " decimal places", e);
        }
    }
}