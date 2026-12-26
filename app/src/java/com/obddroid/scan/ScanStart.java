package com.obddroid.scan;

/** What came of asking for a full vehicle scan (obd-llp0). */
public enum ScanStart {
    /** The scan runs. */
    STARTED,
    /** Another scan runs; it goes on and no second one was started. */
    ALREADY_RUNNING,
    /** No vehicle answers, so there is nothing to scan. */
    NO_VEHICLE,
    /** Android refused, as it does while the app is in the background. */
    NOT_ALLOWED,
    /** The scan service did not answer. */
    NO_SERVICE
}
