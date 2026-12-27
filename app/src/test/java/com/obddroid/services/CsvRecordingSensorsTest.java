package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.content.Context;
import android.content.Intent;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

/**
 * A CSV recording goes on after Live Data closes, and so do GPS and the motion sensor if they are
 * on; they go off when it ends (obd-hojh).
 */
public class CsvRecordingSensorsTest {

    private static final FakePhone PHONE = FakePhone.PHONE;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final GpsTelemetryManager gps = GpsTelemetryManager.get(PHONE);
    private final SensorTelemetryManager motion = SensorTelemetryManager.get(PHONE);
    private final Recorder recorder = new Recorder();

    @After
    public void switchOff() {
        gps.stop();
        motion.stop();
        gps.release(recorder);
        motion.release(recorder);
        CsvLoggingState.setRecording(false);
        CsvLoggingState.resetCounters();
    }

    @Test
    public void theSensorsStayOnFromTheScreensEndToTheRecordings() {
        Object screen = new Object();
        gps.start(screen);
        motion.start(screen);
        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_START), 0, 1);

        gps.release(screen);
        motion.release(screen);
        assertEquals(1, PHONE.location.listeners.size());
        assertEquals(1, PHONE.sensors.listeners.size());

        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_STOP), 0, 2);
        assertEquals(0, PHONE.location.listeners.size());
        assertEquals(0, PHONE.sensors.listeners.size());
    }

    /** Else the polling ends with the screen, and the recording 60 seconds later (obd-85fd). */
    @Test
    public void aRecordingNeedsTheLiveDataPollingUntilItEnds() {
        LiveDataUsers users = LinkService.get().liveDataUsers();
        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_START), 0, 1);
        assertTrue(users.contains(LiveDataUsers.User.RECORDING));

        recorder.onStartCommand(new Command(CsvLoggingService.ACTION_STOP), 0, 2);
        assertFalse(users.contains(LiveDataUsers.User.RECORDING));
    }

    /** The service on the test's phone, without its notification. */
    private final class Recorder extends CsvLoggingService {

        Recorder() {
            onCreate();
        }

        @Override
        public Context getApplicationContext() {
            return PHONE;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return folder.getRoot();
        }

        @Override
        Notification createActiveNotification() {
            return null;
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
