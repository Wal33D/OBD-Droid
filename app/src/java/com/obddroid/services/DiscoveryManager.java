package com.obddroid.services.discovery;

import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.obddroid.BuildConfig;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.ecu.EcuInfo;
import com.obddroid.ecu.EcuManager;
import com.obddroid.services.VehicleManager;
import com.obddroid.utils.VinMask;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Unified Discovery System
 * Coordinates ECU discovery logging so testers can gather consistent datasets across vehicles.
 * Combines event types, event data, log writing, and discovery management.
 * Only debug builds write the events to files, the last {@link DiscoveryLogWriter#MAX_FILES}
 * sessions of them and with the VIN masked (obd-5snh).
 */
public final class DiscoveryManager implements EcuManager.EcuManagerListener,
        VehicleManager.VehicleChangeListener {

    private static final String TAG = "DiscoveryPipeline";

    // ═══════════════════════════════════════════════════════════════════════════════
    // NESTED TYPES
    // ═══════════════════════════════════════════════════════════════════════════════

    /**
     * Types of discovery events emitted while scanning for vehicle ECUs.
     */
    public enum DiscoveryEventType {
        SESSION_START,
        SESSION_END,
        CAPABILITY,
        STATUS,
        PASSIVE_ADDRESS,
        ECU_DISCOVERED,
        ECU_UPDATED,
        VEHICLE_ID,
        ERROR
    }

    /**
     * Represents a single entry in the discovery log.
     */
    static final class DiscoveryEvent {

        private final long timestampMs;
        private final String sessionId;
        private final DiscoveryEventType type;
        private final String message;
        private final Integer ecuAddress;
        private final JSONObject data;

        DiscoveryEvent(String sessionId,
                       DiscoveryEventType type,
                       @Nullable String message,
                       @Nullable Integer ecuAddress,
                       @Nullable JSONObject data) {
            this.timestampMs = System.currentTimeMillis();
            this.sessionId = sessionId;
            this.type = type;
            this.message = message;
            this.ecuAddress = ecuAddress;
            this.data = data;
        }

        String toJsonLine() throws JSONException {
            JSONObject json = new JSONObject();
            json.put("timestamp", timestampMs);
            json.put("sessionId", sessionId);
            json.put("type", type.name());
            if (message != null && !message.isEmpty()) {
                json.put("message", message);
            }
            if (ecuAddress != null) {
                json.put("ecuAddress", String.format("0x%X", ecuAddress));
            }
            if (data != null && data.length() > 0) {
                json.put("data", data);
            }
            return json.toString();
        }

        String toLogcatString() {
            StringBuilder builder = new StringBuilder();
            builder.append(type.name());
            if (message != null && !message.isEmpty()) {
                builder.append(" | ").append(message);
            }
            if (ecuAddress != null) {
                builder.append(" (addr=").append(String.format("0x%X", ecuAddress)).append(")");
            }
            return builder.toString();
        }
    }

    /**
     * Writes discovery events to newline-delimited JSON on disk, one file for each session.
     */
    static final class DiscoveryLogWriter implements AutoCloseable {

        static final int MAX_FILES = 10;
        private static final String FOLDER = "logs/discovery";
        private static final String SUFFIX = ".jsonl";

        private final File logFile;
        private final Writer writer;
        private final Object lock = new Object();

        DiscoveryLogWriter(Context context, String sessionId) throws IOException {
            File baseDir = new File(context.getExternalFilesDir(null), FOLDER);
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                throw new IOException("Unable to create discovery log directory: " + baseDir.getAbsolutePath());
            }
            logFile = new File(baseDir, sessionId + SUFFIX);
            writer = new BufferedWriter(new FileWriter(logFile, true));
            deleteOlderFiles(baseDir);
        }

        /** Leaves this session's file and the newest others, {@link #MAX_FILES} in all. */
        private void deleteOlderFiles(File folder) {
            File[] others = folder.listFiles((dir, name) ->
                name.endsWith(SUFFIX) && !name.equals(logFile.getName()));
            if (others == null) {
                return;
            }
            Arrays.sort(others); // the names begin with the date and time
            for (int i = 0; i <= others.length - MAX_FILES; i++) {
                delete(others[i]);
            }
        }

        /** Deletes every discovery log file, and the folder. */
        static void deleteAll(Context context) {
            File external = context.getExternalFilesDir(null);
            if (external == null) {
                return; // storage not there now; the next start of the app tries again
            }
            File folder = new File(external, FOLDER);
            File[] files = folder.listFiles((dir, name) -> name.endsWith(SUFFIX));
            if (files == null) {
                return;
            }
            for (File file : files) {
                delete(file);
            }
            // Neither goes while something else is in it.
            if (folder.delete()) {
                folder.getParentFile().delete();
            }
        }

        private static void delete(File file) {
            if (!file.delete()) {
                Log.w(TAG, "Could not delete discovery log " + file.getName());
            }
        }

        File getLogFile() {
            return logFile;
        }

        void writeEvent(DiscoveryEvent event) throws IOException {
            synchronized (lock) {
                try {
                    writer.write(event.toJsonLine());
                    writer.write('\n');
                    writer.flush();
                } catch (JSONException ex) {
                    throw new IOException("Failed to encode discovery event", ex);
                }
            }
        }

        @Override
        public void close() throws IOException {
            synchronized (lock) {
                writer.close();
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════════
    // SINGLETON & INSTANCE FIELDS
    // ═══════════════════════════════════════════════════════════════════════════════

    private static DiscoveryManager instance;

    private final Object executorLock = new Object();
    private ExecutorService executor = createExecutor();

    private final Set<Integer> discoveredAddresses = Collections.synchronizedSet(new HashSet<>());
    private final ConcurrentHashMap<Integer, JSONObject> ecuSnapshots = new ConcurrentHashMap<>();

    /** Engine status and ECU address events from the active link. */
    private final ObdLink.Listener linkListener = new ObdLink.Listener() {
        @Override
        public void onStatus(String status) {
            recordStatus(status);
        }

        @Override
        public void onEcuAddresses(Set<Integer> addresses) {
            recordEcuAddressSnapshot(addresses);
        }
    };

    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private final AtomicBoolean sessionActive = new AtomicBoolean(false);

    /** Whether sessions are written to files. Tests change it. */
    boolean writesFiles = BuildConfig.DEBUG;

    private Context appContext;
    private String sessionId;
    private DiscoveryLogWriter logWriter;
    private long sessionStartMs;
    private String adapterName;

    private DiscoveryManager() {
        // Singleton
    }

    public static synchronized DiscoveryManager getInstance() {
        if (instance == null) {
            instance = new DiscoveryManager();
        }
        return instance;
    }

    // ═══════════════════════════════════════════════════════════════════════════════
    // PUBLIC API
    // ═══════════════════════════════════════════════════════════════════════════════

    /**
     * Deletes the files that earlier versions left behind, in a build that writes none. They hold
     * full VINs. Once they are gone there is no folder and this does nothing.
     */
    public static void deleteLeftoverLogs(Context context) {
        if (!BuildConfig.DEBUG) {
            new Thread(() -> DiscoveryLogWriter.deleteAll(context), "discovery-log-cleanup").start();
        }
    }

    public void initialize(Context context) {
        if (initialized.get()) {
            return;
        }
        initialize(context, VehicleManager.getInstance(context.getApplicationContext()));
    }

    /** With the vehicle manager given, so that a test needs no VIN database. */
    void initialize(Context context, VehicleManager vehicles) {
        appContext = context.getApplicationContext();
        vehicles.addListener(this);
        initialized.set(true);
    }

    public void startSession(@Nullable String adapterFriendlyName) {
        if (!initialized.get()) {
            throw new IllegalStateException("DiscoveryManager not initialized");
        }

        // End any prior session cleanly before starting anew
        endSession("Session restarted");

        sessionId = generateSessionId();
        sessionStartMs = System.currentTimeMillis();
        adapterName = adapterFriendlyName;
        discoveredAddresses.clear();
        ecuSnapshots.clear();

        if (writesFiles) {
            try {
                logWriter = new DiscoveryLogWriter(appContext, sessionId);
            } catch (IOException ioException) {
                Log.e(TAG, "Unable to open discovery log file", ioException);
                sessionId = null;
                return;
            }
        }

        sessionActive.set(true);

        recordEvent(DiscoveryEventType.SESSION_START, "Discovery session started", null, buildSessionMeta());
        recordCapabilities();

        // Listen for ECU address/property changes and logical ECU updates
        LinkService.get().addListener(linkListener);
        EcuManager.getInstance().addListener(this);
    }

    public void updateAdapterName(@Nullable String name) {
        adapterName = name;
        if (!sessionActive.get() || TextUtils.isEmpty(name)) {
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("adapterName", name);
            recordEvent(DiscoveryEventType.CAPABILITY, "Adapter identified", null, data);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to encode adapter name", e);
        }
    }

    public void recordEcuAddressSnapshot(Set<Integer> addresses) {
        if (!sessionActive.get() || addresses == null) {
            return;
        }
        for (Integer address : addresses) {
            if (address == null) {
                continue;
            }
            if (discoveredAddresses.add(address)) {
                try {
                    JSONObject data = new JSONObject();
                    data.put("source", "elm-prop");
                    recordEvent(DiscoveryEventType.PASSIVE_ADDRESS,
                        "Detected ECU address", address, data);
                } catch (JSONException e) {
                    Log.w(TAG, "Failed to encode passive address", e);
                }
            }
        }
    }

    public void endSession(@Nullable String reason) {
        if (!sessionActive.get()) {
            return;
        }

        LinkService.get().removeListener(linkListener);
        EcuManager.getInstance().removeListener(this);

        long elapsed = System.currentTimeMillis() - sessionStartMs;
        try {
            JSONObject summary = new JSONObject();
            summary.put("elapsedMs", elapsed);
            summary.put("adapterName", adapterName == null ? "unknown" : adapterName);
            summary.put("ecuCount", discoveredAddresses.size());

            JSONArray addressArray = new JSONArray();
            for (Integer addr : discoveredAddresses) {
                addressArray.put(String.format(Locale.US, "0x%X", addr));
            }
            summary.put("addresses", addressArray);
            recordEvent(DiscoveryEventType.SESSION_END,
                reason == null ? "Discovery session ended" : reason,
                null,
                summary);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to encode discovery summary", e);
        }

        sessionActive.set(false);

        if (logWriter != null) {
            try {
                logWriter.close();
            } catch (IOException e) {
                Log.w(TAG, "Failed closing discovery log", e);
            }
        }
        logWriter = null;
        sessionId = null;
        discoveredAddresses.clear();
        ecuSnapshots.clear();
    }

    public void shutdown() {
        endSession("Discovery manager shutdown");
        VehicleManager.getInstance().removeListener(this);
        synchronized (executorLock) {
            if (executor != null && !executor.isShutdown()) {
                executor.shutdownNow();
            }
            executor = null;
        }
        initialized.set(false);
    }

    public boolean isSessionActive() {
        return sessionActive.get();
    }

    public String getActiveSessionId() {
        return sessionId;
    }

    public String getAdapterName() {
        return adapterName;
    }

    public JSONObject getDiscoverySummary() {
        JSONObject summary = new JSONObject();
        try {
            summary.put("sessionId", sessionId);
            summary.put("adapterName", adapterName);
            summary.put("ecuCount", discoveredAddresses.size());
            JSONArray addresses = new JSONArray();
            for (Integer addr : discoveredAddresses) {
                addresses.put(String.format(Locale.US, "0x%X", addr));
            }
            summary.put("addresses", addresses);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to build discovery summary", e);
        }
        return summary;
    }

    public Set<Integer> getDiscoveredAddressesSnapshot() {
        return new HashSet<>(discoveredAddresses);
    }

    public JSONObject getEcuSnapshot(int address) {
        JSONObject snapshot = ecuSnapshots.get(address);
        if (snapshot == null) {
            return null;
        }
        try {
            return new JSONObject(snapshot.toString());
        } catch (JSONException e) {
            return null;
        }
    }

    public JSONObject getAllEcuSnapshots() {
        JSONObject root = new JSONObject();
        for (Integer address : ecuSnapshots.keySet()) {
            JSONObject snapshot = ecuSnapshots.get(address);
            if (snapshot == null) {
                continue;
            }
            try {
                root.put(String.format(Locale.US, "0x%X", address), new JSONObject(snapshot.toString()));
            } catch (JSONException e) {
                Log.w(TAG, "Failed to clone ECU snapshot", e);
            }
        }
        return root;
    }

    // ═══════════════════════════════════════════════════════════════════════════════
    // PRIVATE HELPERS
    // ═══════════════════════════════════════════════════════════════════════════════

    private void recordCapabilities() {
        if (!sessionActive.get()) {
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("connectionType", LinkService.get().medium().name());
            if (!TextUtils.isEmpty(adapterName)) {
                data.put("adapterName", adapterName);
            }
            data.put("device", Build.MANUFACTURER + " " + Build.MODEL);
            data.put("android", Build.VERSION.RELEASE);
            recordEvent(DiscoveryEventType.CAPABILITY, "Adapter capabilities captured", null, data);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to encode capability payload", e);
        }
    }

    private JSONObject buildSessionMeta() {
        JSONObject meta = new JSONObject();
        try {
            meta.put("startedAt", sessionStartMs);
            meta.put("sessionId", sessionId);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to encode session metadata", e);
        }
        return meta;
    }

    /** Records an engine status change (the engine's state name) as a discovery event. */
    private void recordStatus(String status) {
        if (!sessionActive.get()) {
            return;
        }
        try {
            JSONObject payload = new JSONObject();
            payload.put("status", status);
            recordEvent(DiscoveryEventType.STATUS,
                "Adapter status changed", null, payload);
        } catch (JSONException jsonException) {
            Log.w(TAG, "Failed to encode status change", jsonException);
        }
    }

    private void recordEvent(DiscoveryEventType type,
                             String message,
                             @Nullable Integer ecuAddress,
                             @Nullable JSONObject payload) {
        if (!sessionActive.get() || sessionId == null) {
            return;
        }
        DiscoveryEvent event = new DiscoveryEvent(sessionId, type, message, ecuAddress, payload);
        // Capture logWriter reference to avoid race condition with endSession()
        final DiscoveryLogWriter writer = logWriter;
        if (writer != null) {
            ensureExecutor().execute(() -> {
                try {
                    writer.writeEvent(event);
                } catch (IOException e) {
                    Log.e(TAG, "Failed to persist discovery event", e);
                }
            });
        }
        Log.i(TAG, event.toLogcatString());
    }

    private ExecutorService ensureExecutor() {
        synchronized (executorLock) {
            if (executor == null || executor.isShutdown() || executor.isTerminated()) {
                executor = createExecutor();
            }
            return executor;
        }
    }

    private ExecutorService createExecutor() {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "discovery-log-writer");
            t.setDaemon(true);
            return t;
        });
    }

    private static String generateSessionId() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        sdf.setTimeZone(TimeZone.getDefault());
        return sdf.format(new Date()) + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    // ═══════════════════════════════════════════════════════════════════════════════
    // EcuManagerListener callbacks
    // ═══════════════════════════════════════════════════════════════════════════════

    @Override
    public void onEcuDiscovered(EcuInfo ecu) {
        if (!sessionActive.get()) {
            return;
        }
        discoveredAddresses.add(ecu.getAddress());
        JSONObject snapshot = buildEcuSnapshot(ecu);
        ecuSnapshots.put(ecu.getAddress(), snapshot);
        recordEvent(DiscoveryEventType.ECU_DISCOVERED,
            "ECU discovered", ecu.getAddress(), snapshot);
    }

    @Override
    public void onEcuUpdated(EcuInfo ecu) {
        if (!sessionActive.get()) {
            return;
        }
        discoveredAddresses.add(ecu.getAddress());
        JSONObject snapshot = buildEcuSnapshot(ecu);
        ecuSnapshots.put(ecu.getAddress(), snapshot);
        recordEvent(DiscoveryEventType.ECU_UPDATED,
            "ECU updated", ecu.getAddress(), snapshot);
    }

    private JSONObject buildEcuSnapshot(EcuInfo ecu) {
        JSONObject json = new JSONObject();
        try {
            json.put("address", String.format(Locale.US, "0x%X", ecu.getAddress()));
            json.put("displayName", ecu.getDisplayName());
            json.put("type", ecu.getEcuType());
            if (ecu.getCalibrationId() != null) {
                json.put("calibrationId", ecu.getCalibrationId());
            }
            if (ecu.getCalibrationId2() != null) {
                json.put("calibrationId2", ecu.getCalibrationId2());
            }
            if (ecu.getCalibrationVerification() != null) {
                json.put("cvn", ecu.getCalibrationVerification());
            }
            json.put("responses", ecu.getResponseCount());
        } catch (JSONException e) {
            Log.w(TAG, "Failed to build ECU snapshot", e);
        }
        return json;
    }

    // ═══════════════════════════════════════════════════════════════════════════════
    // VehicleChangeListener callbacks
    // ═══════════════════════════════════════════════════════════════════════════════

    @Override
    public void onVINChanged(String vin) {
        if (!sessionActive.get()) {
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("vin", VinMask.mask(vin));
            recordEvent(DiscoveryEventType.VEHICLE_ID, "VIN detected", null, data);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to encode VIN event", e);
        }
    }

    @Override
    public void onVehicleDecoded(com.obddroid.utils.VehicleData vehicleData) {
        if (!sessionActive.get()) {
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("make", vehicleData.getMake());
            data.put("model", vehicleData.getModel());
            data.put("year", vehicleData.getModelYear());
            data.put("bodyClass", vehicleData.bodyClass);
            recordEvent(DiscoveryEventType.VEHICLE_ID, "Vehicle decoded", null, data);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to encode vehicle decode", e);
        }
    }

    @Override
    public void onVehicleDisconnected() {
        // no-op
    }

    @Override
    public void onECUConnectionChanged(VehicleStatus state) {
        // handled via property listener already
    }

    @Override
    public void onVINRetrievalFailed() {
        if (!sessionActive.get()) {
            return;
        }
        recordEvent(DiscoveryEventType.VEHICLE_ID,
            "VIN retrieval failed", null, null);
    }

    @Override
    public void onDecodingStarted() {
        // no-op
    }

    @Override
    public void onDecodingError(String error) {
        if (!sessionActive.get()) {
            return;
        }
        if (VehicleManager.getInstance().isVinNotGiven()) {
            recordEvent(DiscoveryEventType.VEHICLE_ID, "The vehicle gave no VIN", null, null);
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("error", error);
            recordEvent(DiscoveryEventType.ERROR,
                "VIN decode error", null, data);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to encode decode error", e);
        }
    }
}
