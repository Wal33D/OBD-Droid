package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.FakePhone;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * When the phone's storage is full or goes away the recording ends, and the driver is told so once,
 * with the files that hold what was saved before (obd-ssxt).
 */
public class CsvRecordingStorageFailureTest {

    private static final int FAILED = CsvLoggingService.STATUS_STORAGE_FAILED;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final ValueStore store = LinkService.get().values();
    private TestRecorder recorder;

    @Before
    public void record() {
        store.clear(ValueStore.ANY);
        recorder = new TestRecorder(folder.getRoot());
        recorder.start();
    }

    @After
    public void tearDown() {
        recorder.close();
        store.clear(ValueStore.ANY);
    }

    @Test
    public void aFullStorageEndsTheRecordingAndIsToldOnceWithTheSavedPart() throws IOException {
        readAndWrite(0x0D, 61);
        String saved = "[" + onlyFile().getName() + "]";
        assertTrue(recorder.told.isEmpty());

        recorder.space = 5;
        readAndWrite(0x0D, 62);

        assertFalse(CsvLoggingState.isRecording());
        assertFalse(LinkService.get().liveDataUsers().isNeeded());
        assertEquals(Arrays.asList("notification " + FAILED + " " + saved, "message " + FAILED + " " + saved),
                recorder.told);
        List<String> lines = Files.readAllLines(onlyFile().toPath(), StandardCharsets.UTF_8);
        assertEquals("timestamp,0D_VALUE", lines.get(0));
        assertTrue(lines.get(1), lines.get(1).endsWith(",61"));

        recorder.stop();
        readAndWrite(0x0D, 63);
        assertEquals("not told again", 2, recorder.told.size());
    }

    @Test
    public void theFilesWrittenBeforeAreStillNamedWhenNoNewOneCanBeMade() {
        readAndWrite(0x0D, 61);
        String saved = "[" + onlyFile().getName() + "]";

        recorder.storageThere = false;
        readAndWrite(0x05, 83); // a new column, so a new file

        assertEquals(Arrays.asList("notification " + FAILED + " " + saved, "message " + FAILED + " " + saved),
                recorder.told);
    }

    @Test
    public void aFileThatGotNothingIsNotNamedAndNotLeftBehind() {
        recorder.space = 0;
        readAndWrite(0x0D, 61);

        assertFalse(CsvLoggingState.isRecording());
        assertEquals(Arrays.asList("notification " + FAILED + " []", "message " + FAILED + " []"), recorder.told);
        assertEquals(0, folder.getRoot().listFiles().length);
    }

    @Test
    public void rowsLostAtTheVeryEndAreNotAnnouncedAsSavedEither() {
        readAndWrite(0x0D, 61);
        String saved = "[" + onlyFile().getName() + "]";

        put(0x0D, 62);
        recorder.space = 0;
        recorder.stop();

        assertEquals(Arrays.asList("notification " + FAILED + " " + saved, "message " + FAILED + " " + saved),
                recorder.told);
    }

    @Test
    public void aRecordingThatWasAllWrittenIsStillAnnouncedAsSaved() {
        readAndWrite(0x0D, 61);
        String saved = "[" + onlyFile().getName() + "]";
        recorder.stop();

        int stopped = CsvLoggingService.STATUS_STOPPED;
        assertEquals(Arrays.asList("notification " + stopped + " " + saved, "message " + stopped + " " + saved),
                recorder.told);
    }

    /** The storage failed after a new recording had begun: that one goes on. */
    @Test
    public void theLateErrorOfAnEarlierRecordingDoesNotEndTheNextOne() {
        CsvLoggingService.CsvWriterThread earlier = recorder.writer;
        recorder.stop();
        recorder.start();
        put(0x0D, 61);
        recorder.space = 0;
        earlier.writeOut(recorder.segmentWithARow());
        recorder.space = Long.MAX_VALUE;
        recorder.pass(1_000);

        assertTrue(CsvLoggingState.isRecording());
    }

    @Test
    public void aFileThatWentAwayWithTheStorageIsNotOfferedToShare() {
        readAndWrite(0x0D, 61);
        File there = onlyFile();
        File gone = new File(folder.getRoot(), "gone.csv");
        assertEquals(Collections.singletonList(there), CsvLoggingService.shareable(Arrays.asList(gone, there)));
        assertTrue(CsvLoggingService.shareable(Collections.singletonList(gone)).isEmpty());
        assertEquals("in the message of an open screen", Collections.singletonList(there.getPath()),
                CsvLoggingService.sharePaths(Arrays.asList(gone, there)));
        assertNull("in the notification",
                CsvLoggingService.shareWhatIsThere(FakePhone.PHONE, Collections.singletonList(gone)));
    }

    @Test
    public void theTextIsItsOwnAndDoesNotSaySaved() {
        assertEquals(R.string.csv_logging_storage_failed, CsvLoggingService.finishedText(FAILED));
        assertEquals(R.plurals.csv_logging_storage_failed_files, CsvLoggingService.finishedFilesText(FAILED));
        for (int status : new int[]{CsvLoggingService.STATUS_STOPPED, CsvLoggingService.STATUS_AUTO_PAUSED}) {
            assertNotEquals(CsvLoggingService.finishedText(FAILED), CsvLoggingService.finishedText(status));
            assertNotEquals(CsvLoggingService.finishedFilesText(FAILED), CsvLoggingService.finishedFilesText(status));
        }
    }

    private void readAndWrite(int pid, double value) {
        put(pid, value);
        recorder.pass(10_000);
    }

    private void put(int pid, double value) {
        store.put(DecodedValue.replayed(0x01, pid, "value", "PID " + pid, "", 0, value, null, 0x7E8));
    }

    private File onlyFile() {
        File[] files = folder.getRoot().listFiles();
        assertEquals(1, files.length);
        return files[0];
    }
}
