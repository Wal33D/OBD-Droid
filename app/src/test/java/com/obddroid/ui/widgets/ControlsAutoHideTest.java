package com.obddroid.ui.widgets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** docs/ui-spec.md 3.10: UI-HLP-01, under a fake clock. */
public class ControlsAutoHideTest {

    /** A scheduler driven by hand: tasks run when the fake time passes their due time. */
    private static final class FakeScheduler implements ControlsAutoHide.Scheduler {
        private final class Task {
            final Runnable run;
            final long due;
            boolean cancelled;

            Task(Runnable run, long due) {
                this.run = run;
                this.due = due;
            }
        }

        private final List<Task> tasks = new ArrayList<>();
        private long now;
        /** When set, cancelled tasks still run, as a racing real timer might. */
        boolean ignoreCancel;

        @Override
        public ControlsAutoHide.Cancellable schedule(Runnable task, long delayMillis) {
            Task t = new Task(task, now + delayMillis);
            tasks.add(t);
            return () -> t.cancelled = true;
        }

        void advance(long millis) {
            now += millis;
            List<Task> due = new ArrayList<>();
            for (Iterator<Task> it = tasks.iterator(); it.hasNext(); ) {
                Task t = it.next();
                if (t.due <= now) {
                    due.add(t);
                    it.remove();
                }
            }
            for (Task t : due) {
                if (!t.cancelled || ignoreCancel) {
                    t.run.run();
                }
            }
        }

        int live() {
            int n = 0;
            for (Task t : tasks) {
                n += t.cancelled ? 0 : 1;
            }
            return n;
        }
    }

    private final FakeScheduler scheduler = new FakeScheduler();
    private final List<String> calls = new ArrayList<>();
    private final ControlsAutoHide autoHide = new ControlsAutoHide(scheduler, 3000, new ControlsAutoHide.Controls() {
        @Override
        public void showControls() {
            calls.add("show");
        }

        @Override
        public void hideControls() {
            calls.add("hide");
        }
    });

    @Test
    public void uiHlp01_hidesAfterTheDelay() {
        autoHide.start();
        scheduler.advance(2999);
        assertFalse(autoHide.isHidden());
        assertEquals(List.of(), calls);
        scheduler.advance(1);
        assertTrue(autoHide.isHidden());
        assertEquals(List.of("hide"), calls);
    }

    @Test
    public void uiHlp01_touchShowsAndRestartsTheDelay() {
        autoHide.start();
        scheduler.advance(3000);
        autoHide.onUserInteraction();
        assertFalse(autoHide.isHidden());
        assertEquals(List.of("hide", "show"), calls);
        scheduler.advance(2000);
        autoHide.onUserInteraction(); // touch while shown: no extra show, delay starts again
        assertEquals(List.of("hide", "show"), calls);
        scheduler.advance(2999);
        assertFalse(autoHide.isHidden());
        scheduler.advance(1);
        assertTrue(autoHide.isHidden());
        assertEquals(List.of("hide", "show", "hide"), calls);
        assertEquals("only one pending task at a time", 0, scheduler.live());
    }

    @Test
    public void uiHlp01_noCallbackAfterStop() {
        autoHide.start();
        scheduler.advance(1000);
        autoHide.stop();
        scheduler.advance(10_000);
        autoHide.onUserInteraction();
        scheduler.advance(10_000);
        assertEquals(List.of(), calls);
        assertFalse(autoHide.isArmed());
        assertEquals(0, scheduler.live());
    }

    @Test
    public void uiHlp01_staleTaskThatStillFiresDoesNothing() {
        scheduler.ignoreCancel = true;
        autoHide.start();
        scheduler.advance(1000);
        autoHide.onUserInteraction(); // reschedules; the first task is stale
        scheduler.advance(2000);      // the stale task fires at 3000 ms
        assertFalse(autoHide.isHidden());
        autoHide.stop();
        scheduler.advance(5000);
        assertEquals(List.of(), calls);
    }

    @Test
    public void uiHlp01_restartAfterStopShowsHiddenControls() {
        autoHide.start();
        scheduler.advance(3000);
        autoHide.stop();
        autoHide.start();
        assertEquals(List.of("hide", "show"), calls);
        scheduler.advance(3000);
        assertEquals(List.of("hide", "show", "hide"), calls);
    }

    @Test(expected = IllegalArgumentException.class)
    public void delayMustBePositive() {
        new ControlsAutoHide(scheduler, 0, ControlsAutoHide.views());
    }
}
