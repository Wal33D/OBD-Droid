package com.obddroid.features.copilot;

import android.app.Activity;

import com.obddroid.BuildConfig;

/**
 * Whether this build contains CoPilot at all.
 * <p>
 * CoPilot runs on the OpenAI Assistants API, which OpenAI is retiring, so the 1.0 release is built
 * without it (review P-3, obd-jln.7). The flag is {@code COPILOT_FEATURE} in app/build.gradle: on in
 * debug builds, off in release, and {@code -PCOPILOT_FEATURE=true|false} overrides both.
 * <p>
 * With it off, every way into CoPilot is hidden: the dashboard card, Ask CoPilot in the scan menu and in
 * the fault code options, the CoPilot and AI settings, and the automatic scan upload to OpenAI. The
 * user's own {@code copilot_enabled} setting only matters when the build has CoPilot.
 */
public final class CoPilotFeature {

    private CoPilotFeature() {
        // static only
    }

    /** True when this build ships CoPilot. */
    public static boolean isBuilt() {
        return BuildConfig.COPILOT_FEATURE;
    }

    /**
     * Closes a CoPilot screen that was reached in a build without CoPilot (an old shortcut or a stale
     * intent). Call at the top of onCreate, after super.onCreate; returns true when the caller must return.
     */
    public static boolean finishIfNotBuilt(Activity activity) {
        if (isBuilt()) {
            return false;
        }
        activity.finish();
        return true;
    }
}
