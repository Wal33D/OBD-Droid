package com.obddroid.link.elm;

/**
 * The outcome of one command sent to the adapter, from the status words of the ELM327
 * datasheet (spec section 9) plus the app-side outcomes TIMEOUT, LINK_LOST and CANCELLED.
 */
public enum ElmStatus {
    /** A reply ended by the prompt with no status word: data lines, {@code OK}, a banner. */
    OK,
    /** {@code ?}: command not understood. */
    UNKNOWN_COMMAND,
    /** {@code NO DATA}: no ECU answered within the adapter timeout. */
    NO_DATA,
    /** {@code UNABLE TO CONNECT}: no vehicle protocol found. */
    UNABLE_TO_CONNECT,
    /** {@code BUS INIT: ...ERROR}: K-line initialisation failed. */
    BUS_INIT_ERROR,
    /** {@code CAN ERROR}: CAN bus fault or wrong bit rate. */
    CAN_ERROR,
    /** {@code BUS ERROR}, {@code FB ERROR}, {@code DATA ERROR}, {@code <DATA ERROR}, {@code ERR xx}. */
    BUS_ERROR,
    /** {@code BUFFER FULL}: adapter overflow. */
    BUFFER_FULL,
    /** {@code STOPPED}: request interrupted. */
    STOPPED,
    /**
     * {@code LV RESET}, {@code ACT ALERT}, {@code LP ALERT}, or a start banner that the command did
     * not ask for: the adapter reset itself.
     */
    ADAPTER_RESET,
    /** No prompt within the app-side timeout. */
    TIMEOUT,
    /** The transport ended or failed. */
    LINK_LOST,
    /** The calling thread was interrupted. */
    CANCELLED;

    /** What a received line means, before it is treated as data. */
    enum LineKind {
        DATA,
        /** Informational: dropped ({@code SEARCHING...}, {@code BUS INIT: ...OK}). */
        INFO,
        /** A status word: see {@link #statusOf(String)}. */
        STATUS
    }

    /**
     * Classifies one non-empty line. Status words are matched ignoring spaces and case
     * (quirk Q-06).
     */
    static LineKind kindOf(String line) {
        String c = Hex.compact(line);
        if (c.startsWith("SEARCHING")) {
            return LineKind.INFO;
        }
        if (c.startsWith("BUSINIT")) {
            return c.contains("ERROR") ? LineKind.STATUS : LineKind.INFO;
        }
        return statusOf(line) == null ? LineKind.DATA : LineKind.STATUS;
    }

    /** The status a line stands for, or null if it is not a status word. */
    static ElmStatus statusOf(String line) {
        String c = Hex.compact(line);
        switch (c) {
            case "?":
                return UNKNOWN_COMMAND;
            case "NODATA":
                return NO_DATA;
            case "UNABLETOCONNECT":
                return UNABLE_TO_CONNECT;
            case "CANERROR":
                return CAN_ERROR;
            case "BUSERROR":
            case "FBERROR":
            case "DATAERROR":
                return BUS_ERROR;
            case "BUFFERFULL":
                return BUFFER_FULL;
            case "STOPPED":
                return STOPPED;
            case "LVRESET":
            case "ACTALERT":
            case "LPALERT":
                return ADAPTER_RESET;
            default:
                break;
        }
        if (c.startsWith("BUSINIT") && c.contains("ERROR")) {
            return BUS_INIT_ERROR;
        }
        if (c.contains("<DATAERROR") || c.contains("<RXERROR")) {
            return BUS_ERROR;
        }
        if (c.length() >= 4 && c.startsWith("ERR") && Hex.isHex(c.substring(3))) {
            return BUS_ERROR;
        }
        return null;
    }

    /** True for the outcomes in which no usable reply arrived because the link failed. */
    public boolean isLinkFailure() {
        return this == LINK_LOST || this == CANCELLED;
    }
}
