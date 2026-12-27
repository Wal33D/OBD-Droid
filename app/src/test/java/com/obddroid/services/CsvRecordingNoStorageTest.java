package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.services.CsvLoggingService.CsvLoggingController;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * With no storage the driver gets a message and no recording. Android 8+ ends the app when a
 * service started for the foreground stops without having been there (obd-mjdd).
 */
public class CsvRecordingNoStorageTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final List<String> events = new ArrayList<>();
    /** Null while the phone has no storage. */
    private File storage;

    @After
    public void stop() {
        RecordingSwitch.forgetStart();
        CsvLoggingState.setRecording(false);
        CsvLoggingState.resetCounters();
    }

    @Test
    public void withoutStorageTheServiceIsNotStartedAndTheDriverIsTold() {
        CsvLoggingController.toggleLogging(new Screen());
        assertEquals(Collections.singletonList("broadcast"), events);
        assertFalse(LinkService.get().liveDataUsers().isNeeded());
    }

    @Test
    public void withStorageTheServiceIsStarted() {
        storage = folder.getRoot();
        CsvLoggingController.toggleLogging(new Screen());
        assertEquals(Collections.singletonList("start service"), events);
    }

    @Test
    public void storageThatWentAwayEndsTheServiceOnlyAfterItWasInTheForeground() {
        new Recorder().onStartCommand(new StartCommand(), 0, 1);
        assertEquals(Arrays.asList("enter foreground", "leave foreground",
                "status " + CsvLoggingService.STATUS_ERROR, "end service"), events);
        assertFalse(CsvLoggingState.isRecording());
        assertFalse(LinkService.get().liveDataUsers().isNeeded());
    }

    @Test
    public void aRecordingEntersTheForegroundOnceAndStaysThere() {
        storage = folder.getRoot();
        Recorder recorder = new Recorder();
        recorder.onStartCommand(new StartCommand(), 0, 1);
        assertEquals(Arrays.asList("enter foreground",
                "status " + CsvLoggingService.STATUS_STARTED), events);
        recorder.onDestroy();
    }

    /** An open screen with the calls to Android written down. */
    private final class Screen extends Activity {

        private final SharedPreferences preferences = new MemoryPreferences();

        @Override
        public File getExternalFilesDir(String type) {
            return storage;
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            return preferences;
        }

        @Override
        public String getPackageName() {
            return "com.obddroid";
        }

        @Override
        public ComponentName startService(Intent intent) {
            events.add("start service");
            return null;
        }

        @Override
        public ComponentName startForegroundService(Intent intent) {
            events.add("start service");
            return null;
        }

        @Override
        public void sendBroadcast(Intent intent) {
            events.add("broadcast");
        }
    }

    /** The service with the calls to Android written down. */
    private final class Recorder extends CsvLoggingService {

        Recorder() {
            // Both managers keep the first phone they get
            GpsTelemetryManager.get(FakePhone.PHONE);
            SensorTelemetryManager.get(FakePhone.PHONE);
            onCreate();
        }

        @Override
        public Context getApplicationContext() {
            return FakePhone.PHONE;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return storage;
        }

        @Override
        void enterForeground() {
            events.add("enter foreground");
        }

        @Override
        void leaveForeground() {
            events.add("leave foreground");
        }

        @Override
        void endService() {
            events.add("end service");
        }

        @Override
        void sendStatusBroadcast(int status) {
            events.add("status " + status);
        }
    }

    private static final class StartCommand extends Intent {
        @Override
        public String getAction() {
            return CsvLoggingService.ACTION_START;
        }
    }
}
