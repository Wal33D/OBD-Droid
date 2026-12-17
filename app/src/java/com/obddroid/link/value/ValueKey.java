package com.obddroid.link.value;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.elm.EcuMessage;

import java.util.Locale;
import java.util.Objects;

/**
 * Identifies one value in the {@link ValueStore}: service, PID, field and reporting ECU
 * (spec 2.2). Custom and sensor values use service 0x01 with a PID in the reserved range
 * 0xF100–0xF1FF and {@link EcuMessage#UNKNOWN_ECU}.
 */
public final class ValueKey {

    private final int service;
    private final int pid;
    private final String field;
    private final int ecu;

    public ValueKey(int service, int pid, String field, int ecu) {
        this.service = service;
        this.pid = pid;
        this.field = Objects.requireNonNull(field, "field");
        this.ecu = ecu;
    }

    /** A key with no ECU, for computed values and for values from an unheaded reply. */
    public static ValueKey of(int service, int pid, String field) {
        return new ValueKey(service, pid, field, EcuMessage.UNKNOWN_ECU);
    }

    public static ValueKey of(DecodedValue v) {
        return new ValueKey(v.service(), v.pid(), v.field(), v.ecu());
    }

    public int service() {
        return service;
    }

    public int pid() {
        return pid;
    }

    public String field() {
        return field;
    }

    /** The ECU address, or {@link EcuMessage#UNKNOWN_ECU}. */
    public int ecu() {
        return ecu;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ValueKey)) {
            return false;
        }
        ValueKey k = (ValueKey) o;
        return service == k.service && pid == k.pid && ecu == k.ecu && field.equals(k.field);
    }

    @Override
    public int hashCode() {
        return ((service * 31 + pid) * 31 + ecu) * 31 + field.hashCode();
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%02X/%02X/%s%s", service, pid, field,
                ecu == EcuMessage.UNKNOWN_ECU ? "" : String.format(Locale.ROOT, "@%X", ecu));
    }
}
