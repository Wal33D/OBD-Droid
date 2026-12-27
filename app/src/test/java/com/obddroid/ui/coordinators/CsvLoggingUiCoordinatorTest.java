package com.obddroid.ui.coordinators;

import static org.junit.Assert.assertEquals;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;

import com.obddroid.R;
import com.obddroid.services.CsvLoggingService;
import com.obddroid.services.RecordingStatus;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** What an open screen says when a recording starts and ends, and when it offers Share (obd-vubc). */
public class CsvLoggingUiCoordinatorTest {

    private final List<String> said = new ArrayList<>();
    private BroadcastReceiver receiver;

    @Before
    public void openScreen() {
        Activity screen = new Activity() {
            @Override
            public Intent registerReceiver(BroadcastReceiver added, IntentFilter filter, String permission,
                                           Handler scheduler) {
                receiver = added;
                return null;
            }
        };
        new CsvLoggingUiCoordinator(screen,
                (enabled, message) -> said.add((enabled ? "on " : "off ") + message),
                () -> { },
                (message, type, duration, action, listener) ->
                        said.add(type + (listener != null ? " with Share " + duration : ""))).onResume();
    }

    @Test
    public void theStartIsSaid() {
        receive(CsvLoggingService.STATUS_STARTED);
        assertEquals(Collections.singletonList("on " + R.string.csv_logging_started), said);
    }

    @Test
    public void aStoppedRecordingCanBeShared() {
        receive(CsvLoggingService.STATUS_STOPPED, "/logs/a.csv", "/logs/b.csv");
        assertEquals(Arrays.asList("off " + R.string.csv_logging_stopped, "SUCCESS with Share ACTION"), said);
    }

    @Test
    public void aRecordingThatEndedByItselfCanBeSharedAndIsSaidOnce() {
        receive(CsvLoggingService.STATUS_AUTO_PAUSED, "/logs/a.csv");
        receive(CsvLoggingService.STATUS_STORAGE_FAILED, "/logs/a.csv");
        assertEquals(Arrays.asList("WARNING with Share ACTION", "ERROR with Share ACTION"), said);
    }

    @Test
    public void withoutAFileThereIsNothingToShare() {
        receive(CsvLoggingService.STATUS_AUTO_PAUSED);
        receive(CsvLoggingService.STATUS_STORAGE_FAILED);
        receive(CsvLoggingService.STATUS_ERROR);
        assertEquals(Arrays.asList("WARNING", "ERROR", "ERROR"), said);
    }

    private void receive(int status, String... paths) {
        receiver.onReceive(null, new RecordingStatus(status, paths));
    }
}
