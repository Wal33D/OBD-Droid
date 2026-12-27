package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The update of the app ends a recording. The version before it remembered the files in the
 * settings; the driver is still told once (obd-yh39).
 */
public class CutOffBeforeUpdateTest {

    private static final File FIRST = new File("/logs/obddroid_2026-12-27T031200.csv");
    private static final File SECOND = new File("/logs/obddroid_2026-12-27T031500.csv");

    @Rule
    public final TemporaryFolder noBackup = new TemporaryFolder();

    private final List<List<File>> notices = new ArrayList<>();
    private final OldPhone phone = new OldPhone();

    @Test
    public void aRecordingCutOffByTheUpdateIsToldOnceOverSeveralStarts() {
        phone.settings.with(CutOffRecording.OLD_KEY_FILES, FIRST.getPath() + "\n" + SECOND.getPath());

        for (int start = 0; start < 3; start++) {
            CutOffRecording process = newProcess();
            process.tellOnce(phone); // the first screen
            process.tellOnce(phone); // the next one
        }

        assertEquals(Collections.singletonList(Arrays.asList(FIRST, SECOND)), notices);
        assertEquals("deleted, for which a full storage has room too", 1, phone.deletions);
        assertEquals("and not written again", 0, phone.settings.writes);
    }

    @Test
    public void withoutARecordingOfTheOlderVersionNothingIsToldOrDeleted() {
        newProcess().tellOnce(phone);
        assertTrue(notices.isEmpty());
        assertEquals(0, phone.deletions);
    }

    /** What the app itself uses keeps its mark where no backup takes it from. */
    @Test
    public void theMarkOfThisVersionIsInTheFolderWithoutBackup() {
        CutOffRecording process = newProcess();
        process.begin(this);
        process.saved(this, Collections.singletonList(FIRST));

        assertEquals(1, noBackup.getRoot().list().length);
        assertFalse(phone.settings.contains(CutOffRecording.OLD_KEY_FILES));

        process.ended(this);
        assertEquals(0, noBackup.getRoot().list().length);
    }

    private CutOffRecording newProcess() {
        CutOffRecording process = CutOffRecording.of(phone);
        process.notice = (context, files) -> notices.add(files);
        return process;
    }

    /** A phone with the settings that the older version left. */
    private final class OldPhone extends ContextWrapper {
        private MemoryPreferences settings = new MemoryPreferences();
        private int deletions;

        OldPhone() {
            super(null);
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public File getNoBackupFilesDir() {
            return noBackup.getRoot();
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            assertEquals("csv_recording", name);
            return settings;
        }

        @Override
        public boolean deleteSharedPreferences(String name) {
            assertEquals("csv_recording", name);
            settings = new MemoryPreferences();
            deletions++;
            return true;
        }
    }
}
