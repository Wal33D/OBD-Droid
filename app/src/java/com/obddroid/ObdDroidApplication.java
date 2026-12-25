package com.obddroid;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.obddroid.connection.LinkService;
import com.obddroid.custompid.CustomPidLoader;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.activities.SettingsActivity;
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
        VehicleManager.getInstance().followAdapter(LinkService.get());
        // The custom PIDs belong in the value store whichever screen opens first.
        CustomPidLoader.getInstance(this).reload();
        registerActivityLifecycleCallbacks(new SettingsCallbacks());
    }

    /**
     * Has the custom PIDs loaded before Settings lists the values: waits for a load that has not
     * finished, and tries one that failed again. Live Data does this itself.
     */
    private static final class SettingsCallbacks implements ActivityLifecycleCallbacks {
        private static void ensureLoaded(Activity activity) {
            if (activity instanceof SettingsActivity) {
                CustomPidLoader.getInstance(activity).ensureLoaded();
            }
        }

        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
            ensureLoaded(activity);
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
