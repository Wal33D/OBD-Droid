package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.Hex;

import java.util.Locale;

/**
 * One decoded field of a Service 01 or 02 reply: the value, its metadata and where it came
 * from (spec C18). Numeric values are metric; convert for display with {@link #display}.
 */
public final class DecodedValue {

    /** Field key used for PIDs that are not in the table. */
    public static final String RAW_FIELD = "raw";

    private final int service;
    private final int pid;
    private final String field;
    private final String name;
    private final String unit;
    private final int decimals;
    private final double value;
    private final String text;
    private final Object detail;
    private final int ecu;
    private final int frame;
    private final int[] raw;

    DecodedValue(int service, int pid, String field, String name, String unit, int decimals, double value,
            String text, Object detail, int ecu, int frame, int[] raw) {
        this.service = service;
        this.pid = pid;
        this.field = field;
        this.name = name;
        this.unit = unit;
        this.decimals = decimals;
        this.value = value;
        this.text = text;
        this.detail = detail;
        this.ecu = ecu;
        this.frame = frame;
        this.raw = raw;
    }

    /**
     * A value the app computed itself: a custom formula or a phone sensor (spec 6.4, C19). It
     * never came from the wire, so it has no ECU, no frame and no raw bytes.
     *
     * @param value the number in metric units, or NaN for a text-only value
     * @param text text form, or null
     */
    public static DecodedValue computed(int service, int pid, String field, String name, String unit, int decimals,
            double value, String text) {
        return new DecodedValue(service, pid, field, name, unit == null ? "" : unit, decimals, value, text, null,
                EcuMessage.UNKNOWN_ECU, -1, new int[0]);
    }

    /**
     * A value played back from a recording (docs/ui-spec.md 3.9). It came from the wire
     * once, so it keeps the reporting ECU the recording stored with it; the frame and the raw bytes
     * were not recorded.
     *
     * @param value the number in metric units, or NaN for a text-only or not-available value
     * @param text text form, or null
     * @param ecu the reporting ECU from the recording, or {@link EcuMessage#UNKNOWN_ECU}
     */
    public static DecodedValue replayed(int service, int pid, String field, String name, String unit, int decimals,
            double value, String text, int ecu) {
        return new DecodedValue(service, pid, field, name, unit == null ? "" : unit, decimals, value, text, null,
                ecu, -1, new int[0]);
    }

    /** 0x01 or 0x02 for wire values; the registered service for computed ones. */
    public int service() {
        return service;
    }

    public int pid() {
        return pid;
    }

    /** Field key within the PID ({@code value} for single-field PIDs). */
    public String field() {
        return field;
    }

    public String name() {
        return name;
    }

    /** Metric unit, or the empty string. */
    public String unit() {
        return unit;
    }

    public int decimals() {
        return decimals;
    }

    /**
     * The numeric value in metric units; NaN when the field has no number (bitmaps, monitor
     * status, DTCs) or the ECU marked it not available (PID 14–1B trim byte FF).
     */
    public double value() {
        return value;
    }

    public boolean hasNumber() {
        return !Double.isNaN(value);
    }

    /** True unless the ECU marked the field "not available". */
    public boolean isAvailable() {
        return hasNumber() || text != null;
    }

    /** Text form for enumerations, bit fields, bitmaps, DTCs and monitor status; else null. */
    public String text() {
        return text;
    }

    /**
     * Structured content: {@link MonitorStatus} for PID 01/41, {@code int[]} of supported
     * PIDs for bitmaps, {@link Dtc} for PID 02 (null when no DTC); else null.
     */
    public Object detail() {
        return detail;
    }

    public MonitorStatus monitorStatus() {
        return detail instanceof MonitorStatus ? (MonitorStatus) detail : null;
    }

    public int[] supportedPids() {
        return detail instanceof int[] ? ((int[]) detail).clone() : null;
    }

    public Dtc dtc() {
        return detail instanceof Dtc ? (Dtc) detail : null;
    }

    /** The reporting ECU, or {@link EcuMessage#UNKNOWN_ECU}. */
    public int ecu() {
        return ecu;
    }

    /** The freeze frame number for Service 02, else -1. */
    public int frame() {
        return frame;
    }

    /** The PID's data bytes as received. */
    public int[] raw() {
        return raw.clone();
    }

    /** The value formatted for display in the chosen unit system, with its unit. */
    public String display(Units.UnitSystem system) {
        if (!hasNumber()) {
            return text != null ? text : "n/a";
        }
        Units.Measurement m = Units.convert(value, unit, system);
        String number = String.format(Locale.US, "%." + decimals + "f", m.value);
        return m.unit == null || m.unit.isEmpty() ? number : number + " " + m.unit;
    }

    @Override
    public String toString() {
        return String.format(Locale.US, "%02X %02X %s = %s", service, pid, field,
                hasNumber() ? display(Units.UnitSystem.METRIC) : (text != null ? text : "n/a (" + Hex.format(raw) + ")"));
    }
}
