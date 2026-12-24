package com.obddroid.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import android.content.Intent;

import org.junit.Test;

/**
 * obd-85l, ui-spec 3.1: the full-scan notification opens the main screen with
 * SINGLE_TOP | CLEAR_TOP, so a tap brings back the main screen that is already in the task
 * instead of putting a second one on top of it.
 */
public class ScanNotificationIntentTest {

    /** The unit-test android.jar's Intent stores nothing; this one remembers its flags. */
    private static final class RecordingIntent extends Intent {
        private int flags;

        @Override
        public Intent setFlags(int flags) {
            this.flags = flags;
            return this;
        }

        @Override
        public Intent addFlags(int flags) {
            this.flags |= flags;
            return this;
        }

        @Override
        public int getFlags() {
            return flags;
        }
    }

    @Test
    public void contentIntentBringsBackTheExistingMainScreen() {
        Intent intent = ScanOrchestrator.forExistingMainScreen(new RecordingIntent());

        assertEquals(
            "the content intent must carry SINGLE_TOP | CLEAR_TOP and nothing else",
            Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP,
            intent.getFlags());
    }

    @Test
    public void theFlagsGoOnTheIntentThatWasPassedIn() {
        RecordingIntent passedIn = new RecordingIntent();

        assertSame(passedIn, ScanOrchestrator.forExistingMainScreen(passedIn));
    }
}
