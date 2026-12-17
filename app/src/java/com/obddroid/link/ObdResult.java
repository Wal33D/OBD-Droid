package com.obddroid.link;

import java.util.Collections;
import java.util.List;

/**
 * The result of one request: a value, or a typed error (spec C7, section 9). A value may come
 * with per-ECU failures when several ECUs answered and some refused or sent malformed data.
 */
public final class ObdResult<T> {

    private final T value;
    private final ObdError error;
    private final int nrc;
    private final List<EcuFailure> ecuFailures;

    private ObdResult(T value, ObdError error, int nrc, List<EcuFailure> ecuFailures) {
        this.value = value;
        this.error = error;
        this.nrc = nrc;
        this.ecuFailures = ecuFailures == null
                ? Collections.<EcuFailure>emptyList()
                : Collections.unmodifiableList(ecuFailures);
    }

    public static <T> ObdResult<T> ok(T value, List<EcuFailure> ecuFailures) {
        return new ObdResult<>(value, null, -1, ecuFailures);
    }

    public static <T> ObdResult<T> ok(T value) {
        return new ObdResult<>(value, null, -1, null);
    }

    public static <T> ObdResult<T> failure(ObdError error, int nrc, List<EcuFailure> ecuFailures) {
        return new ObdResult<>(null, error, nrc, ecuFailures);
    }

    public static <T> ObdResult<T> failure(ObdError error) {
        return new ObdResult<>(null, error, -1, null);
    }

    public boolean isOk() {
        return error == null;
    }

    /** The value, or null on failure. */
    public T value() {
        return value;
    }

    /** The error, or null on success. */
    public ObdError error() {
        return error;
    }

    /** For {@link ObdError#NEGATIVE_RESPONSE}: the NRC; else -1. */
    public int nrc() {
        return nrc;
    }

    public List<EcuFailure> ecuFailures() {
        return ecuFailures;
    }

    @Override
    public String toString() {
        if (error == null) {
            return "ok " + value + (ecuFailures.isEmpty() ? "" : " " + ecuFailures);
        }
        return error + (nrc >= 0 ? String.format(java.util.Locale.ROOT, " %02X", nrc) : "") + (ecuFailures.isEmpty() ? "" : " " + ecuFailures);
    }
}
