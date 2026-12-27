package com.obddroid.services;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Remembers on disk which files the running CSV recording has saved rows in. A normal end forgets
 * them. Files of a recording that this process did not begin are thus those of one that was cut off
 * when the app was ended, and the driver is told so, once (obd-a1rm).
 */
public final class CutOffRecording {

    /** Not in a backup: the files stay on this phone. */
    public static final String PREFS_NAME = "csv_recording";
    private static final String KEY_FILES = "files";
    private static final String TAG = "CutOffRecording";

    private static CutOffRecording instance;

    private final SharedPreferences preferences;
    /** Tells the driver. Package-private for tests. */
    BiConsumer<Context, List<File>> notice = CsvLoggingService::showCutOffNotification;
    /** The recording of this process, until its end was announced. */
    private Object running;

    /** Package-private for tests. */
    CutOffRecording(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    public static synchronized CutOffRecording get(Context context) {
        if (instance == null) {
            instance = new CutOffRecording(context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE));
        }
        return instance;
    }

    synchronized void begin(Object recording) {
        running = recording;
    }

    /** These files, oldest first, have rows now. On disk when this returns, so not for the main thread. */
    synchronized void saved(Object recording, List<File> files) {
        if (running != recording) {
            return; // The last rows of a recording after which another one has begun
        }
        List<String> paths = new ArrayList<>();
        for (File file : files) {
            paths.add(file.getPath());
        }
        if (!preferences.edit().putString(KEY_FILES, String.join("\n", paths)).commit()) {
            Log.w(TAG, "The files of the recording could not be remembered");
        }
    }

    /** The recording came to a normal end, of which the driver is told anyway. */
    synchronized void ended(Object recording) {
        if (running == recording) {
            running = null;
            preferences.edit().remove(KEY_FILES).apply();
        }
    }

    /**
     * Tells the driver of a recording that was cut off and saved something. It is forgotten first:
     * every start of the app comes through here, so an error in telling must not come back each time.
     */
    public synchronized void tellOnce(Context context) {
        String paths = running != null ? null : preferences.getString(KEY_FILES, null);
        if (paths == null) {
            return;
        }
        List<File> files = new ArrayList<>();
        for (String path : paths.split("\n")) {
            files.add(new File(path));
        }
        if (!preferences.edit().remove(KEY_FILES).commit()) {
            Log.w(TAG, "The recording that was cut off could not be forgotten");
        }
        notice.accept(context, files);
    }
}
