package com.obddroid.link;

import com.obddroid.link.elm.EcuMessage;

/** One ECU's failure inside a reply that other ECUs may have answered (spec 4.6, 9). */
public final class EcuFailure {

    private final int ecu;
    private final ObdError error;
    private final int service;
    private final int nrc;
    private final String detail;

    public EcuFailure(int ecu, ObdError error, int service, int nrc, String detail) {
        this.ecu = ecu;
        this.error = error;
        this.service = service;
        this.nrc = nrc;
        this.detail = detail;
    }

    /** The ECU address, or {@link EcuMessage#UNKNOWN_ECU}. */
    public int ecu() {
        return ecu;
    }

    /** {@link ObdError#NEGATIVE_RESPONSE} or {@link ObdError#MALFORMED_RESPONSE}. */
    public ObdError error() {
        return error;
    }

    /** For a negative response, the service it refers to; else -1. */
    public int service() {
        return service;
    }

    /** For a negative response, the NRC (-1 if the ECU sent none); else -1. */
    public int nrc() {
        return nrc;
    }

    public String detail() {
        return detail;
    }

    @Override
    public String toString() {
        String who = ecu == EcuMessage.UNKNOWN_ECU ? "?" : Integer.toHexString(ecu).toUpperCase(java.util.Locale.ROOT);
        return who + ": " + error + (nrc >= 0 ? String.format(java.util.Locale.ROOT, " %02X", nrc) : "")
                + (detail != null ? " (" + detail + ")" : "");
    }
}
