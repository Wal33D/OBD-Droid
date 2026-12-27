package com.obddroid.services;

import static org.junit.Assert.assertEquals;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import androidx.core.app.ActivityCompat;

import com.obddroid.AndroidVersion;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.services.CsvLoggingService.CsvLoggingController;
import com.obddroid.utils.PermissionManager;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The first recording on Android 13+ asks for the notification permission, once, and every
 * recording starts whatever the answer (obd-az8f).
 */
public class CsvLoggingNotificationQuestionTest {

    private static final int ANDROID_12L = 32;
    private static final int ANDROID_13 = 33;

    @Rule
    public final AndroidVersion android = new AndroidVersion();

    private final SharedPreferences preferences = new MemoryPreferences();
    private final List<String> events = new ArrayList<>();

    @After
    public void forgetStart() {
        RecordingSwitch.forgetStart();
    }

    private void start(int sdk, boolean granted) {
        CsvLoggingController.startAndAskOnce(() -> events.add("start"), sdk, granted, preferences,
            () -> events.add("ask"));
    }

    @Test
    public void theFirstRecordingStartsAndThenAsks() {
        start(ANDROID_13, false);
        assertEquals(Arrays.asList("start", "ask"), events);
    }

    @Test
    public void afterARefusalRecordingsStartWithoutAskingAgain() {
        start(ANDROID_13, false);
        events.clear();
        start(ANDROID_13, false);
        start(ANDROID_13, false);
        assertEquals(Arrays.asList("start", "start"), events);
    }

    @Test
    public void nothingIsAskedBeforeAndroid13() {
        start(ANDROID_12L, false);
        assertEquals(Collections.singletonList("start"), events);
    }

    @Test
    public void nothingIsAskedWhenThePermissionIsThere() {
        start(ANDROID_13, true);
        assertEquals(Collections.singletonList("start"), events);
    }

    /** What the menu entry calls really asks. */
    @Test
    public void startingARecordingFromAScreenAsksAndroid() {
        android.set(ANDROID_13);
        Screen screen = new Screen();
        CsvLoggingController.startLogging(screen);
        assertEquals(Arrays.asList("start", "ask " + PermissionManager.PERMISSION_REQUEST_NOTIFICATION), events);

        events.clear();
        CsvLoggingController.startLogging(screen);
        assertEquals("only the first one", Collections.singletonList("start"), events);
    }

    /** An open screen of an app without the permission, with the calls to Android written down. */
    private final class Screen extends Activity implements ActivityCompat.RequestPermissionsRequestCodeValidator {

        @Override
        public void validateRequestPermissionsRequestCode(int requestCode) {
            events.add("ask " + requestCode);
        }

        @Override
        public int checkPermission(String permission, int pid, int uid) {
            return PackageManager.PERMISSION_DENIED;
        }

        @Override
        public ComponentName startForegroundService(Intent intent) {
            events.add("start");
            return null;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return new File(".");
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            return preferences;
        }

        @Override
        public String getPackageName() {
            return "com.obddroid";
        }
    }
}
