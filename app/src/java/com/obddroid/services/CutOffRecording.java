package com.obddroid.services;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Remembers on disk which files the running CSV recording has saved rows in. A normal end forgets
 * them. Files of a recording that this process did not begin are thus those of one that was cut off
 * when the app was ended, and the driver is told so, once (obd-a1rm).
 *
 * <p>They are in a file of their own, which is forgotten by deleting it: that needs no room, so it
 * also works for a recording that ended because the storage was full (obd-yh39).
 */
public class CutOffRecording {

    /** In the folder that no backup has: the recording's files stay on this phone. */
    static final String FILE_NAME = "csv_recording";
    /** Where versions before obd-yh39 kept the files. Not in a backup for as long as it is read here. */
    public static final String OLD_PREFS_NAME = "csv_recording";
    static final String OLD_KEY_FILES = "files";
    private static final String TAG = "CutOffRecording";

    private static CutOffRecording instance;

    /** The path of each file on a line of its own; not there while no recording has saved rows. */
    private final File mark;
    private final Supplier<List<File>> oldMark;
    /** Tells the driver. Package-private for tests. */
    BiConsumer<Context, List<File>> notice = CsvLoggingService::showCutOffNotification;
    /** The recording of this process, until its end was announced. */
    private Object running;

    /**
     * Package-private for tests.
     *
     * @param oldMark gives the files that an older version of the app remembered, and forgets them
     */
    CutOffRecording(File mark, Supplier<List<File>> oldMark) {
        this.mark = mark;
        this.oldMark = oldMark;
    }

    public static synchronized CutOffRecording get(Context context) {
        if (instance == null) {
            instance = of(context.getApplicationContext());
        }
        return instance;
    }

    /** Package-private for tests, in which one process stands for several. */
    static CutOffRecording of(Context app) {
        return new CutOffRecording(new File(app.getNoBackupFilesDir(), FILE_NAME), () -> takeOldMark(app));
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
        try {
            write(String.join("\n", paths));
        } catch (IOException e) {
            Log.w(TAG, "The files of the recording could not be remembered", e);
        }
    }

    /** Takes the place of the files remembered before only once it is all on the disk. */
    private void write(String paths) throws IOException {
        File next = new File(mark.getPath() + ".new");
        try {
            try (FileOutputStream out = open(next)) {
                out.write(paths.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!next.renameTo(mark)) {
                throw new IOException("Could not rename " + next);
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            next.delete(); // there only after an error
        }
    }

    /** Package-private for tests. */
    FileOutputStream open(File file) throws IOException {
        return new FileOutputStream(file);
    }

    /** The recording came to a normal end, of which the driver is told anyway. */
    synchronized void ended(Object recording) {
        if (running == recording) {
            running = null;
            forget();
        }
    }

    private void forget() {
        if (!mark.delete() && mark.exists()) {
            Log.w(TAG, "The files of the recording could not be forgotten");
        }
    }

    /**
     * Tells the driver of a recording that was cut off and saved something. It is forgotten first:
     * every start of the app comes through here, so an error in telling must not come back each time.
     */
    public synchronized void tellOnce(Context context) {
        if (running != null) {
            return;
        }
        List<File> files = new ArrayList<>(oldMark.get());
        if (mark.exists()) {
            files.addAll(remembered());
            forget();
        }
        if (!files.isEmpty()) {
            notice.accept(context, files);
        }
    }

    private List<File> remembered() {
        List<File> files = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(new FileInputStream(mark), StandardCharsets.UTF_8))) {
            for (String path = in.readLine(); path != null; path = in.readLine()) {
                files.add(new File(path));
            }
        } catch (IOException e) {
            Log.w(TAG, "The files of the recording could not be read", e);
        }
        return files;
    }

    /**
     * The files of a recording that was cut off when the app was updated from a version that
     * remembered them in the settings. Those are deleted, which needs no room either.
     */
    private static List<File> takeOldMark(Context app) {
        List<File> files = new ArrayList<>();
        SharedPreferences old = app.getSharedPreferences(OLD_PREFS_NAME, Context.MODE_PRIVATE);
        String paths = old.getString(OLD_KEY_FILES, null);
        if (paths == null) {
            return files;
        }
        for (String path : paths.split("\n")) {
            files.add(new File(path));
        }
        if (!app.deleteSharedPreferences(OLD_PREFS_NAME)) {
            Log.w(TAG, "The recording that an older version remembered could not be forgotten");
        }
        return files;
    }
}
