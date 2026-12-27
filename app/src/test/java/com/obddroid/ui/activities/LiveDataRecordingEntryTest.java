package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.pm.PackageManager;
import android.view.Menu;
import android.view.MenuItem;

import com.obddroid.R;
import com.obddroid.connection.FakeLink;
import com.obddroid.connection.LinkService;
import com.obddroid.services.CsvLoggingService;
import com.obddroid.services.RecordingStatus;
import com.obddroid.services.RecordingSwitch;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.ui.MainThread;
import com.obddroid.utils.PermissionManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

/** The Live Data menu starts and stops a CSV recording (obd-85fd). */
public class LiveDataRecordingEntryTest {

    @Rule
    public final MainThread mainThread = new MainThread();

    private FakeLink link;
    private LiveDataPage page;
    private int title;

    private final MenuItem item = (MenuItem) Proxy.newProxyInstance(MenuItem.class.getClassLoader(),
            new Class<?>[]{MenuItem.class}, (proxy, method, args) -> {
                if (!method.getName().equals("setTitle")) {
                    throw new UnsupportedOperationException(method.getName());
                }
                title = (Integer) args[0];
                return proxy;
            });
    private final Menu menu = (Menu) Proxy.newProxyInstance(Menu.class.getClassLoader(),
            new Class<?>[]{Menu.class}, (proxy, method, args) -> {
                if (!method.getName().equals("findItem")) {
                    throw new UnsupportedOperationException(method.getName());
                }
                return (Integer) args[0] == R.id.action_toggle_recording ? item : null;
            });

    @Before
    public void open() {
        link = FakeLink.install(FakePhone.PHONE);
        page = new LiveDataPage();
    }

    @After
    public void stop() {
        LinkService.get().liveDataUsers().end(page);
        RecordingSwitch.forgetStart();
        link.remove();
        RecordingSwitch.set(false);
    }

    @Test
    public void theEntrySaysStartWhileNothingIsRecorded() {
        RecordingSwitch.set(false);
        LiveDataActivity.updateRecordingItem(menu);
        assertEquals(R.string.live_data_start_recording, title);
    }

    @Test
    public void theEntrySaysStopWhileARecordingRunsAndStartAgainAfterIt() {
        RecordingSwitch.set(true);
        LiveDataActivity.updateRecordingItem(menu);
        assertEquals(R.string.live_data_stop_recording, title);

        RecordingSwitch.set(false);
        LiveDataActivity.updateRecordingItem(menu);
        assertEquals(R.string.live_data_start_recording, title);
    }

    @Test
    public void theMenuNamesTheEntryWheneverItIsDrawn() {
        RecordingSwitch.set(true);
        page.onPrepareOptionsMenu(menu);
        assertEquals(R.string.live_data_stop_recording, title);
    }

    @Test
    public void theMenuIsDrawnAgainWhenTheScreenIsBackAndWhenARecordingStartsOrEnds() {
        page.onResume();
        assertEquals("one may have started or ended meanwhile", 1, page.menuRedraws);

        page.receiver.onReceive(null, new RecordingStatus(CsvLoggingService.STATUS_STARTED));
        assertEquals(2, page.menuRedraws);
        page.receiver.onReceive(null, new RecordingStatus(CsvLoggingService.STATUS_STOPPED));
        assertEquals(3, page.menuRedraws);
    }

    @Test
    public void theEntryIsInTheLiveDataMenu() throws Exception {
        File file = new File("src/main/res/menu/menu_live_data.xml");
        if (!file.exists()) {
            file = new File("app/src/main/res/menu/menu_live_data.xml");
        }
        String xml = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(xml.contains("@+id/action_toggle_recording"));
    }

    @Test
    public void onlyARefusedNotificationPermissionGetsTheLine() {
        int notification = PermissionManager.PERMISSION_REQUEST_NOTIFICATION;
        int[] refused = {PackageManager.PERMISSION_DENIED};
        assertTrue(LiveDataActivity.isNotificationRefusal(notification, refused));
        assertFalse(LiveDataActivity.isNotificationRefusal(notification,
                new int[]{PackageManager.PERMISSION_GRANTED}));
        assertFalse("interrupted", LiveDataActivity.isNotificationRefusal(notification, new int[0]));
        assertFalse(LiveDataActivity.isNotificationRefusal(PermissionManager.PERMISSION_REQUEST_LOCATION, refused));
    }

    @Test
    public void aTapOnTheEntryStartsTheRecordingService() {
        assertTrue(page.onOptionsItemSelected(entry(R.id.action_toggle_recording)));
        assertEquals(1, page.serviceStarts);
    }

    @Test
    public void theOpenScreenSaysThatARecordingStarted() {
        page.onResume();
        page.receiver.onReceive(null, new RecordingStatus(CsvLoggingService.STATUS_STARTED));
        assertEquals(Collections.singletonList(R.string.csv_logging_started), page.told);

        page.onPause();
        assertNull("not from the background", page.receiver);
    }

    @Test
    public void aRefusalIsSaidOnceWhenTheScreenIsBack() {
        int notification = PermissionManager.PERMISSION_REQUEST_NOTIFICATION;
        page.onPermissionAnswer(notification, new int[]{PackageManager.PERMISSION_DENIED});
        assertEquals("its own message would replace it", Collections.emptyList(), page.told);

        page.onResume();
        assertEquals(Collections.singletonList(R.string.live_data_recording_without_notification), page.told);

        page.onPause();
        page.onResume();
        assertEquals(1, page.told.size());
    }

    private static MenuItem entry(int id) {
        return (MenuItem) Proxy.newProxyInstance(MenuItem.class.getClassLoader(),
                new Class<?>[]{MenuItem.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("getItemId")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    return id;
                });
    }
}
