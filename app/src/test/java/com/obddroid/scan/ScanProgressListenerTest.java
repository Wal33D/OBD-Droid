package com.obddroid.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

/**
 * obd-d5x: the scan runs in a foreground service and outlives the scan screen. A screen that
 * closes gives the listener slot back, so the service stops calling it; a screen that closes
 * late leaves the slot of the screen that is open alone; and with nobody registered a
 * notification is dropped, also when the screen unregisters while the scan thread notifies.
 */
public class ScanProgressListenerTest {

    /** A scan screen, reduced to the number of notifications it got. */
    private static final class Screen implements ScanOrchestrator.ScanProgressListener {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public void onScanStarted(int totalStages) {
            calls.incrementAndGet();
        }

        @Override
        public void onStageStarted(int stageIndex, String stageName) {
            calls.incrementAndGet();
        }

        @Override
        public void onStageCompleted(int stageIndex, StageResult result) {
            calls.incrementAndGet();
        }

        @Override
        public void onScanCompleted(ScanReport report) {
            calls.incrementAndGet();
        }

        @Override
        public void onScanCancelled() {
            calls.incrementAndGet();
        }

        @Override
        public void onScanFailed(Exception error) {
            calls.incrementAndGet();
        }
    }

    private final ScanOrchestrator service = new ScanOrchestrator();

    /** What the scan thread does at each step of a scan. */
    private void scanStep() {
        service.notifyProgress(listener -> listener.onStageStarted(0, "stage"));
    }

    @Test
    public void theRegisteredScreenIsNotified() {
        Screen screen = new Screen();
        service.setProgressListener(screen);

        scanStep();

        assertEquals(1, screen.calls.get());
    }

    @Test
    public void aClosedScreenGetsNoMoreNotifications() {
        Screen screen = new Screen();
        service.setProgressListener(screen);
        scanStep();

        service.clearProgressListener(screen);
        scanStep();
        scanStep();

        assertEquals("the scan went on calling the screen after it closed", 1, screen.calls.get());
    }

    @Test
    public void aScreenThatClosesLateLeavesTheOpenScreenRegistered() {
        Screen closing = new Screen();
        Screen open = new Screen();
        service.setProgressListener(closing);
        service.setProgressListener(open);

        service.clearProgressListener(closing);
        scanStep();

        assertEquals("the open screen lost its registration", 1, open.calls.get());
        assertEquals(0, closing.calls.get());
    }

    @Test
    public void withNoScreenRegisteredTheNotificationIsDropped() {
        AtomicBoolean ran = new AtomicBoolean();

        service.notifyProgress(listener -> ran.set(true));

        assertFalse("a notification ran with no listener to give it", ran.get());
    }

    @Test
    public void aScreenClosingWhileTheScanNotifiesNeverYieldsANullListener() throws Exception {
        Screen screen = new Screen();
        AtomicBoolean done = new AtomicBoolean();
        AtomicBoolean sawNull = new AtomicBoolean();
        Thread screens = new Thread(() -> {
            while (!done.get()) {
                service.setProgressListener(screen);
                service.clearProgressListener(screen);
            }
        });
        screens.start();
        try {
            for (int i = 0; i < 200_000; i++) {
                service.notifyProgress(listener -> {
                    if (listener == null) {
                        sawNull.set(true);
                    }
                });
            }
        } finally {
            done.set(true);
            screens.join();
        }

        assertFalse("the scan thread was handed a null listener", sawNull.get());
    }
}
