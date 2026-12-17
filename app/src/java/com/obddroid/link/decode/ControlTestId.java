package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;

import java.util.Locale;

/**
 * One Service 08 test ID an ECU reports as supported (spec 5, C11). This is a listing only:
 * the layer never starts a control test, because a test changes vehicle state (spec 5,
 * open question 6).
 */
public final class ControlTestId {

    private final int ecu;
    private final int tid;
    private final String name;

    public ControlTestId(int ecu, int tid, String name) {
        this.ecu = ecu;
        this.tid = tid;
        this.name = name;
    }

    /** The reporting ECU, or {@link EcuMessage#UNKNOWN_ECU}. */
    public int ecu() {
        return ecu;
    }

    public int tid() {
        return tid;
    }

    /** The test's name [J1979-DA], or {@code "TID xx"}. */
    public String name() {
        return name;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "08 TID %02X ecu %s: %s", tid,
                ecu == EcuMessage.UNKNOWN_ECU ? "?" : Integer.toHexString(ecu), name);
    }
}
