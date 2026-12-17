package com.obddroid.link.decode;

/** One decoded field of a PID: one row of {@code j1979-pids.tsv}. */
public final class PidField {

    /** How the field's bytes are turned into a value. */
    public enum Kind {
        /** raw × mul ÷ div + add, with an optional "not available" raw value. */
        LINEAR,
        /** A supported-PIDs bitmap (spec 5.1). */
        BITMAP,
        /** Monitor status, PID 01 or 41 (spec 6.2). */
        MONITOR,
        /** A two-byte DTC (spec 7.1); 0000 means none. */
        DTC,
        /** A raw bit field shown as bits. */
        BITS,
        /** An enumerated value; labels from {@code j1979-enums.tsv}. */
        ENUM
    }

    private final int pid;
    private final int pidLength;
    private final String key;
    private final Kind kind;
    private final String enumSet;
    private final int offset;
    private final int length;
    private final boolean signed;
    private final double mul;
    private final double div;
    private final double add;
    private final String unit;
    private final int decimals;
    private final long notAvailableRaw;
    private final String name;

    PidField(int pid, int pidLength, String key, Kind kind, String enumSet, int offset, int length,
            boolean signed, double mul, double div, double add, String unit, int decimals,
            long notAvailableRaw, String name) {
        this.pid = pid;
        this.pidLength = pidLength;
        this.key = key;
        this.kind = kind;
        this.enumSet = enumSet;
        this.offset = offset;
        this.length = length;
        this.signed = signed;
        this.mul = mul;
        this.div = div;
        this.add = add;
        this.unit = unit;
        this.decimals = decimals;
        this.notAvailableRaw = notAvailableRaw;
        this.name = name;
    }

    public int pid() {
        return pid;
    }

    /** Data bytes of the whole PID. */
    public int pidLength() {
        return pidLength;
    }

    public String key() {
        return key;
    }

    public Kind kind() {
        return kind;
    }

    /** The label set for {@link Kind#ENUM}, else null. */
    public String enumSet() {
        return enumSet;
    }

    public int offset() {
        return offset;
    }

    public int length() {
        return length;
    }

    public boolean isSigned() {
        return signed;
    }

    /** Metric unit, or the empty string. */
    public String unit() {
        return unit;
    }

    public int decimals() {
        return decimals;
    }

    public String name() {
        return name;
    }

    /** The raw value meaning "not available", or -1 if every raw value is valid. */
    public long notAvailableRaw() {
        return notAvailableRaw;
    }

    /** Big-endian raw value of this field from the PID's data bytes (A = index 0). */
    long raw(int[] data) {
        long v = 0;
        for (int i = 0; i < length; i++) {
            v = (v << 8) | (data[offset + i] & 0xFF);
        }
        if (signed) {
            int bits = 8 * length;
            long sign = 1L << (bits - 1);
            if ((v & sign) != 0) {
                v -= 1L << bits;
            }
        }
        return v;
    }

    /**
     * The smallest value the formula can give over the field's raw range (spec C18), or NaN for
     * fields that are not {@link Kind#LINEAR}. The "not available" raw value is not excluded.
     */
    public double minValue() {
        return kind == Kind.LINEAR ? Math.min(scale(rawMin()), scale(rawMax())) : Double.NaN;
    }

    /** The largest value the formula can give, or NaN for fields that are not linear. */
    public double maxValue() {
        return kind == Kind.LINEAR ? Math.max(scale(rawMin()), scale(rawMax())) : Double.NaN;
    }

    private long rawMin() {
        return signed ? -(1L << (8 * length - 1)) : 0L;
    }

    private long rawMax() {
        return signed ? (1L << (8 * length - 1)) - 1 : (1L << (8 * length)) - 1;
    }

    /** Applies the linear formula. */
    double scale(long raw) {
        return raw * mul / div + add;
    }
}
