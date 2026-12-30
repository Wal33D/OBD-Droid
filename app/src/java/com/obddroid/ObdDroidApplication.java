package com.obddroid;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import com.obddroid.connection.LinkService;
import com.obddroid.custompid.CustomPidLoader;
import com.obddroid.ecu.DTCDatabaseCodeList;
import com.obddroid.ecu.DtcDescriptions;
import com.obddroid.legacybridge.LinkSettings;
import com.obddroid.services.CutOffRecording;
import com.obddroid.services.VehicleManager;
import com.obddroid.services.discovery.DiscoveryManager;
import com.obddroid.ui.activities.SettingsActivity;
import com.obddroid.ui.settings.AppSettingsActivity;
import com.obddroid.utils.DatabaseUpdateManager;
import com.obddroid.utils.EdgeToEdgeInsets;

/**
 * Application entry point. Holds process-wide setup that every activity needs.
 */
public class ObdDroidApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // targetSdk 35+ draws every activity edge to edge on Android 15+; keep content clear of the bars.
        EdgeToEdgeInsets.install(this);
        // The adapter connection lives here, not in an activity.
        LinkService.get().init(this);
        // First of the link's listeners, so a new connection forgets the last vehicle before a screen hears of it.
        // With a context, so it has a VIN decoder whichever screen opens first. The VIN database is copied on a
        // thread of the decoder.
        VehicleManager.getInstance(this).followAdapter(LinkService.get());
        DiscoveryManager.getInstance().initialize(this);
        DtcDescriptions.install(new DTCDatabaseCodeList(this));
        updateVinDatabase();
        // The custom PIDs belong in the value store whichever screen opens first.
        CustomPidLoader.getInstance(this).reload();
        DiscoveryManager.deleteLeftoverLogs(this);
        registerActivityLifecycleCallbacks(new ScreenCallbacks());
    }

    /** Looks for a newer VIN database, on a thread of its own that ends with the check. */
    private void updateVinDatabase() {
        DatabaseUpdateManager updates = new DatabaseUpdateManager(this);
        updates.checkForUpdates(new DatabaseUpdateManager.UpdateCallback() {
            @Override
            public void onUpdateStarted() {
            }

            @Override
            public void onUpdateProgress(int bytesDownloaded, int totalBytes) {
            }

            @Override
            public void onUpdateSuccess(String newVersion) {
                VehicleManager.getInstance().reloadVinDatabase();
            }

            @Override
            public void onUpdateFailed(String error) {
                // The update manager has logged it and tries again another day
            }

            @Override
            public void onUpdateNotNeeded() {
            }
        });
        updates.shutdown();
    }

    /**
     * Carries choices saved by the old settings screen over before the new one shows them. Not
     * done for any other screen: the old settings screen, while it is the one in use, knows only
     * its own names.
     */
    static void carryOverSettings(Class<? extends Activity> screen, SharedPreferences prefs) {
        if (AppSettingsActivity.class.isAssignableFrom(screen)) {
            LinkSettings.carryOverTiming(prefs);
        }
    }

    /**
     * Has the custom PIDs loaded before Settings lists the values: waits for a load that has not
     * finished, and tries one that failed again. Live Data does this itself. Also carries old
     * choices over before the new settings screen reads them. The first screen says if a recording
     * was cut off. Package-private for tests.
     */
    static final class ScreenCallbacks implements ActivityLifecycleCallbacks {
        private static void ensureLoaded(Activity activity) {
            if (activity instanceof SettingsActivity) {
                CustomPidLoader.getInstance(activity).ensureLoaded();
            }
        }

        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
            carryOverSettings(activity.getClass(), PreferenceManager.getDefaultSharedPreferences(activity));
            ensureLoaded(activity);
            CutOffRecording.get(activity).tellOnce(activity);
        }

        @Override
        public void onActivityStarted(@NonNull Activity activity) {
        }

        @Override
        public void onActivityResumed(@NonNull Activity activity) {
            ensureLoaded(activity);
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
        }

        @Override
        public void onActivityStopped(@NonNull Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
        }

        @Override
        public void onActivityDestroyed(@NonNull Activity activity) {
        }
    }
}
