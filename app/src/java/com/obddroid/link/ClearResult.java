package com.obddroid.link;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;

import java.util.Collections;
import java.util.List;

/** The answer to a Service 04 clear (spec 7.3). */
public final class ClearResult {

    public enum Outcome {
        /** {@code 44}: DTCs, freeze frames and monitor status reset. */
        ACCEPTED,
        /** {@code 7F 04 nrc}: the ECU refused. Not retried automatically. */
        REFUSED,
        /** No answer from the ECU: see {@link #error()}. */
        FAILED
    }

    private final Outcome outcome;
    private final int nrc;
    private final ObdError error;
    private final List<Dtc> remainingDtcs;
    private final List<DecodedValue> monitorStatus;

    ClearResult(Outcome outcome, int nrc, ObdError error, List<Dtc> remainingDtcs, List<DecodedValue> monitorStatus) {
        this.outcome = outcome;
        this.nrc = nrc;
        this.error = error;
        this.remainingDtcs = remainingDtcs == null ? Collections.<Dtc>emptyList() : remainingDtcs;
        this.monitorStatus = monitorStatus == null ? Collections.<DecodedValue>emptyList() : monitorStatus;
    }

    public Outcome outcome() {
        return outcome;
    }

    /** The NRC of a refusal, else -1. */
    public int nrc() {
        return nrc;
    }

    /** Why the clear failed, for {@link Outcome#FAILED}; else null. */
    public ObdError error() {
        return error;
    }

    /** DTCs still reported by 03, 07 and 0A after an accepted clear (the confirmation re-read). */
    public List<Dtc> remainingDtcs() {
        return remainingDtcs;
    }

    /** PID 01 read after an accepted clear, if the ECU answered. */
    public List<DecodedValue> monitorStatus() {
        return monitorStatus;
    }

    /** A message for the user. */
    public String message() {
        switch (outcome) {
            case ACCEPTED:
                return "Trouble codes cleared.";
            case REFUSED:
                if (nrc == ObdError.NRC_CONDITIONS_NOT_CORRECT) {
                    return "The ECU refused to clear codes while the engine runs: turn the engine off, ignition on.";
                }
                return "The ECU refused to clear codes (" + ObdError.describeNrc(nrc) + ").";
            default:
                return "Clearing codes failed: " + error + ".";
        }
    }
}
