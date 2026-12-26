package com.obddroid.features.trackmode.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class SessionSaverTest {

    /** Keeps what a database would hold; can refuse writes. */
    private static final class FakeStore implements SessionSaver.Store {
        final List<Integer> lapNumbers = new ArrayList<>();
        final List<Long> lapSessionIds = new ArrayList<>();
        final List<Integer> purpleLaps = new ArrayList<>();
        int sessionRows;
        int storedTotalLaps = -1;
        boolean refuse;
        boolean broken;

        private boolean refused() {
            if (broken) throw new IllegalStateException("invented: storage is full");
            return refuse;
        }

        @Override
        public long insertSession(TrackSession session) {
            if (refused()) return -1;
            storedTotalLaps = session.getTotalLaps();
            return 40 + ++sessionRows;
        }

        @Override
        public boolean updateSession(TrackSession session) {
            if (refused()) return false;
            storedTotalLaps = session.getTotalLaps();
            return true;
        }

        @Override
        public long insertLap(LapTime lap) {
            if (refused()) return -1;
            lapNumbers.add(lap.getLapNumber());
            lapSessionIds.add(lap.getSessionId());
            if (lap.isPurpleLap()) purpleLaps.add(lap.getLapNumber());
            return lapNumbers.size();
        }

        @Override
        public boolean updateLapPurple(LapTime lap) {
            if (refused()) return false;
            purpleLaps.remove(Integer.valueOf(lap.getLapNumber()));
            if (lap.isPurpleLap()) purpleLaps.add(lap.getLapNumber());
            return true;
        }
    }

    private final FakeStore store = new FakeStore();
    private final TrackSession session =
            new TrackSession(7, "Invented Ring", TrackSession.SessionType.PRACTICE);
    private final SessionSaver saver = new SessionSaver(store, session);

    /** A lap that started this long ago, completed now. */
    private void lap(long millis) {
        LapTime lap = session.startNewLap();
        lap.setStartTime(System.currentTimeMillis() - millis);
        session.completeLap();
    }

    @Test
    public void aCompletedLapIsStoredBeforeTheSessionEnds() {
        session.startSession();
        assertTrue(saver.save());

        lap(90_000);
        assertTrue(saver.save());

        assertEquals(TrackSession.SessionStatus.IN_PROGRESS, session.getStatus());
        assertEquals(Arrays.asList(1), store.lapNumbers);
        assertEquals(Arrays.asList(41L), store.lapSessionIds);
        assertEquals(1, store.storedTotalLaps);
    }

    @Test
    public void nothingIsStoredTwice() {
        saver.save();
        lap(90_000);
        saver.save();
        lap(95_000);
        saver.save();
        session.endSession();
        assertTrue(saver.save());

        assertEquals(1, store.sessionRows);
        assertEquals(Arrays.asList(1, 2), store.lapNumbers);
    }

    @Test
    public void onlyTheFastestLapStaysMarkedAsTheBest() {
        saver.save();
        lap(95_000);
        saver.save();
        assertEquals(Arrays.asList(1), store.purpleLaps);

        lap(80_000);
        saver.save();
        lap(99_000);
        saver.save();

        assertEquals(Arrays.asList(2), store.purpleLaps);
    }

    @Test
    public void whatWasRefusedIsStoredAtTheNextSave() {
        saver.save();
        lap(95_000);
        saver.save();

        store.refuse = true;
        lap(80_000);
        assertFalse(saver.save());

        store.refuse = false;
        assertTrue(saver.save());
        assertEquals(Arrays.asList(1, 2), store.lapNumbers);
        assertEquals(Arrays.asList(2), store.purpleLaps);
    }

    @Test
    public void aStorageErrorDoesNotReachTheScreenAndLosesNoLap() {
        store.broken = true;
        assertFalse(saver.save());
        lap(90_000);
        assertFalse(saver.save());

        store.broken = false;
        assertTrue(saver.save());
        assertEquals(1, store.sessionRows);
        assertEquals(Arrays.asList(1), store.lapNumbers);
        assertEquals(Arrays.asList(41L), store.lapSessionIds);
    }
}
