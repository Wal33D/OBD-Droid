package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

import java.util.Arrays;
import java.util.Collections;

/**
 * A recording that pauses by itself leaves a notification also when it saved nothing (obd-gxot), and
 * the notification of an ended recording does not say that one is active (obd-pdd3).
 */
public class CsvRecordingEndNoticeTest {

    private static final int STOPPED = CsvLoggingService.STATUS_STOPPED;
    private static final int PAUSED = CsvLoggingService.STATUS_AUTO_PAUSED;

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
    public void aPauseWithNothingSavedLeavesOneNotification() {
        recorder.pass(59_999);
        assertTrue(recorder.told.isEmpty());

        recorder.pass(1);

        assertFalse(CsvLoggingState.isRecording());
        assertEquals(Arrays.asList("notification " + PAUSED + " []", "message " + PAUSED + " []"), recorder.told);

        recorder.stop();
        recorder.pass(60_000);
        assertEquals("not told again", 2, recorder.told.size());
    }

    @Test
    public void theDriversOwnStopWithNothingSavedLeavesNone() {
        recorder.stop();
        assertEquals(Collections.singletonList("message " + STOPPED + " []"), recorder.told);
    }

    @Test
    public void aPauseWithAFileNamesItInOneNotification() {
        store.put(DecodedValue.replayed(0x01, 0x0D, "value", "Speed", "", 0, 61, null, 0x7E8));
        recorder.pass(10_000);
        recorder.pass(60_000);

        String saved = "[" + folder.getRoot().list()[0] + "]";
        assertEquals(Arrays.asList("notification " + PAUSED + " " + saved, "message " + PAUSED + " " + saved),
                recorder.told);
    }

    @Test
    public void withNothingSavedTheTextSaysWhyItEnded() {
        assertEquals(R.string.csv_logging_auto_pause_message, CsvLoggingService.finishedEmptyText(PAUSED));
        assertEquals(R.string.csv_logging_storage_failed_empty,
                CsvLoggingService.finishedEmptyText(CsvLoggingService.STATUS_STORAGE_FAILED));
    }

    @Test
    public void theTitleOfAnEndedRecordingIsNotThatOfARunningOne() {
        assertEquals(R.string.csv_logging_stopped, CsvLoggingService.finishedTitle());
    }
}
