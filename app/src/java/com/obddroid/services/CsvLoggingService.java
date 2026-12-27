package com.obddroid.services;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.PluralsRes;
import androidx.annotation.StringRes;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.preference.PreferenceManager;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.link.Clock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;
import com.obddroid.ui.activities.MainActivity;
import com.obddroid.utils.PermissionManager;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Foreground service that records live PID updates into CSV files.
 *
 * This consolidated class includes all CSV logging functionality:
 * - CsvLoggingService: Main foreground service
 * - CsvData: In-memory CSV data structure
 * - CsvLoggingState: Shared state container
 * - CsvWriterThread: Background writer thread
 * - CsvLoggingController: Public API for starting/stopping
 */
public class CsvLoggingService extends Service {

    public static final String ACTION_START = "com.obddroid.action.CSV_LOGGING_START";
    public static final String ACTION_STOP = "com.obddroid.action.CSV_LOGGING_STOP";
    public static final String ACTION_STATUS_BROADCAST = "com.obddroid.action.CSV_LOGGING_STATUS";
    public static final String EXTRA_STATUS = "status";
    /** The file of the recording that ended; every file, comma-separated, when it filled several. */
    public static final String EXTRA_FILE_NAME = "file_name";
    /** The paths of those of them that can be read now, oldest first, for {@link #shareIntent}. */
    public static final String EXTRA_FILE_PATHS = "file_paths";

    public static final int STATUS_STARTED = 1;
    public static final int STATUS_STOPPED = 2;
    public static final int STATUS_AUTO_PAUSED = 3;
    public static final int STATUS_ERROR = 4;
    /** The storage was full or went away, so the recording ended. Its files hold what was saved before. */
    public static final int STATUS_STORAGE_FAILED = 5;
    /** The app was ended during the recording. Only a notification says so, see {@link CutOffRecording}. */
    static final int STATUS_CUT_OFF = 6;

    private static final String CHANNEL_ID = "csv_logging";
    /** Package-private for tests. */
    static final int NOTIFICATION_ID = 3433;
    /** Its own, so that a recording started right after does not take its place. */
    private static final int CUT_OFF_NOTIFICATION_ID = 3434;
    private static final int SHARE_FINISHED_REQUEST = 201;
    private static final int SHARE_CUT_OFF_REQUEST = 202;
    private static final int MIN_ROW_TIMEOUT_MS = 100;
    private static final int MAX_SEGMENT_TIMEOUT_MS = 10_000;
    private static final int AUTOMATIC_PAUSE_MS = 60_000;

    private final Object lock = new Object();
    /** Live data (service 01, including custom and sensor values) in the value store. */
    static final int SERVICE_LIVE_DATA = 0x01;

    /** Package-private for tests. */
    final ValueStore.Observer valueObserver = new ValueStore.Observer() {
        @Override
        public void onValue(ValueKey key, DecodedValue value, long atMillis) {
            if (CsvLoggingState.isRecording()) {
                handleDataSample(key, value);
            }
        }

        @Override
        public void onUnavailable(int service, int pid) {
            forgetValues(key -> key.service() == service && key.pid() == pid);
        }

        @Override
        public void onDropped(ValueKey dropped) {
            forgetValues(key -> key.service() == dropped.service() && key.pid() == dropped.pid()
                    && key.field().equals(dropped.field()));
        }

        /** The store has let go of the vehicle's values; the phone sensors' are still in it. */
        @Override
        public void onVehicleValuesCleared() {
            ValueStore store = values();
            forgetValues(key -> store.get(key) == null);
            synchronized (lock) {
                stopWaitingForVinLocked();
            }
        }

        @Override
        public void onCleared(int service) {
            synchronized (lock) {
                knownColumns.clear();
                segment = new CsvData();
            }
        }
    };
    private ValueStore.Subscription valueSubscription;
    private final Set<String> knownColumns = new LinkedHashSet<>();
    private Handler handler;
    /** Package-private for tests. */
    CsvWriterThread writer;
    /** Package-private for tests. */
    CsvData segment;
    /** Package-private for tests. */
    CutOffRecording cutOff;
    /** Whose rows the file gets. */
    private RecordedCar car = new RecordedCar();
    /** The rows of {@link #segment} wait for the VIN, which tells whether they go in the same file. */
    private boolean waitsForVin;
    /**
     * Times every interval of the recording. Wall time is only for the time a row carries and for
     * file names. Package-private for tests.
     */
    Clock clock = Clock.SYSTEM;
    /** When the last row was saved and the last segment written, by {@link #clock}. */
    private long lastSaved;
    private long lastWritten;

    /** Package-private for tests. */
    final Runnable automaticTimer = new Runnable() {
        @Override
        public void run() {
            boolean shouldAutoPause = false;
            synchronized (lock) {
                if (!CsvLoggingState.isRecording()) {
                    return;
                }
                long now = clock.nowMillis();
                if (segment != null && segment.hasPendingData() && now - lastSaved >= MIN_ROW_TIMEOUT_MS) {
                    segment.saveRow();
                    CsvLoggingState.incrementDataRow();
                    lastSaved = now;
                }
                if (car.waitIsOver(now)) {
                    stopWaitingForVinLocked(); // the car may have gone silent, but the phone's sensors go on
                }
                if (segment != null && segment.size() > 0 && now - lastWritten >= MAX_SEGMENT_TIMEOUT_MS) {
                    writeSegmentLocked();
                }
                updateActiveNotificationLocked();
                // Rows that wait for the VIN are not written yet, though the car is sending again
                if (!waitsForVin && now - lastWritten >= AUTOMATIC_PAUSE_MS) {
                    shouldAutoPause = true;
                }
            }
            if (shouldAutoPause) {
                stopRecordingInternal(true);
            } else if (handler != null) {
                handler.postDelayed(this, 1000);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        cutOff = CutOffRecording.get(this);
    }

    @Override
    public void onDestroy() {
        stopRecordingInternal(false);
        super.onDestroy();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        cutOff.tellOnce(this);
        if (ACTION_START.equals(action)) {
            try {
                startRecording();
            } finally {
                CsvLoggingController.startIsOver();
            }
            return START_STICKY; // so that Android starts the service again to say what was cut off
        }
        if (!CsvLoggingState.isRecording()) {
            // The recording ended by itself before this Stop came, which started the service again.
            // Or Android ended the app and now starts the service again, without an intent: the
            // connection to the adapter went with the app, so the recording cannot go on.
            endUnlessStartedAgain(startId);
        } else if (ACTION_STOP.equals(action)) {
            stopRecordingInternal(false);
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startRecording() {
        synchronized (lock) {
            if (CsvLoggingState.isRecording()) {
                updateActiveNotificationLocked();
                return;
            }

            // First: Android ends the app when a service started for the foreground stops before it.
            CsvLoggingState.resetCounters();
            enterForeground();

            // The controller has checked this, but the storage can go away before the service runs.
            File directory = getExternalFilesDir(null);
            if (directory == null) {
                leaveForeground();
                sendStatusBroadcast(STATUS_ERROR);
                endService();
                return;
            }

            segment = new CsvData();
            car = new RecordedCar();
            waitsForVin = false;
            CsvWriterThread started = newWriter(directory, failed -> onMainThread(() -> storageFailed(failed)));
            writer = started;
            cutOff.begin(started);
            started.whenFileSaved = files -> cutOff.saved(started, files);
            started.start();
            CsvLoggingState.setLastFileName(null);
            CsvLoggingState.setRecording(true);
            LinkService.get().liveDataUsers().begin(this);
            startIntervals();

            knownColumns.clear();
            refreshColumnsLocked();
            valueSubscription = values().observe(SERVICE_LIVE_DATA, ValueStore.ANY, valueObserver);
            // Phone sensors that are on in Live Data are recorded after that screen closes too
            GpsTelemetryManager.get(this).keepOn(this);
            SensorTelemetryManager.get(this).keepOn(this);

            handler.postDelayed(automaticTimer, 1000);
        }

        sendStatusBroadcast(STATUS_STARTED);
    }

    /** Package-private for tests. */
    CsvWriterThread newWriter(File directory, Consumer<CsvWriterThread> whenFailed) {
        return new CsvWriterThread(directory, whenFailed);
    }

    /** Package-private for tests. */
    void onMainThread(Runnable task) {
        handler.post(task);
    }

    /** Nothing more can be saved, so the recording ends; the driver is told once it has. */
    private void storageFailed(CsvWriterThread failed) {
        synchronized (lock) {
            if (writer != failed) {
                return; // Stopped meanwhile, which tells the driver too
            }
        }
        stopRecordingInternal(false);
    }

    /** Package-private for tests. */
    void enterForeground() {
        ensureNotificationChannel();
        // connectedDevice: logging streams from the OBD adapter (manifest foregroundServiceType).
        ServiceCompat.startForeground(this, NOTIFICATION_ID, createActiveNotification(),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0);
    }

    /** Package-private for tests. */
    void leaveForeground() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
    }

    /** Ends the service, but not when a newer command is waiting for it. Package-private for tests. */
    void endUnlessStartedAgain(int startId) {
        stopSelf(startId);
    }

    /** Ends the service with its recording. Package-private for tests. */
    void endService() {
        stopSelf();
    }

    /** The row and segment intervals count from now. Package-private for tests. */
    void startIntervals() {
        synchronized (lock) {
            lastSaved = clock.nowMillis();
            lastWritten = lastSaved;
        }
    }

    private void stopRecordingInternal(boolean dueToInactivity) {
        CsvWriterThread writerToClose;
        int status = dueToInactivity ? STATUS_AUTO_PAUSED : STATUS_STOPPED;

        synchronized (lock) {
            if (!CsvLoggingState.isRecording()) {
                return;
            }

            if (handler != null) {
                handler.removeCallbacks(automaticTimer);
            }

            if (segment != null && segment.hasPendingData()) {
                segment.saveRow();
                CsvLoggingState.incrementDataRow();
            }
            stopWaitingForVinLocked();
            writeSegmentLocked();

            if (valueSubscription != null) {
                valueSubscription.cancel();
                valueSubscription = null;
            }
            GpsTelemetryManager.get(this).release(this);
            SensorTelemetryManager.get(this).release(this);

            writerToClose = writer;
            segment = new CsvData();
            writer = null;

            CsvLoggingState.setRecording(false);
        }
        LinkService.get().liveDataUsers().end(this);

        leaveForeground();

        if (writerToClose != null) {
            // The last rows may open one more file, so the files are known once they are written.
            writerToClose.finish((files, complete) -> onMainThread(() -> {
                announceFinished(files, !complete ? STATUS_STORAGE_FAILED : status);
                cutOff.ended(writerToClose);
            }));
        } else {
            announceFinished(new ArrayList<>(), status);
        }

        endService();
    }

    private void announceFinished(List<File> files, int status) {
        if (CsvLoggingState.isRecording()) {
            return; // Started again meanwhile: the notification and the status are the new recording's.
        }
        if (!files.isEmpty()) {
            CsvLoggingState.setLastFileName(files.get(files.size() - 1).getName());
        }
        // A recording that ended by itself says so also when it saved nothing: no screen may be open.
        if (!files.isEmpty() || status == STATUS_STORAGE_FAILED || status == STATUS_AUTO_PAUSED) {
            showFinishedNotification(files, status);
        }
        sendStatusBroadcast(status, files);
    }

    /** The title of the notification of a recording that ended, however it did. */
    @StringRes
    static int finishedTitle() {
        return R.string.csv_logging_stopped;
    }

    /** What the driver is told of a recording that ended by itself with this status and saved nothing. */
    @StringRes
    static int finishedEmptyText(int status) {
        return status == STATUS_AUTO_PAUSED
                ? R.string.csv_logging_auto_pause_message : R.string.csv_logging_storage_failed_empty;
    }

    /** What the driver is told of a recording that ended with this status; %1$s is its file. */
    @StringRes
    public static int finishedText(int status) {
        switch (status) {
            case STATUS_AUTO_PAUSED:
                return R.string.csv_logging_auto_paused;
            case STATUS_STORAGE_FAILED:
                return R.string.csv_logging_storage_failed;
            case STATUS_CUT_OFF:
                return R.string.csv_logging_cut_off;
            default:
                return R.string.csv_logging_finished_text;
        }
    }

    /** As {@link #finishedText}, for several files: how many, and their folder. */
    @PluralsRes
    static int finishedFilesText(int status) {
        switch (status) {
            case STATUS_AUTO_PAUSED:
                return R.plurals.csv_logging_auto_paused_files;
            case STATUS_STORAGE_FAILED:
                return R.plurals.csv_logging_storage_failed_files;
            case STATUS_CUT_OFF:
                return R.plurals.csv_logging_cut_off_files;
            default:
                return R.plurals.csv_logging_finished_files;
        }
    }

    private static String joinNames(List<File> files, String separator) {
        List<String> names = new ArrayList<>();
        for (File file : files) {
            names.add(file.getName());
        }
        return TextUtils.join(separator, names);
    }

    private static ValueStore values() {
        return LinkService.get().values();
    }

    /**
     * Leaves the cells of values that went away empty from the next row on. Their columns stay, so
     * the file stays one table. A reading no row has yet is saved first.
     */
    private void forgetValues(Predicate<ValueKey> gone) {
        synchronized (lock) {
            if (!CsvLoggingState.isRecording() || segment == null) {
                return;
            }
            if (segment.hasPendingData()) {
                segment.saveRow();
                CsvLoggingState.incrementDataRow();
                lastSaved = clock.nowMillis();
            }
            segment.removeData(gone);
        }
    }

    private void handleDataSample(ValueKey key, DecodedValue value) {
        String mnemonic = columnName(values(), value);
        String formattedValue = formatValue(value);
        ValueDefinition definition = values().definition(key.service(), key.pid(), key.field());
        boolean ofVehicle = definition == null || definition.source() != ValueDefinition.Source.SENSOR;
        RecordedCar.Source source = ofVehicle ? RecordedCar.Source.now() : null;
        synchronized (lock) {
            if (segment == null) {
                segment = new CsvData();
            }
            if (ofVehicle) {
                separateCarsLocked(source);
            }
            if (!knownColumns.contains(mnemonic)) {
                refreshColumnsLocked();
            }
            segment.setData(mnemonic, key, formattedValue);
            CsvLoggingState.incrementDataPoint();
            long now = clock.nowMillis();
            if (now - lastSaved >= MIN_ROW_TIMEOUT_MS) {
                segment.saveRow();
                CsvLoggingState.incrementDataRow();
                lastSaved = now;
            }
            if (segment.size() >= 1000) {
                writeSegmentLocked();
            }
        }
    }

    /** Before a vehicle reading is taken: begins a new file if it is another car's. */
    private void separateCarsLocked(RecordedCar.Source source) {
        RecordedCar.Verdict verdict = car.reading(source, clock.nowMillis());
        if (verdict != RecordedCar.Verdict.SAME && !waitsForVin) {
            writeSegmentLocked(); // what the file's own car has left
        }
        waitsForVin = verdict == RecordedCar.Verdict.UNDECIDED;
        if (verdict == RecordedCar.Verdict.ANOTHER) {
            startNewFileLocked();
        }
    }

    private void stopWaitingForVinLocked() {
        if (waitsForVin) {
            waitsForVin = false;
            car.stopWaiting();
            startNewFileLocked();
        }
    }

    private void startNewFileLocked() {
        segment.startNewFile();
        knownColumns.clear(); // the columns of the last car went
    }

    private void writeSegmentLocked() {
        if (waitsForVin || writer == null || segment == null || segment.size() == 0) {
            return;
        }
        CsvData current = segment;
        segment = new CsvData(current);
        writer.write(current);
        lastWritten = clock.nowMillis();
    }

    private void refreshColumnsLocked() {
        if (segment == null) {
            segment = new CsvData();
        }
        ValueStore store = values();
        List<DecodedValue> current = store.values(SERVICE_LIVE_DATA, ValueStore.ANY);
        if (current.isEmpty()) {
            return;
        }
        // Columns written so far keep their place, also when the store no longer has their value.
        Set<String> ordered = new LinkedHashSet<>(segment.columns);
        for (DecodedValue value : current) {
            ordered.add(columnName(store, value));
        }
        knownColumns.clear();
        knownColumns.addAll(ordered);
        segment.setColumns(new ArrayList<>(ordered));
    }

    /** The CSV column of a value: its mnemonic, else its name, else its PID. */
    public static String columnName(ValueStore store, DecodedValue value) {
        ValueDefinition definition = store.definition(value.service(), value.pid(), value.field());
        if (definition != null && definition.mnemonic() != null && !definition.mnemonic().isEmpty()) {
            return definition.mnemonic();
        }
        if (value.name() != null && !value.name().isEmpty()) {
            return value.name();
        }
        return "PID_" + value.pid();
    }

    public static String formatValue(DecodedValue value) {
        if (value.hasNumber()) {
            return String.format(Locale.US, "%." + Math.max(0, value.decimals()) + "f", value.value());
        }
        return value.text() != null ? value.text() : "";
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.csv_logging_title),
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription(getString(R.string.csv_logging_channel_description));
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    /** Package-private for tests. */
    Notification createActiveNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, CsvLoggingService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String text = getResources().getQuantityString(
            R.plurals.csv_logging_notification_text,
            CsvLoggingState.getDataPoints(),
            CsvLoggingState.getDataPoints(),
            CsvLoggingState.getDataRows()
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.csv_logging_notification_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_csv_24)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(
                R.drawable.ic_save_24,
                getString(R.string.csv_logging_stop),
                stopPendingIntent
            )
            .build();
    }

    /** Package-private for tests. */
    void showNotification(Notification notification) {
        showNotification(this, NOTIFICATION_ID, notification);
    }

    /** Without the notification permission (Android 13+) the system would drop it, so it is not sent. */
    private static void showNotification(Context context, int id, Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManagerCompat.from(context).notify(id, notification);
    }

    private void updateActiveNotificationLocked() {
        Notification notification = createActiveNotification();
        showNotification(notification);
    }

    /** The files that are there: {@link #shareIntent} fails for one that went away with the storage. */
    static List<File> shareable(List<File> files) {
        List<File> there = new ArrayList<>(files);
        there.removeIf(file -> !file.exists());
        return there;
    }

    /** Lets the driver choose an app to send a finished recording's files to. */
    public static Intent shareIntent(Context context, List<File> files) {
        ArrayList<Uri> uris = new ArrayList<>();
        for (File file : files) {
            uris.add(FileProvider.getUriForFile(context, context.getPackageName() + ".provider", file));
        }
        Intent shareIntent = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
            .setType("text/csv")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (uris.size() == 1) {
            shareIntent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        } else {
            shareIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        return Intent.createChooser(shareIntent, context.getString(R.string.csv_logging_share));
    }

    /** Package-private for tests. */
    void showFinishedNotification(List<File> files, int status) {
        showFinishedNotification(this, files, status);
    }

    /** For {@link CutOffRecording}. The channel is there: the recording that was cut off made it. */
    static void showCutOffNotification(Context context, List<File> files) {
        showFinishedNotification(context, files, STATUS_CUT_OFF);
    }

    private static void showFinishedNotification(Context context, List<File> files, int status) {
        showNotification(context, finishedNotificationId(status), finishedNotification(context, files, status));
    }

    /** Where the notification of a recording that ended with this status goes. */
    static int finishedNotificationId(int status) {
        return status == STATUS_CUT_OFF ? CUT_OFF_NOTIFICATION_ID : NOTIFICATION_ID;
    }

    /** Each notification that can be there at the same time as others needs its own, to share its own files. */
    static int shareRequest(int status) {
        return status == STATUS_CUT_OFF ? SHARE_CUT_OFF_REQUEST : SHARE_FINISHED_REQUEST;
    }

    /** As {@link #shareIntent}, for those of the files that are there; null without one. */
    @Nullable
    static Intent shareWhatIsThere(Context context, List<File> files) {
        List<File> there = shareable(files);
        return there.isEmpty() ? null : shareIntent(context, there);
    }

    private static Notification finishedNotification(Context context, List<File> files, int status) {
        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
            context,
            200,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String contentText;
        String expandedText;
        if (files.isEmpty()) {
            contentText = context.getString(finishedEmptyText(status));
            expandedText = contentText;
        } else if (files.size() == 1) {
            contentText = context.getString(finishedText(status), files.get(0).getName());
            expandedText = contentText;
        } else {
            contentText = context.getResources().getQuantityString(finishedFilesText(status),
                    files.size(), files.size(), files.get(0).getParent());
            expandedText = contentText + "\n" + joinNames(files, "\n");
        }

        NotificationCompat.Builder notification = new NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(finishedTitle()))
            .setContentText(contentText)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(expandedText))
            .setSmallIcon(R.drawable.ic_csv_24)
            .setContentIntent(contentIntent)
            .setAutoCancel(true);
        Intent share = shareWhatIsThere(context, files);
        if (share != null) {
            notification.addAction(
                R.drawable.ic_share_24,
                context.getString(R.string.csv_logging_share),
                PendingIntent.getActivity(
                    context,
                    shareRequest(status),
                    share,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                )
            );
        }

        return notification.build();
    }

    /** Package-private for tests. */
    void sendStatusBroadcast(int status, List<File> files) {
        sendStatusBroadcast(this, status, files.isEmpty() ? null : joinNames(files, ", "), files);
    }

    /** Package-private for tests. */
    void sendStatusBroadcast(int status) {
        sendStatusBroadcast(status, new ArrayList<>());
    }

    private static void sendStatusBroadcast(Context context, int status, @Nullable String fileName,
                                            List<File> files) {
        Intent broadcast = new Intent(ACTION_STATUS_BROADCAST);
        broadcast.setPackage(context.getPackageName());
        broadcast.putExtra(EXTRA_STATUS, status);
        if (fileName != null) {
            broadcast.putExtra(EXTRA_FILE_NAME, fileName);
            broadcast.putStringArrayListExtra(EXTRA_FILE_PATHS, sharePaths(files));
        }
        context.sendBroadcast(broadcast);
    }

    /** What an open screen is given to offer for Share. Package-private for tests. */
    static ArrayList<String> sharePaths(List<File> files) {
        ArrayList<String> paths = new ArrayList<>();
        for (File file : shareable(files)) {
            paths.add(file.getPath());
        }
        return paths;
    }

    // ========== NESTED CLASSES ==========

    /**
     * Append-only in-memory table that aggregates the most recent snapshot of PID data.
     * Rows are flushed to disk by {@link CsvWriterThread}.
     */
    static final class CsvData {

        private List<String> columns;
        private Map<String, String> columnInstances;
        private Map<String, String> latestValues;
        /** The value each entry of {@link #latestValues} is a reading of. */
        private Map<String, ValueKey> latestKeys;
        private Map<Long, Map<String, String>> rows;
        private boolean hasNewColumns;
        private boolean startsNewFile;
        private boolean hasPendingData;

        CsvData() {
            this.columns = new ArrayList<>();
            this.columnInstances = new HashMap<>();
            this.latestValues = new HashMap<>();
            this.latestKeys = new HashMap<>();
            this.rows = new HashMap<>();
            this.hasNewColumns = false;
            this.hasPendingData = false;
        }

        CsvData(List<String> columns) {
            this();
            setColumns(columns);
        }

        CsvData(CsvData previous) {
            this.columns = new ArrayList<>(previous.columns);
            this.columnInstances = new HashMap<>(previous.columnInstances);
            this.latestValues = new HashMap<>(previous.latestValues);
            this.latestKeys = new HashMap<>(previous.latestKeys);
            this.rows = new HashMap<>();
            this.hasNewColumns = false;
            this.hasPendingData = false;
        }

        void setColumns(List<String> columns) {
            if (!this.columns.containsAll(columns)) {
                hasNewColumns = true;
            }
            this.columns = new ArrayList<>(columns);
            this.columnInstances = new HashMap<>(this.columns.size());
            for (String key : this.columns) {
                this.columnInstances.put(key, key);
            }
        }

        void setData(String key, ValueKey source, String value) {
            if (key == null) {
                return;
            }
            String resolvedKey = columnInstances.get(key);
            if (resolvedKey == null) {
                columns.add(key);
                columnInstances.put(key, key);
                resolvedKey = key;
                hasNewColumns = true;
            }
            latestValues.put(resolvedKey, value);
            latestKeys.put(resolvedKey, source);
            hasPendingData = true;
        }

        /** Forgets the latest readings of these values; their columns and saved rows stay. */
        void removeData(Predicate<ValueKey> gone) {
            latestKeys.values().removeIf(gone);
            latestValues.keySet().retainAll(latestKeys.keySet());
        }

        void saveRow() {
            if (!hasPendingData) {
                return;
            }
            long timestamp = System.currentTimeMillis();
            Map<String, String> row = new HashMap<>(latestValues);
            rows.put(timestamp, row);
            hasPendingData = false;
        }

        long getStartTime() {
            if (rows.isEmpty()) {
                return System.currentTimeMillis();
            }
            Long[] timestamps = rows.keySet().toArray(new Long[0]);
            Arrays.sort(timestamps);
            return timestamps[0];
        }

        long getEndTime() {
            if (rows.isEmpty()) {
                return System.currentTimeMillis();
            }
            Long[] timestamps = rows.keySet().toArray(new Long[0]);
            Arrays.sort(timestamps);
            return timestamps[timestamps.length - 1];
        }

        int size() {
            return rows.size();
        }

        /** Whether this segment has a column that the one before it did not have, and so needs a header of its own. */
        boolean hasNewColumns() {
            return hasNewColumns;
        }

        /** The rows here and from here on get a file of their own, with only the columns they use. */
        void startNewFile() {
            startsNewFile = true;
            Set<String> used = new HashSet<>(latestValues.keySet());
            for (Map<String, String> row : rows.values()) {
                used.addAll(row.keySet());
            }
            columns.retainAll(used);
            columnInstances.keySet().retainAll(used);
        }

        boolean startsNewFile() {
            return startsNewFile;
        }

        boolean hasPendingData() {
            return hasPendingData;
        }

        void writeOutput(OutputStreamWriter writer, boolean includeHeader) throws IOException {
            if (includeHeader) {
                StringBuilder header = new StringBuilder();
                header.append("timestamp");
                for (String column : columns) {
                    header.append(',');
                    header.append(quoteCell(column));
                }
                header.append("\r\n");
                writer.write(header.toString());
            }

            Long[] timestamps = rows.keySet().toArray(new Long[0]);
            Arrays.sort(timestamps);
            for (Long timestamp : timestamps) {
                Map<String, String> row = rows.get(timestamp);
                if (row == null) {
                    continue;
                }
                StringBuilder dataRow = new StringBuilder();
                dataRow.append(timestamp);
                for (String column : columns) {
                    dataRow.append(',');
                    dataRow.append(quoteCell(row.get(column)));
                }
                dataRow.append("\r\n");
                writer.write(dataRow.toString());
            }
        }

        private static String quoteCell(String value) {
            if (value == null) {
                return "";
            }
            boolean needsQuote = value.contains(",") || value.contains("\"") || value.contains("\n");
            String escaped = value.replace("\"", "\"\"");
            if (needsQuote) {
                return "\"" + escaped + "\"";
            }
            return escaped;
        }
    }

    /**
     * In-memory state container for the CSV logging feature.
     * Provides quick access for UI components without needing to bind to the service.
     */
    public static final class CsvLoggingState {

        private static final AtomicBoolean recording = new AtomicBoolean(false);
        private static final AtomicInteger dataPoints = new AtomicInteger();
        private static final AtomicInteger dataRows = new AtomicInteger();
        private static final AtomicReference<String> lastFileName = new AtomicReference<>();

        private CsvLoggingState() {
            // utility holder
        }

        public static boolean isRecording() {
            return recording.get();
        }

        static void setRecording(boolean active) {
            recording.set(active);
        }

        public static int getDataPoints() {
            return dataPoints.get();
        }

        public static int getDataRows() {
            return dataRows.get();
        }

        static void resetCounters() {
            dataPoints.set(0);
            dataRows.set(0);
        }

        static void incrementDataPoint() {
            dataPoints.incrementAndGet();
        }

        static void incrementDataRow() {
            dataRows.incrementAndGet();
        }

        public static String getLastFileName() {
            return lastFileName.get();
        }

        static void setLastFileName(String fileName) {
            lastFileName.set(fileName);
        }
    }

    /**
     * Serialises {@link CsvData} segments to disk on a background thread. A segment with new columns
     * starts a new file, so that no row has more cells than the header of its file, and so does one
     * with the rows of another car.
     */
    static class CsvWriterThread extends HandlerThread {

        private static final String TAG = "CsvWriterThread";

        private final List<CsvData> queue;
        private final File path;
        /** The files of this recording, oldest first. Only the writer thread uses it. */
        private final List<File> files = new ArrayList<>();
        private final SimpleDateFormat timestampFormatter;
        private OutputStreamWriter writer;
        /** The newest of {@link #files} has at least one whole segment. */
        private boolean newestHasSegment;
        /** An error lost rows, so nothing more is written. Only the writer thread uses it. */
        private boolean failed;
        private final Consumer<CsvWriterThread> whenFailed;
        /** Gets the files so far, on this thread, when one more has rows. Set before the first segment. */
        Consumer<List<File>> whenFileSaved = files -> { };

        /** @param whenFailed called on this thread, once, when a segment cannot be written */
        CsvWriterThread(File path, Consumer<CsvWriterThread> whenFailed) {
            super("CsvWriterThread");
            this.queue = new ArrayList<>();
            this.path = path;
            // Local time, so without the 'Z' that means UTC
            this.timestampFormatter = new SimpleDateFormat("yyyy-MM-dd'T'HHmmss", Locale.US);
            this.whenFailed = whenFailed;
            testWrite();
        }

        private void testWrite() {
            if (path == null) {
                Log.e(TAG, "External files directory unavailable");
                return;
            }
            try {
                File destination = new File(path, "test.txt");
                OutputStreamWriter test = new OutputStreamWriter(new BufferedOutputStream(new FileOutputStream(destination)));
                test.write("Test write\n");
                test.close();
                //noinspection ResultOfMethodCallIgnored
                destination.delete();
            } catch (IOException e) {
                Log.e(TAG, "Error confirming write permission", e);
            }
        }

        /** Runs {@code task} on this thread, once it is ready. Package-private for tests. */
        void post(Runnable task) {
            new Handler(getLooper()).post(task);
        }

        /** Package-private for tests. */
        OutputStream open(File destination) throws IOException {
            return new FileOutputStream(destination);
        }

        void write(CsvData data) {
            synchronized (queue) {
                queue.add(data);
            }
            post(this::writeQueued);
        }

        private OutputStreamWriter openWriter(CsvData segment) throws IOException {
            if (path == null) {
                throw new IOException("No storage directory available");
            }
            Date timestamp = new Date(segment.getStartTime());
            String name = "obddroid_" + timestampFormatter.format(timestamp);
            File destination = new File(path, name + ".csv");
            // The name has whole seconds; a second file of the same second must not replace the first.
            for (int number = 2; destination.exists(); number++) {
                destination = new File(path, name + "_" + number + ".csv");
            }
            OutputStreamWriter opened = new OutputStreamWriter(new BufferedOutputStream(open(destination)));
            files.add(destination);
            newestHasSegment = false;
            return opened;
        }

        /** Package-private for tests. */
        List<File> files() {
            return new ArrayList<>(files);
        }

        boolean isOpen() {
            return writer != null;
        }

        /** Package-private for tests. */
        void writeQueued() {
            while (true) {
                CsvData segment;
                synchronized (queue) {
                    if (queue.isEmpty()) {
                        return;
                    }
                    segment = queue.remove(0);
                }
                if (segment.size() > 0) {
                    writeOut(segment);
                }
            }
        }

        /** Package-private for tests. */
        void writeOut(CsvData segment) {
            if (failed) {
                return;
            }
            try {
                if (writer != null && (segment.hasNewColumns() || segment.startsNewFile())) {
                    OutputStreamWriter finished = writer;
                    writer = null;
                    finished.close();
                }

                if (writer == null) {
                    writer = openWriter(segment);
                    segment.writeOutput(writer, true);
                } else {
                    segment.writeOutput(writer, false);
                }
                writer.flush();
                if (!newestHasSegment) {
                    newestHasSegment = true;
                    whenFileSaved.accept(files());
                }
            } catch (IOException e) {
                Log.w(TAG, "Error while outputting csv data", e);
                failed = true;
                closeNow();
                forgetEmptyFile();
                whenFailed.accept(this);
            }
        }

        /** A file that was only just made when the error came holds no part of the recording. */
        private void forgetEmptyFile() {
            if (files.isEmpty() || newestHasSegment) {
                return;
            }
            File newest = files.get(files.size() - 1);
            if (newest.length() == 0) {
                files.remove(newest);
                //noinspection ResultOfMethodCallIgnored
                newest.delete();
            }
        }

        /**
         * Writes what is queued, closes the file, hands over the recording's files, with false if
         * rows are missing from them because of an error, and ends the thread.
         */
        void finish(BiConsumer<List<File>, Boolean> whenDone) {
            post(() -> {
                writeQueued();
                closeNow();
                whenDone.accept(files(), !failed);
            });
            quitSafely();
        }

        /** Package-private for tests. */
        void closeNow() {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException e) {
                    Log.w(TAG, "Error while finishing writing csv data", e);
                    failed = true;
                }
                writer = null;
            }
        }
    }

    /**
     * Entry-point helpers for starting or stopping the CSV logging foreground service.
     */
    public static final class CsvLoggingController {

        /** True once the driver was asked for the notification permission. */
        static final String PREF_NOTIFICATION_ASKED = "csv_logging_notification_asked";

        /**
         * Needs the live data polling from the tap on Start until the service has its command and
         * needs it itself. The screen may close in between, and nothing would start the polling
         * again (obd-oiw2).
         */
        private static final Object STARTING = new Object();

        private CsvLoggingController() {
            // utility holder
        }

        public static void toggleLogging(Activity activity) {
            if (CsvLoggingState.isRecording()) {
                stopLogging(activity);
            } else {
                startLogging(activity);
            }
        }

        /**
         * Starts a recording. The first one asks for the notification permission (Android 13+),
         * without which the recording has no notification and so no Stop button outside the app.
         * With no storage to write to, nothing starts and the driver is told.
         */
        public static void startLogging(Activity activity) {
            if (activity.getExternalFilesDir(null) == null) {
                sendStatusBroadcast(activity, STATUS_ERROR, null, new ArrayList<>());
                return;
            }
            Intent intent = new Intent(activity, CsvLoggingService.class);
            intent.setAction(CsvLoggingService.ACTION_START);
            startAndAskOnce(
                () -> holdPollingAndStart(() -> startForRecording(activity, intent)),
                Build.VERSION.SDK_INT,
                PermissionManager.hasNotificationPermission(activity),
                PreferenceManager.getDefaultSharedPreferences(activity),
                () -> PermissionManager.requestNotificationPermission(activity)
            );
        }

        /** Without a service to come, nobody would give the polling up again. */
        private static void holdPollingAndStart(Runnable start) {
            LinkService.get().liveDataUsers().begin(STARTING);
            try {
                start.run();
            } catch (RuntimeException e) {
                startIsOver();
                throw e;
            }
        }

        /** The service has done what a start asked of it: it records, or it refused to. */
        static void startIsOver() {
            LinkService.get().liveDataUsers().end(STARTING);
        }

        /**
         * Starts first, so the recording waits for no answer. A permission given later shows the
         * notification at its next update. Package-private for tests.
         */
        static void startAndAskOnce(Runnable start, int sdk, boolean granted,
                                    SharedPreferences preferences, Runnable ask) {
            start.run();
            if (sdk < Build.VERSION_CODES.TIRAMISU || granted
                    || preferences.getBoolean(PREF_NOTIFICATION_ASKED, false)) {
                return;
            }
            preferences.edit().putBoolean(PREF_NOTIFICATION_ASKED, true).apply();
            ask.run();
        }

        /**
         * Ends the recording. A plain start: Android 8+ ends the app when a service started for the
         * foreground does not go there, and a stopping one has no reason to. An open screen may do
         * this, and so may the app while the recording is in the foreground.
         */
        public static void stopLogging(Context context) {
            Intent intent = new Intent(context, CsvLoggingService.class);
            intent.setAction(CsvLoggingService.ACTION_STOP);
            context.startService(intent);
        }

        private static void startForRecording(Context context, Intent intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent);
            } else {
                context.startService(intent);
            }
        }
    }
}
