package com.obddroid.ui.activities;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;

import androidx.lifecycle.ViewModelStore;

import com.obddroid.connection.FakeLink;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;
import com.obddroid.ui.MainThread;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

/** Live Data keeps the polling on for as long as it is there, and no longer (obd-85fd, obd-zfce). */
public class LiveDataPollingTest {

    @Rule
    public final MainThread mainThread = new MainThread();

    private final LiveDataUsers users = LinkService.get().liveDataUsers();
    private final Object recording = new Object();
    private FakeLink link;
    private Page page;

    @Before
    public void open() {
        link = FakeLink.install(FakePhone.PHONE);
        page = new Page();
        page.onResume();
        assertTrue(link.polling);
    }

    @After
    public void close() {
        users.end(page);
        users.end(recording);
        link.remove();
    }

    @Test
    public void aFinishedScreenEndsThePolling() {
        page.finishing = true;
        page.onPause();
        assertFalse(link.polling);
        page.onDestroy();
        assertFalse(link.polling);
    }

    @Test
    public void aFinishedScreenLeavesThePollingToARecording() {
        users.begin(recording);
        page.finishing = true;
        page.onPause();
        page.onDestroy();
        assertTrue(link.polling);

        users.end(recording);
        assertFalse(link.polling);
    }

    @Test
    public void aScreenInTheBackgroundKeepsThePollingAfterARecordingToo() {
        page.onPause();
        assertTrue(link.polling);

        users.begin(recording);
        users.end(recording);
        assertTrue(link.polling);
    }

    /** The recording's notification closes Live Data like this, when it is in the background. */
    @Test
    public void aScreenDestroyedInTheBackgroundEndsThePollingWithTheRecording() {
        users.begin(recording);
        page.onPause();
        page.onDestroy();
        assertTrue(link.polling);

        users.end(recording);
        assertFalse(link.polling);
    }

    @Test
    public void theOldScreensLateEndLeavesThePollingToTheNewOne() {
        page.onPause();
        Page oldPage = page;
        page = new Page();
        page.onResume();
        oldPage.onDestroy();
        assertTrue(link.polling);

        page.onDestroy();
        assertFalse(link.polling);
    }

    /** The screen without its window. */
    private static final class Page extends LiveDataActivity {

        private final SharedPreferences preferences = new MemoryPreferences();
        private final ViewModelStore viewModels = new ViewModelStore();
        boolean finishing;

        Page() {
            MainThread.attach(this);
            // Both managers keep the first phone they get
            GpsTelemetryManager.get(FakePhone.PHONE);
            SensorTelemetryManager.get(FakePhone.PHONE);
            initializeTelemetryManagers();
        }

        @Override
        public ViewModelStore getViewModelStore() {
            return viewModels;
        }

        @Override
        public boolean isFinishing() {
            return finishing;
        }

        @Override
        public Context getApplicationContext() {
            return FakePhone.PHONE;
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            return preferences;
        }

        @Override
        public <T extends View> T findViewById(int id) {
            return null; // so no message is drawn
        }

        @Override
        public void invalidateOptionsMenu() {
        }
    }
}
