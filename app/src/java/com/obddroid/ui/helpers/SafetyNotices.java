package com.obddroid.ui.helpers;

import android.app.Activity;
import android.content.SharedPreferences;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;

import com.obddroid.R;

/**
 * The two safety notices (review P-13): the first-run notice that diagnostic and repair information may
 * be wrong and that the app must not be operated while driving, and the Track Mode notice that lap timing
 * is for closed courses only. Each is shown until the user acknowledges it, and again when its version
 * goes up, so a change of wording that people must read is a matter of bumping the version.
 */
public final class SafetyNotices {

    /** Preference holding the version of the diagnostics notice the user acknowledged (0: none). */
    public static final String PREF_DIAGNOSTICS = "safety_notice_diagnostics_version";
    /** Preference holding the version of the Track Mode notice the user acknowledged (0: none). */
    public static final String PREF_TRACK_MODE = "safety_notice_track_mode_version";

    /** Current version of the diagnostics notice text. */
    public static final int DIAGNOSTICS_VERSION = 1;
    /** Current version of the Track Mode notice text. */
    public static final int TRACK_MODE_VERSION = 1;

    private SafetyNotices() {
    }

    /** Whether a notice must be shown, given the version acknowledged and the current one. */
    public static boolean needed(int acknowledgedVersion, int currentVersion) {
        return acknowledgedVersion < currentVersion;
    }

    /**
     * Show the diagnostics notice if the user has not acknowledged the current version. The dialog
     * cannot be dismissed without acknowledging it.
     */
    public static void showDiagnosticsNoticeIfNeeded(Activity activity) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        if (!needed(prefs.getInt(PREF_DIAGNOSTICS, 0), DIAGNOSTICS_VERSION)) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setIcon(android.R.drawable.ic_dialog_alert)
                .setTitle(R.string.safety_notice_title)
                .setMessage(R.string.safety_notice_message)
                .setCancelable(false)
                .setPositiveButton(R.string.safety_notice_ack, (dialog, which) ->
                        prefs.edit().putInt(PREF_DIAGNOSTICS, DIAGNOSTICS_VERSION).apply())
                .show();
    }

    /**
     * Show the Track Mode notice if the user has not acknowledged the current version, then run
     * {@code onAccepted}. If the user leaves instead, the activity is finished and nothing runs.
     */
    public static void showTrackModeNoticeIfNeeded(Activity activity, Runnable onAccepted) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        if (!needed(prefs.getInt(PREF_TRACK_MODE, 0), TRACK_MODE_VERSION)) {
            onAccepted.run();
            return;
        }
        new AlertDialog.Builder(activity)
                .setIcon(android.R.drawable.ic_dialog_alert)
                .setTitle(R.string.track_mode_notice_title)
                .setMessage(R.string.track_mode_notice_message)
                .setCancelable(false)
                .setPositiveButton(R.string.track_mode_notice_ack, (dialog, which) -> {
                    prefs.edit().putInt(PREF_TRACK_MODE, TRACK_MODE_VERSION).apply();
                    onAccepted.run();
                })
                .setNegativeButton(R.string.track_mode_notice_leave, (dialog, which) -> activity.finish())
                .show();
    }
}
