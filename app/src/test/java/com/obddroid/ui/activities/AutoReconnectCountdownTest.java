package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public class AutoReconnectCountdownTest {

    private static final Logger LOG = Logger.getLogger("AutoReconnectCountdownTest");

    private final FakeBar bar = new FakeBar();
    private final FakeTicker ticker = new FakeTicker();
    private int reconnects;
    private int cancelNotices;
    private final AutoReconnectCountdown countdown = new AutoReconnectCountdown(
            LOG, () -> "adapter", () -> reconnects++, bar, ticker, () -> cancelNotices++);
    private final LogLines logged = new LogLines();

    @Before
    public void listenToTheLog() {
        LOG.addHandler(logged);
    }

    @After
    public void stopListening() {
        LOG.removeHandler(logged);
    }

    @Test
    public void secondsRoundUp() {
        assertEquals(5, AutoReconnectCountdown.secondsLeft(5000));
        assertEquals(5, AutoReconnectCountdown.secondsLeft(4001));
        assertEquals(4, AutoReconnectCountdown.secondsLeft(4000));
        assertEquals(1, AutoReconnectCountdown.secondsLeft(1));
    }

    @Test
    public void progressRunsFromZeroToTheDuration() {
        assertEquals(0, AutoReconnectCountdown.progress(AutoReconnectCountdown.DURATION_MS));
        assertEquals(2500, AutoReconnectCountdown.progress(2500));
        assertEquals(AutoReconnectCountdown.DURATION_MS - 1, AutoReconnectCountdown.progress(1));
    }

    @Test
    public void messageNamesTheAdapterAndTheSeconds() {
        assertEquals("Auto-reconnecting to adapter in 5s...", AutoReconnectCountdown.message("adapter", 5));
        assertEquals("Auto-reconnecting to OBDII-BT in 3s...", AutoReconnectCountdown.message("OBDII-BT", 3));
    }

    @Test
    public void reconnectsOnceWhenTheCountdownRunsOut() {
        countdown.show();
        assertTrue(bar.visible);

        ticker.advance(AutoReconnectCountdown.DURATION_MS - 1);
        assertEquals(0, reconnects);
        assertTrue(bar.visible);

        ticker.advance(1);
        assertEquals(1, reconnects);
        assertFalse(bar.visible);

        ticker.advance(60_000);
        assertEquals(1, reconnects);
        assertEquals(0, ticker.pending());
        assertEquals(0, cancelNotices);
    }

    @Test
    public void theBarCountsTheSecondsDown() {
        countdown.show();
        assertEquals("Auto-reconnecting to adapter in 5s...", bar.message);
        assertEquals(0, bar.progress);

        ticker.advance(1100);
        assertEquals("Auto-reconnecting to adapter in 4s...", bar.message);
        assertEquals(1100, bar.progress);
    }

    @Test
    public void stopEndsTheCountdownWithoutReconnectingOrTellingTheUser() {
        countdown.show();
        ticker.advance(2000);

        countdown.stop();
        assertFalse(bar.visible);
        assertEquals(0, ticker.pending());

        ticker.advance(60_000);
        assertEquals(0, reconnects);
        assertEquals(0, cancelNotices);
        assertFalse(bar.visible);
    }

    @Test
    public void stopRightAfterShowLeavesNothingToRun() {
        countdown.show();
        countdown.stop();

        ticker.advance(60_000);
        assertEquals(0, reconnects);
        assertEquals(0, ticker.pending());
    }

    @Test
    public void cancelEndsTheCountdownAndTellsTheUser() {
        countdown.show();
        ticker.advance(1000);

        countdown.cancel();
        assertFalse(bar.visible);
        assertEquals(1, cancelNotices);

        ticker.advance(60_000);
        assertEquals(0, reconnects);
        assertEquals(0, ticker.pending());
    }

    @Test
    public void aSecondShowRestartsTheCountdownInsteadOfAddingOne() {
        countdown.show();
        ticker.advance(2000);
        countdown.show();
        assertEquals("Auto-reconnecting to adapter in 5s...", bar.message);
        assertEquals(0, bar.progress);

        // The first countdown would have run out here.
        ticker.advance(3000);
        assertEquals(0, reconnects);
        assertTrue(bar.visible);

        ticker.advance(2000);
        assertEquals(1, reconnects);

        ticker.advance(60_000);
        assertEquals(1, reconnects);
    }

    @Test
    public void stopIsHarmlessBeforeShowAndAfterTheEnd() {
        countdown.stop();
        assertEquals(0, ticker.pending());

        countdown.show();
        ticker.advance(AutoReconnectCountdown.DURATION_MS);
        assertEquals(1, reconnects);

        countdown.stop();
        ticker.advance(60_000);
        assertEquals(1, reconnects);
        assertEquals(0, cancelNotices);
    }

    @Test
    public void theCountdownCanRunAgainAfterAStop() {
        countdown.show();
        countdown.stop();

        countdown.show();
        assertTrue(bar.visible);
        ticker.advance(AutoReconnectCountdown.DURATION_MS);
        assertEquals(1, reconnects);
    }

    @Test
    public void withoutABarShowReconnectsAtOnceAndStopDoesNothing() {
        // Not bound: as when the layout has no countdown bar.
        AutoReconnectCountdown unbound =
                new AutoReconnectCountdown(null, LOG, () -> "adapter", () -> reconnects++);

        unbound.stop();
        assertEquals(0, reconnects);

        unbound.show();
        assertEquals(1, reconnects);

        unbound.stop();
        assertEquals(1, reconnects);
    }

    @Test
    public void aTickThatComesLateStillEndsTheCountdownOnce() {
        countdown.show();
        ticker.advance(4000);

        // The queue stalls past the end: the next tick finds less than no time left.
        ticker.stall(2500);
        ticker.advance(0);
        assertEquals(1, reconnects);
        assertFalse(bar.visible);
        assertEquals(4000, bar.progress);
        assertEquals("Auto-reconnecting to adapter in 1s...", bar.message);

        ticker.advance(60_000);
        assertEquals(1, reconnects);
        assertEquals(0, ticker.pending());
    }

    @Test
    public void theLogHasOneLineForACancelAndOneForRunningOut() {
        countdown.show();
        logged.records.clear();
        countdown.cancel();
        assertEquals(1, logged.count(Level.INFO));
        assertEquals(0, logged.count(Level.WARNING));

        countdown.show();
        logged.records.clear();
        ticker.advance(AutoReconnectCountdown.DURATION_MS);
        assertEquals(1, reconnects);
        assertEquals(1, logged.count(Level.INFO));
        assertEquals(0, logged.count(Level.WARNING));
    }

    @Test
    public void showWithoutABarIsLoggedAsAWarning() {
        AutoReconnectCountdown unbound =
                new AutoReconnectCountdown(null, LOG, () -> "adapter", () -> reconnects++);

        unbound.show();
        assertEquals(1, reconnects);
        assertEquals(1, logged.count(Level.WARNING));
    }

    @Test
    public void bindingToALayoutWithoutTheBarWarnsAndLeavesShowReconnectingAtOnce() {
        // The android.jar of unit tests finds no view: findViewById returns null.
        AutoReconnectCountdown noBar =
                new AutoReconnectCountdown(new Activity(), LOG, () -> "adapter", () -> reconnects++);

        noBar.bind();
        assertEquals(1, logged.count(Level.WARNING));

        noBar.show();
        assertEquals(1, reconnects);
    }

    @Test
    public void boundToABarShowWaitsInsteadOfReconnecting() {
        // A bar with neither progress bar, text nor button: the countdown must cope with that.
        AutoReconnectCountdown bound =
                new AutoReconnectCountdown(new ActivityWithBar(), LOG, () -> "adapter", () -> reconnects++);

        bound.bind();
        assertEquals(0, logged.count(Level.WARNING));
        assertEquals(1, logged.count(Level.INFO));

        bound.show();
        assertEquals(0, reconnects);
        assertEquals(0, logged.count(Level.WARNING));

        bound.stop();
        assertEquals(0, reconnects);
    }

    /** An activity whose layout holds the countdown bar and nothing else. */
    private static final class ActivityWithBar extends Activity {
        private final View barView = new View(null);

        @Override
        @SuppressWarnings("unchecked")
        public <T extends View> T findViewById(int id) {
            return id == com.obddroid.R.id.auto_reconnect_countdown_bar ? (T) barView : null;
        }
    }

    /** Keeps what the countdown logs. */
    private static final class LogLines extends Handler {
        final List<LogRecord> records = new ArrayList<>();

        int count(Level level) {
            int found = 0;
            for (LogRecord record : records) {
                if (record.getLevel() == level) {
                    found++;
                }
            }
            return found;
        }

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeBar implements AutoReconnectCountdown.Bar {
        boolean visible;
        String message;
        int progress = -1;

        @Override
        public void show(String message) {
            this.message = message;
            progress = 0;
            visible = true;
        }

        @Override
        public void setProgress(int progress) {
            this.progress = progress;
        }

        @Override
        public void setCountdownText(String message) {
            this.message = message;
        }

        @Override
        public void hide() {
            visible = false;
        }
    }

    /** A clock that moves only in {@link #advance}, running the tasks that fall due on the way. */
    private static final class FakeTicker implements AutoReconnectCountdown.Ticker {
        private long now = 1_000_000;
        private final List<Runnable> tasks = new ArrayList<>();
        private final List<Long> dueTimes = new ArrayList<>();

        @Override
        public long now() {
            return now;
        }

        @Override
        public void post(Runnable task, long delayMs) {
            tasks.add(task);
            dueTimes.add(now + delayMs);
        }

        @Override
        public void remove(Runnable task) {
            for (int i = tasks.size() - 1; i >= 0; i--) {
                if (tasks.get(i) == task) {
                    tasks.remove(i);
                    dueTimes.remove(i);
                }
            }
        }

        int pending() {
            return tasks.size();
        }

        /** Move the clock on without running anything, as when the main thread is busy. */
        void stall(long ms) {
            now += ms;
        }

        void advance(long ms) {
            long end = now + ms;
            for (int next = nextDue(end); next >= 0; next = nextDue(end)) {
                now = Math.max(now, dueTimes.remove(next));
                tasks.remove(next).run();
            }
            now = end;
        }

        /** Index of the earliest task due by {@code end}, or -1. */
        private int nextDue(long end) {
            int next = -1;
            for (int i = 0; i < tasks.size(); i++) {
                long due = dueTimes.get(i);
                if (due <= end && (next < 0 || due < dueTimes.get(next))) {
                    next = i;
                }
            }
            return next;
        }
    }
}
