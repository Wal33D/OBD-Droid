package com.obddroid.ui.rows;

import com.obddroid.ecu.DtcDescriptions;
import com.obddroid.link.decode.Dtc;

/**
 * What one fault code's row shows (ui-spec 3.8 "fault code row"): the code, its description
 * from the DTC description interface (protocol-spec 7.2), and whether it is confirmed, pending
 * or permanent. Each kind has its own icon and colour in {@link FaultCodeRowAdapter}.
 */
public final class FaultCodeRow {

    /** The three kinds the row distinguishes. */
    public enum Kind {
        /** Stored by the ECU (Service 03), shown in dark orange. */
        CONFIRMED,
        /** Seen once, not yet confirmed (Service 07), shown in orange. */
        PENDING,
        /** Cannot be cleared by a scan tool (Service 0A), shown in red. */
        PERMANENT
    }

    private final String code;
    private final String description;
    private final Kind kind;
    private final int ecu;

    private FaultCodeRow(String code, String description, Kind kind, int ecu) {
        this.code = code;
        this.description = description;
        this.kind = kind;
        this.ecu = ecu;
    }

    /** A code read from the vehicle. */
    public static FaultCodeRow of(Dtc dtc, DtcDescriptions descriptions) {
        return of(dtc.code(), kindOf(dtc.kind()), dtc.ecu(), descriptions);
    }

    /** A code of a known kind, for example from a saved scan. */
    public static FaultCodeRow of(String code, Kind kind, int ecu, DtcDescriptions descriptions) {
        String text = descriptions == null ? null : descriptions.describe(code);
        if (text != null && text.trim().isEmpty()) {
            text = null;
        }
        return new FaultCodeRow(code, text, kind, ecu);
    }

    /**
     * The row kind for where a code came from. A freeze-frame code is one the ECU stored, so it
     * counts as confirmed.
     */
    public static Kind kindOf(Dtc.Kind source) {
        if (source == null) {
            return Kind.CONFIRMED;
        }
        switch (source) {
            case PENDING:
                return Kind.PENDING;
            case PERMANENT:
                return Kind.PERMANENT;
            default:
                return Kind.CONFIRMED;
        }
    }

    /** The code, such as P0420. */
    public String code() {
        return code;
    }

    /** What the code means, or null when the description data does not know it. */
    public String description() {
        return description;
    }

    public Kind kind() {
        return kind;
    }

    /** The reporting ECU's address, as the link gives it. */
    public int ecu() {
        return ecu;
    }
}
