package com.obddroid.custompid;

import android.content.Context;
import android.util.Log;

import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.connection.LinkService;
import com.obddroid.link.value.ValueStore;
import com.obddroid.utils.DebugLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Integration layer between the Custom PID system and the value store.
 * Turns custom PIDs into custom values (definitions under service 01 and the reserved PIDs
 * 0xF180-0xF1FF) and hands them to {@link LinkService}, which registers them in the value
 * store and asks the active link to read them.
 *
 * @author Wal33D
 */
public class CustomPidIntegration {
    private static final String TAG = "CustomPidIntegration";
    public static final String ACTION_CUSTOM_PIDS_CHANGED = "com.obddroid.CUSTOM_PIDS_CHANGED";

    /**
     * The first reserved PID for custom values. The phone-sensor values keep the lower half of
     * the reserved range (GPS from 0xF100, other sensors from 0xF120).
     */
    public static final int FIRST_CUSTOM_PID = 0xF180;

    /** How many custom values fit in their part of the reserved PID range. */
    public static final int MAX_CUSTOM_VALUES = ValueStore.RESERVED_PID_LAST - FIRST_CUSTOM_PID + 1;

    private final CustomPidManager pidManager;
    private final List<CustomValue> customValues;
    private int loadedCount;

    /**
     * Create integration instance
     *
     * @param context Android context
     */
    public CustomPidIntegration(Context context) {
        this.pidManager = CustomPidManager.getInstance(context);
        this.customValues = new ArrayList<>();
    }

    /**
     * Load custom PIDs for a specific vehicle
     *
     * @param make Vehicle make (e.g., "Subaru", "BMW")
     * @param model Vehicle model (e.g., "WRX", "M3")
     * @param year Vehicle year
     * @return the custom values made from the matching enabled custom PIDs
     */
    public List<CustomValue> loadCustomPidsForVehicle(String make, String model, int year) {
        List<CustomPid> customPids = pidManager.getPidsForVehicle(make, model, year);

        Log.i(TAG, String.format("Loading %d custom PIDs for %s %s %d",
                customPids.size(), make, model, year));

        List<CustomPid> enabled = new ArrayList<>();
        for (CustomPid customPid : customPids) {
            if (customPid.isEnabled()) {
                enabled.add(customPid);
            }
        }
        return convert(enabled);
    }

    /**
     * Load all enabled custom PIDs regardless of vehicle
     *
     * @return the custom values made from the enabled custom PIDs
     */
    public List<CustomValue> loadAllEnabledPids() {
        List<CustomPid> enabledPids = pidManager.getEnabledPids();
        Log.i(TAG, "Loading " + enabledPids.size() + " enabled custom PIDs");
        return convert(enabledPids);
    }

    private List<CustomValue> convert(List<CustomPid> customPids) {
        customValues.clear();
        customValues.addAll(toCustomValues(customPids));
        return new ArrayList<>(customValues);
    }

    /**
     * Convert custom PIDs to custom values, each under its own reserved PID. Invalid PIDs, and
     * any without a reserved PID, are skipped.
     */
    static List<CustomValue> toCustomValues(List<CustomPid> customPids) {
        List<CustomValue> values = new ArrayList<>();
        for (CustomPid customPid : customPids) {
            if (customPid.getReservedPid() == CustomPid.NO_RESERVED_PID) {
                Log.w(TAG, "No reserved PID for custom PID: " + customPid.getName());
                continue;
            }
            CustomValue value = toCustomValue(customPid, customPid.getReservedPid());
            if (value != null) {
                values.add(value);
                DebugLog.d(TAG, "Loaded custom PID: " + customPid.getName());
            }
        }
        return values;
    }

    /** The custom value under a reserved PID, or null if the custom PID is not valid. */
    static CustomValue toCustomValue(CustomPid customPid, int reservedPid) {
        String reason = CustomPidAdapter.notReadReason(customPid);
        if (reason != null) {
            Log.w(TAG, "Custom PID not read: " + customPid.getName() + ": " + reason);
            return null;
        }
        try {
            return CustomPidAdapter.toCustomValue(customPid, reservedPid);
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to load custom PID: " + customPid.getName(), e);
            return null;
        }
    }

    /**
     * Get the custom values made by the last load
     *
     * @return List of custom values
     */
    public List<CustomValue> getLoadedCustomPids() {
        return new ArrayList<>(customValues);
    }

    /**
     * Reload custom PIDs (useful after database changes)
     *
     * @param make Vehicle make
     * @param model Vehicle model
     * @param year Vehicle year
     * @return Number of PIDs loaded
     */
    public int reloadForVehicle(String make, String model, int year) {
        List<CustomValue> values = loadCustomPidsForVehicle(make, model, year);
        Log.i(TAG, "Reloaded " + values.size() + " custom PIDs");
        return values.size();
    }

    /**
     * Get the custom PID manager
     *
     * @return CustomPidManager instance
     */
    public CustomPidManager getPidManager() {
        return pidManager;
    }

    /**
     * Test evaluation of a custom PID with sample data
     *
     * @param customPid PID to test
     * @param testBytes Test byte values
     * @return Evaluation result string
     */
    public String testCustomPid(CustomPid customPid, int[] testBytes) {
        return pidManager.testFormula(customPid.getFormula(), testBytes);
    }

    /**
     * Check how many custom PIDs are available for a vehicle
     *
     * @param make Vehicle make
     * @param model Vehicle model
     * @param year Vehicle year
     * @return Number of matching PIDs
     */
    public int getAvailableCount(String make, String model, int year) {
        return pidManager.getPidsForVehicle(make, model, year).size();
    }

    /**
     * Get statistics about loaded custom PIDs
     *
     * @return Statistics string
     */
    public String getStatistics() {
        int total = pidManager.getAllPids().size();
        int enabled = pidManager.getEnabledPids().size();
        int loaded = customValues.size();

        return String.format(Locale.getDefault(), "Custom PIDs: %d total, %d enabled, %d loaded",
                total, enabled, loaded);
    }

    /**
     * Hand all enabled custom PIDs to the value store and the active link, so they appear in
     * the Live Data screen without an app restart
     */
    public void loadIntoLiveData() {
        List<CustomValue> values = loadAllEnabledPids();
        LinkService.get().setCustomValues(values);
        loadedCount = values.size();
        Log.i(TAG, "Loaded " + loadedCount + " custom PIDs into live data");
    }

    /**
     * Remove all custom values from the value store and the active link
     */
    public void clearCustomPidsFromLiveData() {
        Log.i(TAG, "Clearing " + loadedCount + " custom PIDs from live data");
        LinkService.get().setCustomValues(new ArrayList<>());
        loadedCount = 0;
        customValues.clear();
    }

    /**
     * Refresh custom PIDs in live data (remove old ones, load new ones)
     * Call this after user adds/edits/deletes custom PIDs
     */
    public void refreshLiveData() {
        Log.i(TAG, "Refreshing custom PIDs in live data");
        loadIntoLiveData();
    }

    /**
     * Get the number of custom PIDs currently loaded in live data
     */
    public int getLoadedCount() {
        return loadedCount;
    }
}
