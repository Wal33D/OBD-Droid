package com.obddroid.features.copilot.data;

import com.obddroid.utils.VinMask;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.obddroid.scan.ScanResultsManager;

/**
 * Manages persistent storage of CoPilot conversations (one per vehicle).
 * Conversations are keyed by VIN (or session ID) to enable conversation resumption.
 * The "thread" names are kept from the Assistants API: the stored value is now an
 * OpenAI conversation ID (conv_...). A thread_... ID saved before the port can no
 * longer be read; it is replaced on next use and dropped locally on delete.
 *
 * Storage Strategy:
 * - SharedPreferences for conversation_id → VIN/session mapping
 * - Thread metadata stored locally for offline access
 * - Automatic cleanup of old/stale threads
 */
public class AgentThreadManager {

    private static final String TAG = "AgentThreadManager";
    private static final String PREFS_NAME = "agent_threads";
    /** Saved by the Assistants API version; there is no assistant any more. */
    private static final String KEY_LEGACY_ASSISTANT_ID = "assistant_id";
    private static final String KEY_THREAD_PREFIX = "thread_";
    private static final String KEY_METADATA_PREFIX = "metadata_";
    /** JSON array of the OpenAI file ids sent in a vehicle's conversation, deleted with it. */
    private static final String KEY_FILES_PREFIX = "files_";

    private final Context appContext;
    private final SharedPreferences prefs;
    private final AgentApiClient apiClient;

    public AgentThreadManager(Context context) {
        this(context, new AgentApiClient(context.getApplicationContext()));
    }

    AgentThreadManager(Context context, AgentApiClient apiClient) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.apiClient = apiClient;
        if (prefs.contains(KEY_LEGACY_ASSISTANT_ID)) {
            prefs.edit().remove(KEY_LEGACY_ASSISTANT_ID).apply();
        }
    }

    /**
     * Get or create a conversation for the specified vehicle/session.
     * Returns the existing conversation if available, otherwise creates one.
     *
     * @param vin Vehicle Identification Number (or session ID)
     * @param metadata Vehicle metadata (make, model, year, etc.)
     * @return Conversation ID
     */
    public String getOrCreateThread(String vin, JSONObject metadata) throws Exception {
        if (vin == null || vin.isEmpty()) {
            throw new IllegalArgumentException("VIN cannot be null or empty");
        }

        // Check if thread already exists for this VIN
        String existingThreadId = getThreadIdForVin(vin);
        if (existingThreadId != null && !AgentApiClient.Conversation.isConversationId(existingThreadId)) {
            Log.i(TAG, "Replacing retired Assistants thread " + existingThreadId + " for VIN " + VinMask.mask(vin));
        } else if (existingThreadId != null) {
            try {
                // Verify the conversation still exists on the server
                apiClient.retrieveConversation(existingThreadId);
                Log.i(TAG, "Resuming existing thread " + existingThreadId + " for VIN " + VinMask.mask(vin));
                return existingThreadId;
            } catch (Exception e) {
                Log.w(TAG, "Existing thread " + existingThreadId + " not found, creating new", e);
                // Fall through to create new thread
            }
        }

        AgentApiClient.Conversation conversation = apiClient.createConversation(metadata);
        saveThreadMapping(vin, conversation.id, metadata);

        Log.i(TAG, "Created new conversation " + conversation.id + " for VIN " + VinMask.mask(vin));
        return conversation.id;
    }

    /**
     * Get thread ID for a specific VIN (if exists).
     */
    public String getThreadIdForVin(String vin) {
        return prefs.getString(KEY_THREAD_PREFIX + vin, null);
    }

    /**
     * Get stored metadata for a thread.
     */
    public JSONObject getThreadMetadata(String vin) {
        String metadataJson = prefs.getString(KEY_METADATA_PREFIX + vin, null);
        if (metadataJson != null) {
            try {
                return new JSONObject(metadataJson);
            } catch (JSONException e) {
                Log.w(TAG, "Failed to parse metadata for VIN " + VinMask.mask(vin), e);
            }
        }
        return null;
    }

    /**
     * Record a file sent in a vehicle's conversation, so deleting the conversation deletes it too.
     */
    public synchronized void recordFile(String vin, String fileId) {
        String key = KEY_FILES_PREFIX + vin;
        prefs.edit().putString(key, addFileId(prefs.getString(key, null), fileId)).apply();
    }

    /**
     * Delete a conversation and the scan files sent in it, both from OpenAI and locally.
     * A retired Assistants thread cannot be reached any more, so it is only removed locally.
     *
     * @throws Exception if the conversation or a file could not be deleted; what could not be
     *     deleted stays recorded, so deleting again retries it
     */
    public void deleteThread(String vin) throws Exception {
        String threadId = getThreadIdForVin(vin);
        if (threadId != null) {
            if (AgentApiClient.Conversation.isConversationId(threadId)) {
                apiClient.deleteConversation(threadId);
            }

            // Remove from local storage
            SharedPreferences.Editor editor = prefs.edit();
            editor.remove(KEY_THREAD_PREFIX + vin);
            editor.remove(KEY_METADATA_PREFIX + vin);
            editor.apply();

            Log.i(TAG, "Deleted thread " + threadId + " for VIN " + VinMask.mask(vin));
        }
        deleteFiles(vin);
    }

    private synchronized void deleteFiles(String vin) throws Exception {
        String key = KEY_FILES_PREFIX + vin;
        List<String> remaining = new ArrayList<>();
        Exception failure = null;
        for (String fileId : parseFileIds(prefs.getString(key, null))) {
            try {
                deleteUploadedFile(fileId);
            } catch (Exception e) {
                remaining.add(fileId);
                failure = e;
            }
        }
        if (remaining.isEmpty()) {
            prefs.edit().remove(key).apply();
        } else {
            prefs.edit().putString(key, new JSONArray(remaining).toString()).apply();
            throw new Exception("Could not delete " + remaining.size() + " uploaded scan file(s) for VIN "
                + VinMask.mask(vin), failure);
        }
    }

    private void deleteUploadedFile(String fileId) throws Exception {
        apiClient.deleteFile(fileId);
        ScanResultsManager.getInstance(appContext).forgetUploadedFile(fileId);
        Log.i(TAG, "Deleted uploaded file " + fileId);
    }

    /**
     * List all stored thread VINs.
     */
    public Map<String, String> getAllThreadMappings() {
        Map<String, String> mappings = new HashMap<>();
        Map<String, ?> all = prefs.getAll();

        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith(KEY_THREAD_PREFIX)) {
                String vin = key.substring(KEY_THREAD_PREFIX.length());
                String threadId = (String) entry.getValue();
                mappings.put(vin, threadId);
            }
        }

        return mappings;
    }

    /**
     * Delete all conversations and every uploaded scan file, both from OpenAI and locally.
     * Use for "Delete All My Data" privacy feature. Keeps going past failures.
     *
     * @return true if everything was deleted; false if something could not be (it stays
     *     recorded, so deleting again retries it)
     */
    public boolean deleteAllThreads() {
        Set<String> vins = new HashSet<>(getAllThreadMappings().keySet());
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(KEY_FILES_PREFIX)) {
                vins.add(key.substring(KEY_FILES_PREFIX.length()));
            }
        }

        boolean allDeleted = true;
        for (String vin : vins) {
            try {
                deleteThread(vin);
            } catch (Exception e) {
                allDeleted = false;
                Log.e(TAG, "Failed to delete thread for VIN " + VinMask.mask(vin), e);
                // Continue deleting others
            }
        }

        // Scans uploaded by older versions were not recorded against a conversation
        for (String fileId : ScanResultsManager.getInstance(appContext).getUploadedFileIds()) {
            try {
                deleteUploadedFile(fileId);
            } catch (Exception e) {
                allDeleted = false;
                Log.e(TAG, "Failed to delete uploaded file " + fileId, e);
            }
        }

        Log.i(TAG, "Deleted all threads (" + vins.size() + " total), all deleted: " + allDeleted);
        return allDeleted;
    }

    /**
     * Build thread overviews including recent scan history for UI consumption.
     * @return Ordered list suitable for ThreadManager UI.
     */
    public List<ThreadOverview> getThreadOverviews() {
        return getThreadOverviews(3);
    }

    public List<ThreadOverview> getThreadOverviews(int scanHistoryLimit) {
        Map<String, String> mappings = getAllThreadMappings();
        if (mappings.isEmpty()) {
            return new ArrayList<>();
        }

        ScanResultsManager scanResultsManager = ScanResultsManager.getInstance(appContext);
        List<ThreadOverview> overviews = new ArrayList<>(mappings.size());

        for (Map.Entry<String, String> entry : mappings.entrySet()) {
            String vin = entry.getKey();
            String threadId = entry.getValue();
            JSONObject metadata = getThreadMetadata(vin);
            List<ScanResultsManager.ScanSummary> history =
                scanResultsManager.getRecentScanSummariesForVin(vin, Math.max(1, scanHistoryLimit));
            overviews.add(new ThreadOverview(vin, threadId, metadata, history));
        }

        return overviews;
    }

    // ========== PRIVATE HELPERS ==========

    /** The file ids in a stored JSON array; an empty list for null or unreadable JSON. */
    static List<String> parseFileIds(String json) {
        List<String> ids = new ArrayList<>();
        if (json == null || json.isEmpty()) {
            return ids;
        }
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                String id = array.optString(i, "");
                if (!id.isEmpty() && !ids.contains(id)) {
                    ids.add(id);
                }
            }
        } catch (JSONException e) {
            Log.w(TAG, "Unreadable uploaded file list", e);
        }
        return ids;
    }

    /** The stored JSON array with fileId added, once. */
    static String addFileId(String json, String fileId) {
        List<String> ids = parseFileIds(json);
        if (fileId != null && !fileId.isEmpty() && !ids.contains(fileId)) {
            ids.add(fileId);
        }
        return new JSONArray(ids).toString();
    }

    private void saveThreadMapping(String vin, String threadId, JSONObject metadata) {
        SharedPreferences.Editor editor = prefs.edit();
        editor.putString(KEY_THREAD_PREFIX + vin, threadId);

        if (metadata != null) {
            editor.putString(KEY_METADATA_PREFIX + vin, metadata.toString());
        }

        editor.apply();
    }

    /**
     * Container for per-thread diagnostics + scan history.
     * Provides convenience helpers for the upcoming Thread Manager UI.
     */
    public static final class ThreadOverview {
        private static final SimpleDateFormat DATE_FORMAT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

        public final String vin;
        public final String threadId;
        public final JSONObject metadata;
        public final List<ScanResultsManager.ScanSummary> scanHistory;

        ThreadOverview(String vin,
                       String threadId,
                       JSONObject metadata,
                       List<ScanResultsManager.ScanSummary> scanHistory) {
            this.vin = vin;
            this.threadId = threadId;
            this.metadata = metadata;
            this.scanHistory = scanHistory != null ? scanHistory : new ArrayList<>();
        }

        public boolean hasScanHistory() {
            return !scanHistory.isEmpty();
        }

        public ScanResultsManager.ScanSummary latestScan() {
            return hasScanHistory() ? scanHistory.get(0) : null;
        }

        public ScanResultsManager.ScanSummary previousScan() {
            return scanHistory.size() > 1 ? scanHistory.get(1) : null;
        }

        public String latestScanLabel() {
            ScanResultsManager.ScanSummary latest = latestScan();
            if (latest == null) {
                return "No scans yet";
            }
            return formatScanLabel(latest);
        }

        public String buildComparePrompt() {
            ScanResultsManager.ScanSummary latest = latestScan();
            ScanResultsManager.ScanSummary previous = previousScan();
            if (latest == null || previous == null) {
                return null;
            }
            return "Compare scan " + latest.scanId + " from " + formatDate(latest.timestamp) +
                " with scan " + previous.scanId + " from " + formatDate(previous.timestamp) +
                " for VIN " + vin + ". Highlight new or cleared fault codes, monitor state changes, " +
                "and any significant live data differences.";
        }

        private String formatScanLabel(ScanResultsManager.ScanSummary summary) {
            return summary.scanId + " • " + formatDate(summary.timestamp) +
                " • " + (summary.success ? "Success" : "Issues");
        }

        private String formatDate(long timestamp) {
            return DATE_FORMAT.format(new Date(timestamp));
        }
    }
}
