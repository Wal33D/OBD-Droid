package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ScanScreenTeardownTest {

    private final ScanScreenTeardown teardown = new ScanScreenTeardown();
    private int ran;

    @Test
    public void closedBeforeTheServiceConnectsStillUnbinds() {
        // The screen only learns of the connection later; the binding exists from the bind call on
        teardown.onBindRequested(true);

        assertTrue(teardown.close());
    }

    @Test
    public void aRefusedBindLeavesNothingToUnbind() {
        teardown.onBindRequested(false);

        assertFalse(teardown.close());
    }

    @Test
    public void closedBeforeAnyBindLeavesNothingToUnbind() {
        assertFalse(teardown.close());
    }

    @Test
    public void unbindsOnlyOnce() {
        teardown.onBindRequested(true);

        assertTrue(teardown.close());
        assertFalse(teardown.close());
    }

    @Test
    public void workRunsWhileTheScreenIsOpen() {
        teardown.onBindRequested(true);

        teardown.whileOpen(() -> ran++).run();

        assertEquals(1, ran);
    }

    @Test
    public void workPostedBeforeTheCloseIsDroppedWhenItRunsAfterIt() {
        // The scan thread wrapped and posted this while the screen was open
        Runnable posted = teardown.whileOpen(() -> ran++);

        teardown.close();
        posted.run();

        assertEquals(0, ran);
    }

    @Test
    public void workWrappedAfterTheCloseIsDroppedToo() {
        teardown.close();

        teardown.whileOpen(() -> ran++).run();

        assertEquals(0, ran);
    }
}
