package com.obddroid.services;

import android.app.Notification;
import android.content.Context;
import android.content.Intent;

import com.obddroid.link.VirtualClock;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.function.Consumer;

/**
 * The recording service without Android: the writer writes at once, on the test's thread, to a
 * folder that can run full, and what the driver would be told is written down in {@link #told}.
 */
class TestRecorder extends CsvLoggingService {

    /** Each notification and message about the end of a recording: which, its status and its files. */
    final List<String> told = new ArrayList<>();
    /** The commands after which the service ended itself, if no newer one came. */
    final List<Integer> endedAfter = new ArrayList<>();
    /** How often the service ended itself with a recording, or because none could start. */
    int serviceEnds;
    final VirtualClock time = new VirtualClock(5_000);
    /** How many more bytes the storage takes. */
    long space = Long.MAX_VALUE;
    /** Whether new files can be made. */
    boolean storageThere = true;

    private final File folder;
    private final Queue<Runnable> mainThread = new ArrayDeque<>();

    TestRecorder(File folder) {
        this.folder = folder;
        clock = time;
        // Both managers keep the first phone they get
        GpsTelemetryManager.get(FakePhone.PHONE);
        SensorTelemetryManager.get(FakePhone.PHONE);
        onCreate();
    }

    void start() {
        onStartCommand(command(ACTION_START), 0, 1);
    }

    void stop() {
        stopWithoutMainThread();
        runMainThread();
    }

    /** Stops, but the end is not announced before the main thread runs again. */
    void stopWithoutMainThread() {
        onStartCommand(command(ACTION_STOP), 0, 2);
    }

    /** The time passes, and what was read meanwhile is written, as every ten seconds. */
    void pass(long millis) {
        time.advance(millis);
        automaticTimer.run();
        runMainThread();
    }

    /** What was read since the last segment, as a segment to write. */
    CsvData segmentWithARow() {
        segment.saveRow();
        return segment;
    }

    /** Ends a recording that a failed test left running. */
    void close() {
        onDestroy();
        CsvLoggingState.setRecording(false);
        CsvLoggingState.resetCounters();
    }

    private void runMainThread() {
        for (Runnable task = mainThread.poll(); task != null; task = mainThread.poll()) {
            task.run();
        }
    }

    private static Intent command(String action) {
        return new Intent() {
            @Override
            public String getAction() {
                return action;
            }
        };
    }

    private static String names(List<File> files) {
        List<String> names = new ArrayList<>();
        for (File file : files) {
            names.add(file.getName());
        }
        return names.toString();
    }

    @Override
    void onMainThread(Runnable task) {
        mainThread.add(task);
    }

    @Override
    CsvWriterThread newWriter(File directory, Consumer<CsvWriterThread> whenFailed) {
        return new CsvWriterThread(directory, whenFailed) {
            @Override
            void post(Runnable task) {
                task.run();
            }

            @Override
            OutputStream open(File destination) throws IOException {
                if (!storageThere) {
                    throw new IOException("no such folder");
                }
                return new LimitedStream(destination);
            }
        };
    }

    @Override
    void showFinishedNotification(List<File> files, int status) {
        told.add("notification " + status + " " + names(files));
    }

    @Override
    void sendStatusBroadcast(int status, List<File> files) {
        if (status != STATUS_STARTED) {
            told.add("message " + status + " " + names(files));
        }
    }

    @Override
    public Context getApplicationContext() {
        return FakePhone.PHONE;
    }

    @Override
    public File getExternalFilesDir(String type) {
        return folder;
    }

    @Override
    void enterForeground() {
    }

    @Override
    void leaveForeground() {
    }

    @Override
    void endUnlessStartedAgain(int startId) {
        endedAfter.add(startId);
    }

    @Override
    void endService() {
        serviceEnds++;
    }

    @Override
    Notification createActiveNotification() {
        return null;
    }

    @Override
    void showNotification(Notification notification) {
    }

    /** Takes bytes for as long as there is {@link #space}, and then part of them, as a full disk does. */
    private final class LimitedStream extends OutputStream {
        private final FileOutputStream file;

        LimitedStream(File destination) throws IOException {
            file = new FileOutputStream(destination);
        }

        @Override
        public void write(int b) throws IOException {
            if (space <= 0) {
                throw new IOException("No space left on device");
            }
            space--;
            file.write(b);
        }

        @Override
        public void close() throws IOException {
            file.close();
        }
    }
}
