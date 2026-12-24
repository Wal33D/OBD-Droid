package com.obddroid.ui.valueviews;

import static android.view.MotionEvent.ACTION_CANCEL;
import static android.view.MotionEvent.ACTION_DOWN;
import static android.view.MotionEvent.ACTION_MOVE;
import static android.view.MotionEvent.ACTION_POINTER_DOWN;
import static android.view.MotionEvent.ACTION_POINTER_UP;
import static android.view.MotionEvent.ACTION_UP;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.ui.widgets.ControlsAutoHide;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * docs/ui-spec.md 3.10 on the value screens (obd-odl): the tap that brings the hidden controls
 * back only shows them; it is not also passed to what is under the finger. Under a fake clock,
 * with the action numbers of touch events and no views.
 */
public class RevealTapTest {

    private static final long DELAY = ControlsAutoHide.DEFAULT_DELAY_MILLIS;

    /** A timer moved by hand. */
    private static final class FakeClock implements ControlsAutoHide.Scheduler {
        private final List<Runnable> tasks = new ArrayList<>();
        private final List<Long> due = new ArrayList<>();
        private long now;

        @Override
        public ControlsAutoHide.Cancellable schedule(Runnable task, long delayMillis) {
            tasks.add(task);
            due.add(now + delayMillis);
            return () -> {
                int at = tasks.indexOf(task);
                if (at >= 0) {
                    tasks.remove(at);
                    due.remove(at);
                }
            };
        }

        void advance(long millis) {
            now += millis;
            for (int i = 0; i < tasks.size(); ) {
                if (due.get(i) <= now) {
                    due.remove(i);
                    tasks.remove(i).run();
                } else {
                    i++;
                }
            }
        }
    }

    /** Counts what the controls were told. */
    private static final class Bar implements ControlsAutoHide.Controls {
        int shown;
        int hidden;

        @Override
        public void showControls() {
            shown++;
        }

        @Override
        public void hideControls() {
            hidden++;
        }
    }

    private final FakeClock clock = new FakeClock();
    private final Bar bar = new Bar();
    private final ControlsAutoHide autoHide = new ControlsAutoHide(clock, DELAY, bar);
    private final RevealTap tap = new RevealTap(autoHide);

    @Before
    public void resumed() {
        autoHide.start();
    }

    private void letTheControlsHide() {
        clock.advance(DELAY);
        assertTrue(autoHide.isHidden());
    }

    @Test
    public void theTapThatBringsTheControlsBackIsNotPassedOn() {
        letTheControlsHide();

        // the finger is where Back appears: nothing of this tap may reach it
        assertTrue("down", tap.swallows(ACTION_DOWN));
        assertFalse("the controls are back", autoHide.isHidden());
        assertEquals(1, bar.shown);
        assertTrue("up", tap.swallows(ACTION_UP));
    }

    @Test
    public void theWholeGestureOfThatTapIsSwallowedDownToUp() {
        letTheControlsHide();

        assertTrue(tap.swallows(ACTION_DOWN));
        assertTrue(tap.swallows(ACTION_MOVE));
        assertTrue(tap.swallows(ACTION_POINTER_DOWN)); // a second finger joins
        assertTrue(tap.swallows(ACTION_MOVE));
        assertTrue(tap.swallows(ACTION_POINTER_UP));
        assertTrue(tap.swallows(ACTION_MOVE));
        assertTrue(tap.swallows(ACTION_UP));
    }

    @Test
    public void theNextTapWorksAsBefore() {
        letTheControlsHide();
        tap.swallows(ACTION_DOWN);
        tap.swallows(ACTION_UP);

        assertFalse(tap.swallows(ACTION_DOWN));
        assertFalse(tap.swallows(ACTION_MOVE));
        assertFalse(tap.swallows(ACTION_UP));
        assertEquals("shown once, by the first tap", 1, bar.shown);
    }

    @Test
    public void aCancelledGestureEndsTheSwallowingToo() {
        letTheControlsHide();
        assertTrue(tap.swallows(ACTION_DOWN));
        assertTrue(tap.swallows(ACTION_CANCEL));

        assertFalse(tap.swallows(ACTION_DOWN));
        assertFalse(tap.swallows(ACTION_UP));
    }

    @Test
    public void withTheControlsShowingEveryTouchIsPassedOnAndTheDelayStartsAgain() {
        clock.advance(DELAY - 1000);

        assertFalse(tap.swallows(ACTION_DOWN));
        assertFalse(tap.swallows(ACTION_MOVE));
        assertFalse(tap.swallows(ACTION_UP));

        clock.advance(DELAY - 1);
        assertFalse("the touch started the delay again", autoHide.isHidden());
        clock.advance(1);
        assertTrue(autoHide.isHidden());
    }

    @Test
    public void theSwallowedTapStartsTheDelayAgain() {
        letTheControlsHide();
        tap.swallows(ACTION_DOWN);
        tap.swallows(ACTION_UP);

        clock.advance(DELAY - 1);
        assertFalse(autoHide.isHidden());
        clock.advance(1);
        assertTrue(autoHide.isHidden());
        assertEquals(2, bar.hidden);
    }

    @Test
    public void aGestureThatBeganWithTheControlsShowingIsPassedOnWholeEvenIfTheyHideMeanwhile() {
        assertFalse(tap.swallows(ACTION_DOWN));
        letTheControlsHide(); // a long press outlasts the delay

        assertFalse(tap.swallows(ACTION_MOVE));
        assertFalse(tap.swallows(ACTION_UP));
        assertTrue("only a new touch brings them back", autoHide.isHidden());
    }

    @Test
    public void aTouchThatShowsNothingIsPassedOn() {
        letTheControlsHide();
        autoHide.stop(); // paused: a touch no longer shows the controls

        assertFalse(tap.swallows(ACTION_DOWN));
        assertFalse(tap.swallows(ACTION_UP));
        assertTrue(autoHide.isHidden());
    }

    @Test
    public void aTouchThatStartsWithoutItsDownIsPassedOn() {
        letTheControlsHide();

        // the down went elsewhere (to a dialog that closed): the rest shows and swallows nothing
        assertFalse(tap.swallows(ACTION_MOVE));
        assertFalse(tap.swallows(ACTION_UP));
        assertTrue(autoHide.isHidden());
    }
}
