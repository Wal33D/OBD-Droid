package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;

import com.obddroid.connection.FakeLink;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingController;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.FakePhone;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

/**
 * Android gives the service its command some time after the tap on Start. The live data polling goes
 * on until then, also when the screen that started it closes at once (obd-oiw2).
 */
public class CsvRecordingStartGapTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final LiveDataUsers users = LinkService.get().liveDataUsers();
    private final Screen screen = new Screen();
    private FakeLink link;
    private TestRecorder recorder;
    /** Null while the phone has no storage. */
    private File storage;
    private RuntimeException refusal;

    @Before
    public void openLiveData() {
        LinkService.get().values().clear(ValueStore.ANY);
        storage = folder.getRoot();
        link = FakeLink.install(FakePhone.PHONE);
        recorder = new TestRecorder(folder.getRoot()) {
            @Override
            public File getExternalFilesDir(String type) {
                return storage;
            }
        };
        users.begin(screen);
        link.startLiveData();
    }

    @After
    public void tearDown() {
        recorder.close();
        RecordingSwitch.forgetStart();
        users.end(screen);
        link.remove();
    }

    @Test
    public void startAndThenBackAtOnceKeepsThePollingUntilTheRecordingEnds() {
        CsvLoggingController.startLogging(screen);
        users.end(screen);
        assertTrue("until the service has its command", link.polling);

        recorder.start();
        assertTrue(CsvLoggingState.isRecording());
        assertTrue(link.polling);

        recorder.stop();
        assertFalse("stops with the recording", link.polling);
        assertFalse(users.isNeeded());
    }

    @Test
    public void aStartThatAndroidRefusesLeavesNobodyHoldingThePolling() {
        refusal = new IllegalStateException("not allowed now");
        assertEquals(refusal, assertThrows(IllegalStateException.class,
                () -> CsvLoggingController.startLogging(screen)));

        assertTrue("the screen is still open", link.polling);
        users.end(screen);
        assertFalse(link.polling);
        assertFalse(users.isNeeded());
    }

    @Test
    public void aStartThatTheServiceRefusesLeavesNobodyHoldingThePolling() {
        CsvLoggingController.startLogging(screen);
        users.end(screen);
        storage = null; // it went away before the service got its command

        recorder.start();

        assertFalse(CsvLoggingState.isRecording());
        assertFalse(link.polling);
        assertFalse(users.isNeeded());
    }

    @Test
    public void aSecondTapBeforeTheServiceRunsHoldsNothingAfterTheEnd() {
        CsvLoggingController.startLogging(screen);
        CsvLoggingController.startLogging(screen);
        users.end(screen);
        recorder.start();
        recorder.start();
        assertTrue(link.polling);

        recorder.stop();
        assertFalse(users.isNeeded());
        assertFalse(link.polling);
    }

    /** Live Data, whose start of the service Android can refuse. */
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
            if (refusal != null) {
                throw refusal;
            }
            return null;
        }

        @Override
        public ComponentName startForegroundService(Intent intent) {
            return startService(intent);
        }
    }
}
