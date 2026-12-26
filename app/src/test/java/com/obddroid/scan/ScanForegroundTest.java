package com.obddroid.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import com.obddroid.connection.ObdLink;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * obd-qjwv: the scan service is started and in the foreground exactly while a scan runs. Opening
 * the scan screen shows no notification, a scan that cannot start leaves none up, and every scan
 * on one screen is protected, not only the first.
 */
public class ScanForegroundTest {

    private static final int WAIT_SECONDS = 10;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private ScanResultsManager results;
    private Service service;

    @Before
    public void setUp() throws Exception {
        File filesDir = folder.newFolder("files");
        results = new ScanResultsManager(new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getFilesDir() {
                return filesDir;
            }
        });
        service = new Service();
        service.onCreate();
    }

    @After
    public void tearDown() {
        service.onDestroy();
    }

    /** The scan service with the calls to Android written down, and one stage of its own. */
    private final class Service extends ScanOrchestrator {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final Semaphore scansLeft = new Semaphore(0);
        ObdLink link = (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(),
                new Class<?>[]{ObdLink.class}, (proxy, method, args) -> null);
        ScanStage stage = new Stage();
        boolean refuseForeground;
        boolean scanningWhenLeft;

        @Override
        void enterForeground() {
            calls.add("enter");
            if (refuseForeground) {
                throw new IllegalStateException("not allowed");
            }
        }

        @Override
        void leaveForeground() {
            scanningWhenLeft = isScanning();
            calls.add("leave");
            scansLeft.release();
        }

        @Override
        void endStart(int startId) {
            calls.add("end start " + startId);
        }

        @Override
        ObdLink vehicleLink() {
            return link;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return folder.getRoot();
        }

        @Override
        List<ScanStage> buildStageList() {
            return Collections.singletonList(stage);
        }

        @Override
        ScanResultsManager scanResults() {
            return results;
        }

        /** Starts a scan as the screen does and waits until the service is free again. */
        void scanToTheEnd() throws InterruptedException {
            startScan(ScanConfiguration.getDefault());
            assertTrue("the scan never left the foreground",
                    scansLeft.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
            while (isScanning() && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            assertFalse("the scan never ended", isScanning());
        }
    }

    private static class Stage implements ScanStage {
        volatile Thread ranOn;

        @Override
        public String getId() {
            return "one";
        }

        @Override
        public String getDisplayName() {
            return "one";
        }

        @Override
        public int getEstimatedDurationSeconds() {
            return 1;
        }

        @Override
        public StageResult execute(ScanContext context) throws InterruptedException {
            ranOn = Thread.currentThread();
            return StageResult.skipped("nothing to do");
        }

        @Override
        public boolean shouldSkip(ScanContext context) {
            return false;
        }
    }

    /** A scan screen, reduced to the reasons it was given for a scan that failed. */
    private static final class Screen implements ScanOrchestrator.ScanProgressListener {
        final List<String> failures = new ArrayList<>();

        @Override
        public void onScanStarted(int totalStages) {
        }

        @Override
        public void onStageStarted(int stageIndex, String stageName) {
        }

        @Override
        public void onStageCompleted(int stageIndex, StageResult result) {
        }

        @Override
        public void onScanCompleted(ScanReport report) {
        }

        @Override
        public void onScanCancelled() {
        }

        @Override
        public void onScanFailed(Exception error) {
            failures.add(error.getMessage());
        }
    }

    @Test
    public void openingTheScreenShowsNoNotification() {
        service.onBind(new Intent());
        service.setProgressListener(new Screen());

        assertEquals(Collections.emptyList(), service.calls);
    }

    @Test
    public void aStartWithoutAScanShowsNothingAndIsEnded() {
        service.onStartCommand(new Intent(), 0, 7);

        assertEquals(Collections.singletonList("end start 7"), service.calls);
    }

    @Test
    public void aScanWithNoVehicleLeavesNothingUp() {
        Screen screen = new Screen();
        service.setProgressListener(screen);
        service.link = null;

        service.startScan(ScanConfiguration.getDefault());

        assertEquals(Collections.emptyList(), service.calls);
        assertFalse(service.isScanning());
        assertEquals(Collections.singletonList("No vehicle connection available"), screen.failures);
    }

    @Test
    public void aScanThatAndroidRefusesLeavesNothingUpAndTheNextOneCanStart() throws Exception {
        Screen screen = new Screen();
        service.setProgressListener(screen);
        service.refuseForeground = true;

        service.startScan(ScanConfiguration.getDefault());

        assertEquals(Arrays.asList("enter", "leave"), service.calls);
        assertFalse(service.isScanning());
        assertEquals(1, screen.failures.size());
        assertFalse("the refused scan was stored", results.hasScans());

        service.scansLeft.drainPermits();
        service.refuseForeground = false;
        service.scanToTheEnd();
        assertTrue(results.hasScans());
    }

    @Test
    public void twoScansInARowEachEnterTheForegroundOnceAndLeaveItOnce() throws Exception {
        service.scanToTheEnd();
        service.scanToTheEnd();

        assertEquals(Arrays.asList("enter", "leave", "enter", "leave"), service.calls);
    }

    @Test
    public void aScanThatFailsLeavesTheForeground() throws Exception {
        service.stage = new Stage() {
            @Override
            public boolean shouldSkip(ScanContext context) {
                throw new IllegalStateException("broken");
            }
        };

        service.scanToTheEnd();

        assertEquals(Arrays.asList("enter", "leave"), service.calls);
    }

    /** Otherwise a scan started right then loses its own foreground state to the ended one. */
    @Test
    public void noNewScanCanStartBeforeTheOldOneHasLeftTheForeground() throws Exception {
        service.scanToTheEnd();

        assertTrue(service.scanningWhenLeft);
    }

    /** startScan() starts the service itself, and Android delivers that start a little later. */
    @Test
    public void theStartOfARunningScanIsNotEnded() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        service.stage = new Stage() {
            @Override
            public StageResult execute(ScanContext context) throws InterruptedException {
                running.countDown();
                goOn.await(WAIT_SECONDS, TimeUnit.SECONDS);
                return super.execute(context);
            }
        };
        service.startScan(ScanConfiguration.getDefault());
        assertTrue(running.await(WAIT_SECONDS, TimeUnit.SECONDS));

        service.onStartCommand(new Intent(), 0, 1);

        assertEquals(Collections.singletonList("enter"), service.calls);
        goOn.countDown();
        assertTrue(service.scansLeft.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    public void theScanThreadEndsWithTheService() throws Exception {
        Stage stage = new Stage();
        service.stage = stage;
        service.scanToTheEnd();

        service.onDestroy();

        stage.ranOn.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        assertFalse("the scan thread was left behind", stage.ranOn.isAlive());
    }
}
