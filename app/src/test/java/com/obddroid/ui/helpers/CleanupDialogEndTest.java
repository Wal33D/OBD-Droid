package com.obddroid.ui.helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CleanupDialogEndTest {

    /** An activity in a chosen state. */
    private static CleanupDialogEnd.Host host(boolean finishing, boolean destroyed) {
        return new CleanupDialogEnd.Host() {
            @Override
            public boolean isFinishing() {
                return finishing;
            }

            @Override
            public boolean isDestroyed() {
                return destroyed;
            }
        };
    }

    /** A dialog that counts its dismissals, and throws like the framework when its window is gone. */
    private static final class FakeDialog implements CleanupDialogEnd.Shown {
        boolean showing = true;
        boolean windowGone;
        int dismissals;

        @Override
        public boolean isShowing() {
            return showing;
        }

        @Override
        public void dismiss() {
            if (windowGone) {
                throw new IllegalArgumentException("View not attached to window manager");
            }
            dismissals++;
            showing = false;
        }
    }

    private int reports;

    private void report() {
        reports++;
    }

    @Test
    public void aLiveActivityGetsTheDialogClosedAndTheResult() {
        FakeDialog dialog = new FakeDialog();

        assertTrue(CleanupDialogEnd.finish(host(false, false), dialog, this::report));

        assertEquals(1, dialog.dismissals);
        assertEquals(1, reports);
    }

    @Test
    public void aDestroyedActivityIsLeftAlone() {
        FakeDialog dialog = new FakeDialog();
        // The window went with the activity: a dismiss here is the crash of obd-dow.
        dialog.windowGone = true;

        assertFalse(CleanupDialogEnd.finish(host(false, true), dialog, this::report));

        assertEquals(0, dialog.dismissals);
        assertEquals(0, reports);
    }

    @Test
    public void aFinishingActivityIsLeftAlone() {
        FakeDialog dialog = new FakeDialog();

        assertFalse(CleanupDialogEnd.finish(host(true, false), dialog, this::report));

        assertEquals(0, dialog.dismissals);
        assertEquals(0, reports);
    }

    @Test
    public void aDialogThatIsNoLongerShowingIsNotDismissedButTheResultIsStillReported() {
        FakeDialog dialog = new FakeDialog();
        dialog.showing = false;

        assertTrue(CleanupDialogEnd.finish(host(false, false), dialog, this::report));

        assertEquals(0, dialog.dismissals);
        assertEquals(1, reports);
    }

    @Test
    public void aCallerThatAskedForNoResultStillGetsTheDialogClosed() {
        FakeDialog dialog = new FakeDialog();

        assertTrue(CleanupDialogEnd.finish(host(false, false), dialog, null));

        assertEquals(1, dialog.dismissals);
    }

    @Test
    public void aDialogOpenedWithoutAnActivityIsClosedAsBefore() {
        FakeDialog dialog = new FakeDialog();

        assertTrue(CleanupDialogEnd.hostAlive(null));
        assertTrue(CleanupDialogEnd.finish(null, dialog, this::report));

        assertEquals(1, dialog.dismissals);
        assertEquals(1, reports);
    }

    @Test
    public void hostAliveIsFalseOnceFinishingOrDestroyed() {
        assertTrue(CleanupDialogEnd.hostAlive(host(false, false)));
        assertFalse(CleanupDialogEnd.hostAlive(host(true, false)));
        assertFalse(CleanupDialogEnd.hostAlive(host(false, true)));
        assertFalse(CleanupDialogEnd.hostAlive(host(true, true)));
    }
}
