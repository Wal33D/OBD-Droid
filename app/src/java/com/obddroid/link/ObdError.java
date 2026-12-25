package com.obddroid.link;

/** Typed request errors (spec section 9). None of them is thrown: they come back in results. */
public enum ObdError {
    /** No prompt within the app-side timeout, after one resend. */
    TIMEOUT,
    /** The transport failed, or three timeouts came in a row. */
    LINK_LOST,
    /** The adapter answered {@code ?}. */
    UNSUPPORTED_COMMAND,
    /** {@code NO DATA}: no ECU answered. Not a link error. */
    NO_DATA,
    /** {@code UNABLE TO CONNECT}: no vehicle bus (ignition off or not OBD-II). The adapter is fine. */
    NO_VEHICLE_BUS,
    /** {@code BUS INIT: ...ERROR}: K-line initialisation failed. */
    BUS_INIT_FAILED,
    /** {@code CAN ERROR}, {@code BUS ERROR}, {@code FB ERROR}, {@code DATA ERROR}, {@code ERR xx}. */
    BUS_ERROR,
    /** {@code BUFFER FULL}: polling is slowed. */
    BUFFER_FULL,
    /** {@code STOPPED} twice: the request was interrupted. */
    STOPPED,
    /**
     * {@code LV RESET}, {@code ACT ALERT}, {@code LP ALERT}, or a start banner nobody asked for: the
     * adapter reset and was initialised again, or the link was given up because it had just reset.
     */
    ADAPTER_RESET,
    /** {@code 7F sid nrc} from the ECU [ISO 14229-1]. */
    NEGATIVE_RESPONSE,
    /** PCI or length inconsistent, missing ISO-TP frame, bad K-line checksum. */
    MALFORMED_RESPONSE,
    /** No reply to {@code ATZ} or {@code ATWS} at initialisation. */
    ADAPTER_NOT_RESPONDING,
    /** The calling thread was interrupted. */
    CANCELLED,
    /** The request is not possible on this protocol or in this state. */
    NOT_SUPPORTED;

    /** ISO 14229-1 negative response codes the layer names (spec section 9). */
    public static final int NRC_SERVICE_NOT_SUPPORTED = 0x11;
    public static final int NRC_SUBFUNCTION_NOT_SUPPORTED = 0x12;
    public static final int NRC_CONDITIONS_NOT_CORRECT = 0x22;
    public static final int NRC_REQUEST_OUT_OF_RANGE = 0x31;
    public static final int NRC_RESPONSE_PENDING = 0x78;

    /** A short English description of a negative response code. */
    public static String describeNrc(int nrc) {
        switch (nrc) {
            case NRC_SERVICE_NOT_SUPPORTED:
                return "service not supported";
            case NRC_SUBFUNCTION_NOT_SUPPORTED:
                return "sub-function not supported";
            case NRC_CONDITIONS_NOT_CORRECT:
                return "conditions not correct";
            case NRC_REQUEST_OUT_OF_RANGE:
                return "request out of range";
            case NRC_RESPONSE_PENDING:
                return "response pending";
            default:
                return String.format(java.util.Locale.ROOT, "negative response %02X", nrc & 0xFF);
        }
    }
}
