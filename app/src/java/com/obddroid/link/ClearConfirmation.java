package com.obddroid.link;

/**
 * Proof that the user confirmed clearing DTCs (spec 7.3). The UI creates one only after a
 * dialog that names the consequences: the MIL goes off, freeze frames are erased, readiness
 * monitors reset, and an inspection may fail until drive cycles complete. The layer never
 * clears without one.
 */
public final class ClearConfirmation {

    /** The consequences the confirmation dialog must name. */
    public static final String CONSEQUENCES = "The check-engine light goes off, freeze frames are erased, "
            + "readiness monitors reset, and an emissions inspection may fail until drive cycles complete.";

    private ClearConfirmation() {
    }

    /** Call only after the user confirmed a dialog showing {@link #CONSEQUENCES}. */
    public static ClearConfirmation userConfirmed() {
        return new ClearConfirmation();
    }
}
