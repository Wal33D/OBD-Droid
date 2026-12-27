package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import com.obddroid.AndroidVersion;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingController;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Stop ends the recording and the service, also when the recording ended by itself just before
 * (obd-mkuc).
 */
public class CsvRecordingStopTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Rule
    public final AndroidVersion android = new AndroidVersion();

    private final List<String> events = new ArrayList<>();
    private final VirtualClock clock = new VirtualClock(5_000);
    private final Recorder recorder = new Recorder();

    @Before
    public void setUp() {
        LinkService.get().values().clear(ValueStore.ANY);
    }

    @After
    public void tearDown() {
        recorder.onDestroy();
        RecordingSwitch.forgetStart();
        CsvLoggingState.setRecording(false);
        CsvLoggingState.resetCounters();
        LinkService.get().values().clear(ValueStore.ANY);
    }

    /** Android 8+ ends the app when a service started for the foreground does not go there. */
    @Test
    public void stopDoesNotPromiseAndroidAForegroundService() {
        android.set(Build.VERSION_CODES.O);
        CsvLoggingState.setRecording(true);
        CsvLoggingController.toggleLogging(new Screen());
        assertEquals(Collections.singletonList("plain start"), events);
    }

    @Test
    public void aRecordingIsStillStartedForTheForeground() {
        android.set(Build.VERSION_CODES.O);
        CsvLoggingController.toggleLogging(new Screen());
        assertEquals(Collections.singletonList("foreground start"), events);
    }

    @Test
    public void aStopAfterTheAutomaticPauseEndsTheServiceItStarted() {
        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_START), 0, 1);
        pause();
        events.clear();

        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_STOP), 0, 2);

        assertEquals(Collections.singletonList("end command 2"), events);
    }

    @Test
    public void aStopDuringARecordingSavesTheLastReading() throws IOException {
        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_START), 0, 1);
        LinkService.get().values().put(
                DecodedValue.replayed(0x01, 0x0D, "value", "Speed", "", 0, 61, null, 0x7E8));
        CsvLoggingService.CsvWriterThread writer = recorder.writer;
        events.clear();

        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_STOP), 0, 2);

        assertEquals(Collections.singletonList("leave foreground"), events);
        assertFalse(CsvLoggingState.isRecording());
        writer.writeQueued(); // the writer's thread does not run here
        writer.closeNow();
        assertEquals(1, writer.files().size());
        List<String> lines = Files.readAllLines(writer.files().get(0).toPath(), StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(1), lines.get(1).endsWith(",61"));
    }

    @Test
    public void aRecordingPausesAfterAMinuteWithoutDataAndCanBeStartedAgain() {
        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_START), 0, 1);
        clock.advance(59_999);
        recorder.automaticTimer.run();
        assertTrue(CsvLoggingState.isRecording());

        clock.advance(1);
        recorder.automaticTimer.run();
        assertFalse(CsvLoggingState.isRecording());

        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_START), 0, 2);
        assertTrue(CsvLoggingState.isRecording());
        assertEquals(Arrays.asList("enter foreground", "leave foreground", "enter foreground"), events);
    }

    private void pause() {
        clock.advance(60_000);
        recorder.automaticTimer.run();
        assertFalse(CsvLoggingState.isRecording());
    }

    /** An open screen with the calls to Android written down. */
    private final class Screen extends Activity {

        private final SharedPreferences preferences = new MemoryPreferences();

        @Override
        public File getExternalFilesDir(String type) {
            return folder.getRoot();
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
            events.add("plain start");
            return null;
        }

        @Override
        public ComponentName startForegroundService(Intent intent) {
            events.add("foreground start");
            return null;
        }
    }

    /** The service with the calls to Android written down. */
    private final class Recorder extends CsvLoggingService {

        Recorder() {
            // Both managers keep the first phone they get
            GpsTelemetryManager.get(FakePhone.PHONE);
            SensorTelemetryManager.get(FakePhone.PHONE);
            clock = CsvRecordingStopTest.this.clock;
            onCreate();
        }

        @Override
        public Context getApplicationContext() {
            return FakePhone.PHONE;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return folder.getRoot();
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
        void endUnlessStartedAgain(int startId) {
            events.add("end command " + startId);
        }

        @Override
        Notification createActiveNotification() {
            return null;
        }

        @Override
        void showNotification(Notification notification) {
        }
    }

    private static final class Command extends Intent {
        private final String action;

        Command(String action) {
            this.action = action;
        }

        @Override
        public String getAction() {
            return action;
        }
    }
}
