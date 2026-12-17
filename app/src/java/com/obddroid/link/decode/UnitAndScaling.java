package com.obddroid.link.decode;

import java.util.Locale;

/**
 * One Service 06 unit-and-scaling ID [J1979-DA]: how a 16-bit test value or limit becomes a
 * number with a unit. {@code value = raw * multiplier + offset}, with {@code raw} read as two's
 * complement when the ID is signed.
 */
public final class UnitAndScaling {

    private final int id;
    private final boolean signed;
    private final double multiplier;
    private final double offset;
    private final String unit;
    private final int decimals;
    private final String name;

    UnitAndScaling(int id, boolean signed, double multiplier, double offset, String unit, int decimals, String name) {
        this.id = id;
        this.signed = signed;
        this.multiplier = multiplier;
        this.offset = offset;
        this.unit = unit;
        this.decimals = decimals;
        this.name = name;
    }

    public int id() {
        return id;
    }

    public boolean isSigned() {
        return signed;
    }

    public double multiplier() {
        return multiplier;
    }

    public double offset() {
        return offset;
    }

    /** The metric unit, or "" for a plain number. */
    public String unit() {
        return unit;
    }

    /** Decimals to show. */
    public int decimals() {
        return decimals;
    }

    /** What the ID measures, e.g. "voltage". */
    public String name() {
        return name;
    }

    /** The raw 16-bit number as the ID reads it: 0–65535, or −32768–32767 when signed. */
    public int raw(int sixteenBits) {
        int u = sixteenBits & 0xFFFF;
        return signed && u >= 0x8000 ? u - 0x10000 : u;
    }

    /** The scaled value of a 16-bit number. */
    public double scale(int sixteenBits) {
        return raw(sixteenBits) * multiplier + offset;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "UASID %02X (%s, %s)", id, name, unit.isEmpty() ? "no unit" : unit);
    }
}
