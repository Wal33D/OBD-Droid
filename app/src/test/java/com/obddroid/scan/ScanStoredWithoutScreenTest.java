package com.obddroid.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * obd-e04: the scan service stores a finished scan itself, once, whether or not a screen listens,
 * and a scan screen opened afterwards gets a result that no screen has shown. A cancelled or
 * failed scan is not stored.
 */
public class ScanStoredWithoutScreenTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private File filesDir;
    private ScanResultsManager results;
    private Service service;

    @Before
    public void setUp() throws Exception {
        filesDir = folder.newFolder("files");
        results = openStore();
        service = new Service();
    }

    /** A store on the same files, as after the app was started again. */
    private ScanResultsManager openStore() {
        return new ScanResultsManager(new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getFilesDir() {
                return filesDir;
            }
        });
    }

    /** The scan service with its own stages and store, run on the test's thread. */
    private final class Service extends ScanOrchestrator {
        List<ScanStage> stages = Arrays.asList(new Stage("one"), new Stage("two"));
        String connection;

        @Override
        String connectionId() {
            return connection;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return folder.getRoot();
        }

        @Override
        List<ScanStage> buildStageList() {
            return stages;
        }

        @Override
        ScanResultsManager scanResults() {
            return results;
        }

        void scan() {
            executeScan(null, ScanConfiguration.getDefault());
        }
    }

    private static class Stage implements ScanStage {
        private final String id;

        Stage(String id) {
            this.id = id;
        }

        @Override
        public String getId() {
            return id;
        }

        @Override
        public String getDisplayName() {
            return id;
        }

        @Override
        public int getEstimatedDurationSeconds() {
            return 1;
        }

        @Override
        public StageResult execute(ScanContext context) throws InterruptedException {
            return StageResult.skipped("nothing to do");
        }

        @Override
        public boolean shouldSkip(ScanContext context) {
            return false;
        }
    }

    /** A scan screen, reduced to how a scan ended and what was stored when it was told. */
    private final class Screen implements ScanOrchestrator.ScanProgressListener {
        final List<ScanReport> completed = new ArrayList<>();
        final List<StageResult> stageResults = new ArrayList<>();
        int storedWhenTold = -1;
        int cancelled;

        @Override
        public void onScanStarted(int totalStages) {
        }

        @Override
        public void onStageStarted(int stageIndex, String stageName) {
        }

        @Override
        public void onStageCompleted(int stageIndex, StageResult result) {
            stageResults.add(result);
        }

        @Override
        public void onScanCompleted(ScanReport report) {
            storedWhenTold = storedScans();
            completed.add(report);
        }

        @Override
        public void onScanCancelled() {
            cancelled++;
        }

        @Override
        public void onScanFailed(Exception error) {
        }
    }

    private int storedScans() {
        return results.getRecentScanSummaries(10).size();
    }

    @Test
    public void aScanThatFinishesWithNoScreenIsStored() {
        service.scan();

        assertEquals(1, storedScans());
        assertEquals(2, results.getLatestScan().getStageResults().size());
    }

    @Test
    public void aScanThatFinishesWithAScreenIsStoredOnceBeforeTheScreenIsTold() {
        Screen screen = new Screen();
        service.setProgressListener(screen);

        service.scan();

        assertEquals(1, screen.completed.size());
        assertEquals(1, screen.storedWhenTold);
        assertEquals(1, storedScans());
    }

    @Test
    public void aScanCancelledBetweenStagesIsNotStored() {
        Screen screen = new Screen();
        service.setProgressListener(screen);
        service.stages = Arrays.asList(cancelling(), new Stage("two"));

        service.scan();

        assertCancelledAndNotStored(screen);
    }

    @Test
    public void aScanCancelledInsideAStageIsNotStored() {
        Screen screen = new Screen();
        service.setProgressListener(screen);
        service.stages = Arrays.asList(new Stage("interrupted") {
            @Override
            public StageResult execute(ScanContext context) throws InterruptedException {
                context.cancel();
                context.checkCancelled();
                return super.execute(context);
            }
        }, new Stage("two"));

        service.scan();

        assertCancelledAndNotStored(screen);
    }

    @Test
    public void aScanCancelledDuringItsLastStageIsNotStored() {
        Screen screen = new Screen();
        service.setProgressListener(screen);
        service.stages = Arrays.asList(new Stage("one"), cancelling());

        service.scan();

        assertCancelledAndNotStored(screen);
    }

    @Test
    public void aScanThatFailsIsNotStored() {
        service.stages = Arrays.asList(new Stage("broken") {
            @Override
            public boolean shouldSkip(ScanContext context) {
                throw new IllegalStateException("broken");
            }
        });

        boolean failed = false;
        try {
            service.scan();
        } catch (IllegalStateException e) {
            failed = true;
        }

        assertTrue(failed);
        assertFalse(results.hasScans());
    }

    /** obd-6o6j: without this the stage's row says "running" for good. */
    @Test
    public void aStageThatThrowsIsReportedToTheScreenAsFailed() {
        Screen screen = new Screen();
        service.setProgressListener(screen);
        service.stages = Arrays.asList(new Stage("broken") {
            @Override
            public StageResult execute(ScanContext context) {
                throw new IllegalStateException("broken");
            }
        }, new Stage("two"));

        service.scan();

        assertEquals(2, screen.stageResults.size());
        assertEquals(StageResult.Status.FAILED, screen.stageResults.get(0).getStatus());
        assertFalse(screen.completed.get(0).isSuccess());
    }

    /** obd-ijwv: the screen was never told that this scan started. */
    @Test
    public void aScreenOpenedDuringAScanGetsTheProgressAndTheStepsAfterIt() {
        Screen screen = new Screen();
        ScanProgress[] given = new ScanProgress[1];
        service.stages = Arrays.asList(new Stage("one"), new Stage("two") {
            @Override
            public StageResult execute(ScanContext context) throws InterruptedException {
                given[0] = service.setProgressListener(screen);
                return super.execute(context);
            }
        }, new Stage("three"));

        service.scan();

        assertEquals(3, given[0].getTotalStages());
        assertEquals(1, given[0].getCompletedStages());
        assertEquals("one", given[0].getFinishedStages().get(0).getName());
        assertEquals("two", given[0].getCurrentStage());
        assertEquals("the stages that ended after the screen opened", 2, screen.stageResults.size());
    }

    /** obd-dw35: the only thing that tells whose scan it is when the car reports no VIN. */
    @Test
    public void aScanIsStoredWithTheConnectionItWasMadeOn() {
        service.connection = "connection 1";

        service.scan();

        assertEquals("connection 1", results.getLatestScanSummaryModel().connectionId);
        assertEquals("after a restart", "connection 1", openStore().getLatestScanSummaryModel().connectionId);
    }

    @Test
    public void aScanThatSawTwoConnectionsIsStoredWithNeither() {
        service.connection = "connection 1";
        service.stages = Arrays.asList(new Stage("one"), new Stage("two") {
            @Override
            public StageResult execute(ScanContext context) throws InterruptedException {
                service.connection = "connection 2";
                return super.execute(context);
            }
        });

        service.scan();

        assertNull(results.getLatestScanSummaryModel().connectionId);
        assertNull(openStore().getLatestScanSummaryModel().connectionId);
    }

    @Test
    public void withNoScanRunningThereIsNoProgress() {
        assertNull(service.setProgressListener(new Screen()));

        service.scan();
        assertNull("after a finished scan", service.setProgressListener(new Screen()));

        service.stages = Arrays.asList(cancelling());
        service.scan();
        assertNull("after a cancelled scan", service.setProgressListener(new Screen()));
    }

    @Test
    public void aScreenOpenedAfterwardsGetsTheUnseenResultOnce() {
        service.scan();

        ScanReport unseen = results.takeUnshownScan();

        assertNotNull("the result nobody saw is not offered", unseen);
        assertEquals(results.getLatestScan().getScanId(), unseen.getScanId());
        assertNull("the result is offered a second time", results.takeUnshownScan());
    }

    @Test
    public void aResultAScreenHasShownIsNotOfferedAgain() {
        service.scan();

        results.markScanShown(results.getLatestScan().getScanId());

        assertNull(results.takeUnshownScan());
        assertNull(openStore().takeUnshownScan());
    }

    @Test
    public void theUnseenResultOutlivesTheProcess() {
        service.scan();

        ScanReport unseen = openStore().takeUnshownScan();

        assertNotNull(unseen);
        assertEquals(2, unseen.getStageResults().size());
        assertNull(openStore().takeUnshownScan());
    }

    @Test
    public void withNoScanStoredThereIsNothingToShow() {
        assertNull(results.takeUnshownScan());
    }

    private Stage cancelling() {
        return new Stage("cancelling") {
            @Override
            public StageResult execute(ScanContext context) throws InterruptedException {
                context.cancel();
                return super.execute(context);
            }
        };
    }

    private void assertCancelledAndNotStored(Screen screen) {
        assertEquals(1, screen.cancelled);
        assertTrue(screen.completed.isEmpty());
        assertFalse(results.hasScans());
    }
}
