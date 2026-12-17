package com.obddroid.link.elm;

/**
 * One complete OBD message from one ECU, after headers, PCI bytes, frame indexes and
 * checksums have been removed: it starts with the response service byte ({@code 41},
 * {@code 7F}, ...).
 */
public final class EcuMessage {

    /** The ECU address when the adapter did not show headers. */
    public static final int UNKNOWN_ECU = -1;

    private final int ecu;
    private final int[] payload;
    private final String malformedReason;

    private EcuMessage(int ecu, int[] payload, String malformedReason) {
        this.ecu = ecu;
        this.payload = payload;
        this.malformedReason = malformedReason;
    }

    public static EcuMessage of(int ecu, int[] payload) {
        return new EcuMessage(ecu, payload.clone(), null);
    }

    public static EcuMessage malformed(int ecu, String reason) {
        return new EcuMessage(ecu, new int[0], reason);
    }

    /**
     * The ECU address: the CAN ID for 11-bit CAN ({@code 0x7E8}), the source byte for 29-bit
     * CAN ({@code 0x10} from {@code 18 DA F1 10}), the third header byte on K-line and J1850,
     * or {@link #UNKNOWN_ECU} with headers off.
     */
    public int ecu() {
        return ecu;
    }

    public int[] payload() {
        return payload.clone();
    }

    public int length() {
        return payload.length;
    }

    public int byteAt(int index) {
        return payload[index];
    }

    public boolean isMalformed() {
        return malformedReason != null;
    }

    public String malformedReason() {
        return malformedReason;
    }

    /** A negative response {@code 7F sid nrc} [ISO 14229-1]. */
    public boolean isNegativeResponse() {
        return malformedReason == null && payload.length >= 2 && payload[0] == 0x7F;
    }

    /** The NRC of a negative response, or -1 if the message has none. */
    public int negativeResponseCode() {
        return isNegativeResponse() && payload.length >= 3 ? payload[2] : -1;
    }

    /** The service a negative response refers to, or -1. */
    public int negativeResponseService() {
        return isNegativeResponse() ? payload[1] : -1;
    }

    @Override
    public String toString() {
        String who = ecu == UNKNOWN_ECU ? "?" : Integer.toHexString(ecu).toUpperCase(java.util.Locale.ROOT);
        return who + ": " + (isMalformed() ? "malformed (" + malformedReason + ")" : Hex.format(payload));
    }
}
