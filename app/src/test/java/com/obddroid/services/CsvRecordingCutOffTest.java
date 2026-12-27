package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.Service;
import android.content.Intent;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * When Android ends the app during a recording, the driver is told once which files hold the saved
 * part, and the service that Android starts again ends itself (obd-a1rm).
 */
public class CsvRecordingCutOffTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** Not on the storage of the recordings. */
    @Rule
    public final TemporaryFolder noBackup = new TemporaryFolder();

    private final ValueStore store = LinkService.get().values();
    /** The files named in each notice that a recording was cut off. */
    private final List<List<File>> notices = new ArrayList<>();
    /** Where the process of now remembers the files; the next one gets a copy. */
    private File mark;
    private int processes;
    private TestRecorder recorder;

    @Before
    public void record() {
        mark = nextMark();
        store.clear(ValueStore.ANY);
        recorder = newProcess();
        recorder.start();
    }

    @After
    public void tearDown() {
        recorder.close();
        store.clear(ValueStore.ANY);
    }

    @Test
    public void theServiceThatAndroidStartsAgainSaysWhatWasSavedAndEnds() {
        readAndWrite(0x0D, 61);
        List<File> saved = files();
        assertEquals(1, saved.size());
        appIsEnded();

        assertEquals(Service.START_NOT_STICKY, recorder.onStartCommand(null, 0, 7));

        assertEquals(Collections.singletonList(saved), notices);
        assertEquals(Collections.singletonList(7), recorder.endedAfter);
        assertFalse("not started again by itself", CsvLoggingState.isRecording());
        assertTrue("only the one notice", recorder.told.isEmpty());

        recorder.onStartCommand(null, 0, 8);
        appIsEnded();
        recorder.onStartCommand(null, 0, 1);
        assertEquals("told once", 1, notices.size());
    }

    /** Else the driver would hear of the cut-off only when the app is opened the next time. */
    @Test
    public void androidIsAskedToStartTheServiceOfARecordingAgain() {
        recorder.stop();
        Intent start = new Intent() {
            @Override
            public String getAction() {
                return CsvLoggingService.ACTION_START;
            }
        };
        assertEquals(Service.START_STICKY, recorder.onStartCommand(start, 0, 3));
    }

    @Test
    public void everyFileOfTheRecordingIsNamed() {
        readAndWrite(0x0D, 61);
        readAndWrite(0x05, 83); // a new column, so a new file
        List<File> saved = files();
        assertEquals(2, saved.size());
        appIsEnded();

        recorder.onStartCommand(null, 0, 1);

        assertEquals(1, notices.size());
        List<File> named = new ArrayList<>(notices.get(0));
        Collections.sort(named);
        assertEquals(saved, named);
    }

    @Test
    public void nothingIsSaidWhenNoRowWasWrittenButTheServiceStillEnds() {
        put(0x0D, 61);
        appIsEnded();

        recorder.onStartCommand(null, 0, 3);

        assertTrue(notices.isEmpty());
        assertEquals(Collections.singletonList(3), recorder.endedAfter);
    }

    @Test
    public void aFileThatWasOpenedButGotNoRowIsNotNamed() {
        put(0x0D, 61);
        recorder.space = 0;
        recorder.time.advance(10_000);
        recorder.automaticTimer.run();
        appIsEnded(); // before the main thread heard of the error

        recorder.onStartCommand(null, 0, 1);

        assertTrue(notices.isEmpty());
    }

    @Test
    public void aRecordingThatWasStoppedPausedOrFailedWasNotCutOff() {
        readAndWrite(0x0D, 61);
        recorder.stop();
        assertNothingWasCutOff();

        recorder.start();
        readAndWrite(0x0D, 62);
        recorder.pass(60_000);
        assertFalse(CsvLoggingState.isRecording());
        assertNothingWasCutOff();

        recorder.start();
        readAndWrite(0x0D, 63);
        recorder.space = 0;
        readAndWrite(0x0D, 64);
        assertFalse(CsvLoggingState.isRecording());
        assertNothingWasCutOff();
    }

    /** A screen may open at any time. */
    @Test
    public void aRecordingThatRunsOrIsJustEndingIsNotTakenForOneThatWasCutOff() {
        readAndWrite(0x0D, 61);
        recorder.cutOff.tellOnce(recorder);
        assertTrue(notices.isEmpty());

        recorder.stopWithoutMainThread();
        assertFalse(CsvLoggingState.isRecording());
        recorder.cutOff.tellOnce(recorder);
        assertTrue(notices.isEmpty());
    }

    @Test
    public void theLateEndOfAnEarlierRecordingDoesNotForgetTheNextOne() {
        readAndWrite(0x0D, 61);
        List<File> earlier = files();
        recorder.stopWithoutMainThread();
        recorder.start();
        put(0x0D, 62);
        recorder.pass(10_000); // the earlier one's end comes here, after the new one's first rows
        List<File> next = files();
        next.removeAll(earlier);
        assertEquals(1, next.size());
        appIsEnded();

        recorder.onStartCommand(null, 0, 1);

        assertEquals(Collections.singletonList(next), notices);
    }

    /** Its writer may be slow, and the next recording has nothing on the disk yet (obd-v60a). */
    @Test
    public void theLastFileOfAStoppedRecordingIsNotRememberedForTheNextOne() {
        CsvLoggingService.CsvWriterThread earlier = recorder.writer;
        recorder.stop();
        recorder.start();
        earlier.whenFileSaved.accept(Collections.singletonList(new File(folder.getRoot(), "earlier.csv")));
        appIsEnded();

        recorder.onStartCommand(null, 0, 1);

        assertTrue(notices.isEmpty());
    }

    /** Every start of the app comes through here, so it would fail each time (obd-v60a). */
    @Test
    public void anErrorInTheNoticeDoesNotComeBackAtTheNextStart() {
        readAndWrite(0x0D, 61);
        appIsEnded();
        recorder.cutOff.notice = (context, files) -> {
            throw new IllegalStateException("no notice");
        };
        assertThrows(IllegalStateException.class, () -> recorder.cutOff.tellOnce(recorder));
        appIsEnded();

        recorder.cutOff.tellOnce(recorder);

        assertTrue(notices.isEmpty());
    }

    @Test
    public void aRecordingStartedBeforeAnythingWasSaidDoesNotHideIt() {
        readAndWrite(0x0D, 61);
        List<File> saved = files();
        appIsEnded();

        recorder.start();

        assertEquals(Collections.singletonList(saved), notices);
        assertTrue(CsvLoggingState.isRecording());
    }

    @Test
    public void theTextIsItsOwn() {
        int cutOff = CsvLoggingService.STATUS_CUT_OFF;
        assertEquals(R.string.csv_logging_cut_off, CsvLoggingService.finishedText(cutOff));
        assertEquals(R.plurals.csv_logging_cut_off_files, CsvLoggingService.finishedFilesText(cutOff));
    }

    /** The next recording may already run, or have ended, when the driver sees the notice. */
    @Test
    public void theNoticeAndItsShareButtonAreNotThoseOfAnotherRecording() {
        int cutOff = CsvLoggingService.STATUS_CUT_OFF;
        assertNotEquals(CsvLoggingService.NOTIFICATION_ID, CsvLoggingService.finishedNotificationId(cutOff));
        for (int status : new int[]{CsvLoggingService.STATUS_STOPPED, CsvLoggingService.STATUS_AUTO_PAUSED,
                CsvLoggingService.STATUS_STORAGE_FAILED}) {
            assertEquals("takes the place of the running one's", CsvLoggingService.NOTIFICATION_ID,
                    CsvLoggingService.finishedNotificationId(status));
            assertNotEquals(CsvLoggingService.shareRequest(cutOff), CsvLoggingService.shareRequest(status));
        }
    }

    /** The storage is full for the mark too, so it cannot be forgotten by writing (obd-yh39). */
    @Test
    public void aRecordingThatEndedForLackOfStorageIsNeverSaidToBeCutOff() {
        readAndWrite(0x0D, 61);
        recorder.space = 0;
        readAndWrite(0x0D, 62);
        assertFalse(CsvLoggingState.isRecording());

        for (int start = 0; start < 3; start++) {
            appIsEnded();
            recorder.space = 0;
            recorder.cutOff.tellOnce(recorder);
        }
        assertTrue(notices.isEmpty());
    }

    @Test
    public void onAFullStorageARealCutOffIsStillToldOnlyOnce() {
        readAndWrite(0x0D, 61);
        List<File> saved = files();

        for (int start = 0; start < 3; start++) {
            appIsEnded();
            recorder.space = 0;
            recorder.cutOff.tellOnce(recorder);
        }
        assertEquals(Collections.singletonList(saved), notices);
    }

    @Test
    public void whenALaterFileCannotBeRememberedTheEarlierOnesStillAre() {
        assertEarlierFilesAreRememberedWithRoomFor(0);
    }

    /** The error can also come in the middle of the mark (obd-v60a). */
    @Test
    public void aHalfWrittenMarkDoesNotTakeThePlaceOfTheEarlierOne() {
        assertEarlierFilesAreRememberedWithRoomFor(5);
    }

    private void assertEarlierFilesAreRememberedWithRoomFor(int bytes) {
        readAndWrite(0x0D, 61);
        List<File> saved = files();
        recorder.space = bytes;
        List<File> more = new ArrayList<>(saved);
        more.add(new File(folder.getRoot(), "more.csv"));
        recorder.cutOff.saved(recorder.writer, more);
        appIsEnded();

        recorder.cutOff.tellOnce(recorder);

        assertEquals(Collections.singletonList(saved), notices);
        assertEquals("no half-written mark is left", 0, noBackup.getRoot().listFiles(
                (dir, name) -> name.endsWith(".new")).length);
    }

    private void assertNothingWasCutOff() {
        CutOffRecording nextProcess = new CutOffRecording(mark, ArrayList::new);
        nextProcess.notice = (context, files) -> notices.add(files);
        nextProcess.tellOnce(recorder);
        assertTrue(notices.isEmpty());
    }

    /** Only what is on the disk is left; the old process does nothing more to it. */
    private void appIsEnded() {
        File left = nextMark();
        if (mark.exists()) {
            try {
                Files.copy(mark.toPath(), left.toPath());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
        recorder.close();
        store.clear(ValueStore.ANY);
        mark = left;
        recorder = newProcess();
    }

    private File nextMark() {
        return new File(noBackup.getRoot(), "mark" + processes++);
    }

    private TestRecorder newProcess() {
        TestRecorder started = new TestRecorder(folder.getRoot());
        started.cutOff = new CutOffRecording(mark, ArrayList::new) {
            @Override
            FileOutputStream open(File file) throws IOException {
                if (started.space <= 0) {
                    throw new IOException("No space left on device");
                }
                return new FileOutputStream(file) {
                    @Override
                    public void write(byte[] all) throws IOException {
                        int fit = (int) Math.min(all.length, started.space);
                        write(all, 0, fit);
                        if (fit < all.length) {
                            throw new IOException("No space left on device");
                        }
                    }
                };
            }
        };
        started.cutOff.notice = (context, files) -> notices.add(files);
        return started;
    }

    private void readAndWrite(int pid, double value) {
        put(pid, value);
        recorder.pass(10_000);
    }

    private void put(int pid, double value) {
        store.put(DecodedValue.replayed(0x01, pid, "value", "PID " + pid, "", 0, value, null, 0x7E8));
    }

    private List<File> files() {
        List<File> files = new ArrayList<>(Arrays.asList(folder.getRoot().listFiles()));
        Collections.sort(files);
        return files;
    }
}
