package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;

/** One diagnostic trouble code, with the ECU that reported it (spec 7). */
public final class Dtc {

    /** Where a DTC came from (spec 7.4). */
    public enum Kind {
        /** Service 03: stored / confirmed. */
        STORED(0x03),
        /** Service 07: pending. */
        PENDING(0x07),
        /** Service 0A: permanent. */
        PERMANENT(0x0A),
        /** Service 02 PID 02: the DTC that stored a freeze frame. */
        FREEZE_FRAME(0x02);

        private final int service;

        Kind(int service) {
            this.service = service;
        }

        /** The OBD service that reads this kind. */
        public int service() {
            return service;
        }
    }

    private final String code;
    private final int ecu;
    private final Kind kind;

    public Dtc(String code, int ecu, Kind kind) {
        this.code = code;
        this.ecu = ecu;
        this.kind = kind;
    }

    /** For example {@code P0133}. */
    public String code() {
        return code;
    }

    /** The reporting ECU, or {@link EcuMessage#UNKNOWN_ECU} with headers off. */
    public int ecu() {
        return ecu;
    }

    public Kind kind() {
        return kind;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Dtc)) {
            return false;
        }
        Dtc other = (Dtc) o;
        return code.equals(other.code) && ecu == other.ecu && kind == other.kind;
    }

    @Override
    public int hashCode() {
        return (code.hashCode() * 31 + ecu) * 31 + kind.hashCode();
    }

    @Override
    public String toString() {
        return code;
    }
}
