package com.obddroid.features.trackmode.data;

import android.util.Log;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Writes a track session to storage while it runs: the session when it starts, each lap when it is
 * completed, and the final figures at the end. What could not be written is tried again at the next
 * {@link #save()}.
 */
public class SessionSaver {
    private static final String TAG = "SessionSaver";

    /** Where sessions and laps are kept. An insert returns the new row's id, or -1 if it failed. */
    public interface Store {
        long insertSession(TrackSession session);
        boolean updateSession(TrackSession session);
        long insertLap(LapTime lap);
        boolean updateLapPurple(LapTime lap);
    }

    private final Store store;
    private final TrackSession session;

    /** The laps whose rows are marked as the best of the session: one, or more until rewritten. */
    private final List<LapTime> purpleRows = new ArrayList<>();

    public SessionSaver(Store store, TrackSession session) {
        this.store = store;
        this.session = session;
    }

    /**
     * Write everything that is not stored yet.
     *
     * @return true when the session and all its completed laps are stored
     */
    public boolean save() {
        try {
            boolean sessionSaved = saveSession();
            if (session.getId() <= 0) return false; // Laps need the id of their session

            boolean lapsSaved = saveLaps();
            return clearOldPurpleRows() && lapsSaved && sessionSaved;
        } catch (RuntimeException e) {
            // A full or damaged storage must not end the session on the track
            Log.e(TAG, "Could not save the session", e);
            return false;
        }
    }

    private boolean saveSession() {
        if (session.getId() > 0) return store.updateSession(session);

        long id = store.insertSession(session);
        if (id <= 0) return false;
        session.setId(id);
        return true;
    }

    private boolean saveLaps() {
        boolean allSaved = true;
        for (LapTime lap : session.getLaps()) {
            if (lap.getId() > 0) continue;

            lap.setSessionId(session.getId());
            long id = store.insertLap(lap);
            if (id <= 0) {
                allSaved = false;
                continue;
            }
            lap.setId(id);
            if (lap.isPurpleLap()) purpleRows.add(lap);
        }
        return allSaved;
    }

    /** A lap stored as the best so far loses its mark when a faster one takes its place. */
    private boolean clearOldPurpleRows() {
        boolean allCleared = true;
        for (Iterator<LapTime> rows = purpleRows.iterator(); rows.hasNext(); ) {
            LapTime lap = rows.next();
            if (lap.isPurpleLap()) continue;

            if (store.updateLapPurple(lap)) {
                rows.remove();
            } else {
                allCleared = false;
            }
        }
        return allCleared;
    }
}
