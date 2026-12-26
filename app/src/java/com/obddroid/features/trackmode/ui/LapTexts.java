package com.obddroid.features.trackmode.ui;

import com.obddroid.features.trackmode.data.LapTime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** The lap and sector times as the Track Mode screen writes them, of the running session only. */
public final class LapTexts {

    /** No lap yet: "--:--.---". */
    private static final String NONE = LapTime.formatTime(0);

    private String current = NONE;
    private String last = NONE;
    private String best = NONE;
    private final List<String> sectors = new ArrayList<>();

    /** A new session has no lap and no sector yet, whatever the one before had. */
    public void startSession() {
        current = NONE;
        last = NONE;
        best = NONE;
        sectors.clear();
    }

    public void startLap() {
        sectors.clear();
    }

    /** @param millis since the lap in progress began */
    public void runLap(long millis) {
        current = LapTime.formatTime(millis);
    }

    public void completeSector(long millis) {
        sectors.add(String.format(Locale.getDefault(), "S%d: %s",
                sectors.size() + 1, LapTime.formatTime(millis)));
    }

    /** The lap still open when the session ends has no time, so the last one stays. */
    public void completeLap(LapTime lap) {
        if (lap.getStatus() == LapTime.LapStatus.DNF) return;
        last = lap.getFormattedLapTime();
        if (lap.isPurpleLap()) best = last;
    }

    public String current() {
        return current;
    }

    public String last() {
        return last;
    }

    public String best() {
        return best;
    }

    /** "S1: 00:31.250" and so on, of the lap in progress. */
    public List<String> sectors() {
        return Collections.unmodifiableList(sectors);
    }
}
