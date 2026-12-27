package com.obddroid.services;

import static org.junit.Assert.assertEquals;

import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.services.CsvLoggingService.CsvLoggingController;

import org.junit.Test;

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

    private final SharedPreferences preferences = new MemoryPreferences();
    private final List<String> events = new ArrayList<>();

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
}
