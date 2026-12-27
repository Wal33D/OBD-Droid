package com.obddroid.features.trackmode;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.lifecycle.ViewModelStore;

import com.obddroid.connection.FakeLink;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.features.trackmode.detection.LapTimingManager;
import com.obddroid.features.trackmode.recording.ScreenRecording;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.ui.MainThread;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

/**
 * Track Mode starts the polling when it opens and gives it up when it closes, but not a recording's
 * (obd-85fd, obd-zfce).
 */
public class TrackModePollingTest {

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
        assertTrue("asked for by the screen", link.polling);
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
    public void aScreenDestroyedInTheBackgroundEndsThePolling() {
        page.onPause();
        assertTrue(link.polling);

        page.onDestroy();
        assertFalse(link.polling);
    }

    /** The screen without its window. */
    private static final class Page extends TrackModeActivity {

        private final ViewModelStore viewModels = new ViewModelStore();
        boolean finishing;

        Page() {
            MainThread.attach(this);
            lapTimingManager = new LapTimingManager();
            screenRecording = new ScreenRecording(null) {
                @Override
                public void onShown() {
                }

                @Override
                public void onHidden() {
                }

                @Override
                public void onClosed() {
                }
            };
        }

        @Override
        public ViewModelStore getViewModelStore() {
            return viewModels;
        }

        @Override
        void applyUnits() {
        }

        @Override
        public boolean isFinishing() {
            return finishing;
        }
    }
}
