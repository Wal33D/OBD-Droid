package com.obddroid;

import static org.junit.Assert.assertEquals;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.services.CutOffMark;
import com.obddroid.telemetry.FakePhone;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The first screen of the app says that a recording was cut off, the next ones do not (obd-a1rm). */
public class CutOffRecordingAtStartTest {

    @Test
    public void theFirstScreenThatOpensSaysThatARecordingWasCutOff() {
        List<File> told = new ArrayList<>();
        File saved = new File("obddroid_2026-12-27T031200.csv");
        CutOffMark.leave(FakePhone.PHONE, saved, told);
        ObdDroidApplication.ScreenCallbacks callbacks = new ObdDroidApplication.ScreenCallbacks();

        callbacks.onActivityCreated(new Screen(), null);
        assertEquals(Collections.singletonList(saved), told);

        callbacks.onActivityCreated(new Screen(), null);
        assertEquals("told once", 1, told.size());
    }

    private static final class Screen extends Activity {
        private final SharedPreferences preferences = new MemoryPreferences();

        @Override
        public Context getApplicationContext() {
            return FakePhone.PHONE;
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
