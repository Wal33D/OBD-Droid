package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;

import java.util.Locale;

/**
 * One on-board monitor test result from Service 06 (spec 5, C11).
 *
 * <p>On CAN [J1979, ISO 15765-4] a result is {@code MID TID UASID value min max}: the
 * unit-and-scaling ID [J1979-DA] gives the unit, and the test passes when
 * {@code min <= value <= max}. Value and both limits all zero means the test has not completed
 * since the last clear [J1979].
 *
 * <p>On K-line and J1850 [J1979] a result is {@code TID limitType|componentId value limit}: one
 * limit, a maximum when bit 7 of the third byte is 0 and a minimum when it is 1. Scaling is the
 * manufacturer's, so values stay raw ({@link #isScaled()} false) and {@link #mid()} is -1.
 */
public final class MonitorTest {

    /** Pass, fail, or no result yet. */
    public enum Outcome {
        PASSED, FAILED, NOT_COMPLETED
    }

    private final int ecu;
    private final int mid;
    private final int tid;
    private final int uasId;
    private final int componentId;
    private final int rawValue;
    private final Integer rawMin;
    private final Integer rawMax;
    private final UnitAndScaling scaling;
    private final String monitorName;
    private final String testName;

    MonitorTest(int ecu, int mid, int tid, int uasId, int componentId, int rawValue, Integer rawMin,
            Integer rawMax, UnitAndScaling scaling, String monitorName, String testName) {
        this.ecu = ecu;
        this.mid = mid;
        this.tid = tid;
        this.uasId = uasId;
        this.componentId = componentId;
        this.rawValue = rawValue;
        this.rawMin = rawMin;
        this.rawMax = rawMax;
        this.scaling = scaling;
        this.monitorName = monitorName;
        this.testName = testName;
    }

    /** The reporting ECU, or {@link EcuMessage#UNKNOWN_ECU}. */
    public int ecu() {
        return ecu;
    }

    /** The OBDMID (CAN), or -1 on K-line and J1850. */
    public int mid() {
        return mid;
    }

    public int tid() {
        return tid;
    }

    /** The unit-and-scaling ID (CAN), or -1 on K-line and J1850. */
    public int uasId() {
        return uasId;
    }

    /** The component ID (K-line and J1850, 0–127), or -1 on CAN. */
    public int componentId() {
        return componentId;
    }

    /** True for the CAN format (MID, UASID and two limits). */
    public boolean isCanFormat() {
        return mid >= 0;
    }

    /** True if the value and limits are scaled to {@link #unit()}; false means raw numbers. */
    public boolean isScaled() {
        return scaling != null;
    }

    /** The scaling used, or null when the UASID is unknown or on K-line and J1850. */
    public UnitAndScaling scaling() {
        return scaling;
    }

    /** The metric unit, or "" for none or for raw numbers. */
    public String unit() {
        return scaling == null ? "" : scaling.unit();
    }

    /** Decimals to show: the scaling's, or 0 for raw numbers. */
    public int decimals() {
        return scaling == null ? 0 : scaling.decimals();
    }

    /** The test value: scaled, or raw when {@link #isScaled()} is false. */
    public double value() {
        return scaled(rawValue);
    }

    /** The lower limit, or null when the test has none (a K-line maximum-limit test). */
    public Double min() {
        return rawMin == null ? null : scaled(rawMin);
    }

    /** The upper limit, or null when the test has none (a K-line minimum-limit test). */
    public Double max() {
        return rawMax == null ? null : scaled(rawMax);
    }

    /** The value as received: 0–65535, or −32768–32767 for a signed UASID. */
    public int rawValue() {
        return rawValue;
    }

    public Integer rawMin() {
        return rawMin;
    }

    public Integer rawMax() {
        return rawMax;
    }

    /** The monitor's name from the OBDMID, e.g. "catalyst monitor bank 1"; null on K-line and J1850. */
    public String monitorName() {
        return monitorName;
    }

    /** The test's name from the TID, e.g. "rich to lean sensor switch time". */
    public String testName() {
        return testName;
    }

    /**
     * Pass or fail against the limits, compared on the raw numbers. On CAN a value and limits
     * of all zero mean the test has not completed [J1979].
     */
    public Outcome outcome() {
        if (isCanFormat() && rawValue == 0 && rawMin != null && rawMin == 0 && rawMax != null && rawMax == 0) {
            return Outcome.NOT_COMPLETED;
        }
        if (rawMin != null && rawValue < rawMin) {
            return Outcome.FAILED;
        }
        if (rawMax != null && rawValue > rawMax) {
            return Outcome.FAILED;
        }
        return Outcome.PASSED;
    }

    private double scaled(int raw) {
        return scaling == null ? raw : raw * scaling.multiplier() + scaling.offset();
    }

    @Override
    public String toString() {
        String where = isCanFormat()
                ? String.format(Locale.ROOT, "MID %02X TID %02X", mid, tid)
                : String.format(Locale.ROOT, "TID %02X component %02X", tid, componentId);
        String fmt = "%." + decimals() + "f";
        return where + " ecu " + (ecu == EcuMessage.UNKNOWN_ECU ? "?" : Integer.toHexString(ecu)) + ": "
                + String.format(Locale.ROOT, fmt, value())
                + " [" + (min() == null ? "-" : String.format(Locale.ROOT, fmt, min()))
                + ", " + (max() == null ? "-" : String.format(Locale.ROOT, fmt, max())) + "] "
                + unit() + " " + outcome();
    }
}
