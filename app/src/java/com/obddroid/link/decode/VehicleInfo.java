package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.Hex;

import java.util.Collections;
import java.util.List;

/** One ECU's answer to a Service 09 INFOTYPE (spec 8). */
public final class VehicleInfo {

    public static final int SUPPORTED = 0x00;
    public static final int VIN = 0x02;
    public static final int CALIBRATION_ID = 0x04;
    public static final int CVN = 0x06;
    public static final int IPT_SPARK = 0x08;
    public static final int ECU_NAME = 0x0A;
    public static final int IPT_COMPRESSION = 0x0B;

    private final int ecu;
    private final int infoType;
    private final int[] data;
    private final List<String> items;
    private final int[] numbers;

    VehicleInfo(int ecu, int infoType, int[] data, List<String> items, int[] numbers) {
        this.ecu = ecu;
        this.infoType = infoType;
        this.data = data;
        this.items = Collections.unmodifiableList(items);
        this.numbers = numbers;
    }

    /** The reporting ECU, or {@link EcuMessage#UNKNOWN_ECU}. */
    public int ecu() {
        return ecu;
    }

    public int infoType() {
        return infoType;
    }

    /** The data bytes after the INFOTYPE and count (or message number) bytes, joined. */
    public int[] data() {
        return data.clone();
    }

    /**
     * Text items: the VIN; each calibration ID; each CVN as 8 hex digits; the ECU name as
     * {@code ACRONYM-Name}; supported INFOTYPEs as hex. Empty for counters.
     */
    public List<String> items() {
        return items;
    }

    /** Numbers: in-use performance counters, message counts, or supported INFOTYPEs. */
    public int[] numbers() {
        return numbers.clone();
    }

    /** The first text item, or null. For INFOTYPE 02 this is the VIN. */
    public String text() {
        return items.isEmpty() ? null : items.get(0);
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "09 %02X ecu %s: %s", infoType,
                ecu == EcuMessage.UNKNOWN_ECU ? "?" : Integer.toHexString(ecu),
                items.isEmpty() ? Hex.format(numbers) : items.toString());
    }
}
