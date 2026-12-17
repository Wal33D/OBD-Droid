package com.obddroid.features.copilot.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

final class CoPilotSettings {

    private static final String PREF_COPILOT_ENABLED = "copilot_enabled";
    private static final String PREF_WAKE_WORD_ENABLED = "copilot_wake_word";
    /** Both settings screens write this key: SettingKeys.AI_ATTACH_SCAN_REPORTS and legacy settings.xml (obd-8xg). */
    private static final String PREF_ATTACH_SCAN_REPORTS = "ai_attach_scan_reports";

    private CoPilotSettings() {
    }

    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(PREF_COPILOT_ENABLED, false);
    }

    /** The user's "Attach scan reports to CoPilot" switch; on unless they turned it off. */
    static boolean attachesScanReports(Context context) {
        return prefs(context).getBoolean(PREF_ATTACH_SCAN_REPORTS, true);
    }

    static boolean isWakeWordEnabled(Context context) {
        return prefs(context).getBoolean(PREF_WAKE_WORD_ENABLED, false);
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }
}
