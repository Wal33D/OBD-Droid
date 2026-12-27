package com.obddroid.ui.activities;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.FakeLink;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.telemetry.FakePhone;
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
    private LiveDataPage page;

    @Before
    public void open() {
        link = FakeLink.install(FakePhone.PHONE);
        page = new LiveDataPage();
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
        LiveDataPage oldPage = page;
        page = new LiveDataPage();
        page.onResume();
        oldPage.onDestroy();
        assertTrue(link.polling);

        page.onDestroy();
        assertFalse(link.polling);
    }
}
