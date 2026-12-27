package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.pm.PackageManager;
import android.view.Menu;
import android.view.MenuItem;

import com.obddroid.R;
import com.obddroid.services.RecordingSwitch;
import com.obddroid.utils.PermissionManager;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** The Live Data menu starts and stops a CSV recording (obd-85fd). */
public class LiveDataRecordingEntryTest {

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

    @After
    public void stop() {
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
}
