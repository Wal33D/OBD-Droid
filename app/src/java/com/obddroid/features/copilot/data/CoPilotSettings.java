package com.obddroid.features.copilot.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import com.obddroid.ui.settings.SettingDefinition;
import com.obddroid.ui.settings.SettingKeys;
import com.obddroid.ui.settings.SettingsCatalog;

final class CoPilotSettings {

    private static final String PREF_COPILOT_ENABLED = "copilot_enabled";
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

    /** The voice chosen for spoken replies. */
    static String voice(Context context) {
        return voiceOrDefault(prefs(context).getString(SettingKeys.COPILOT_VOICE, null));
    }

    /** The stored voice if the settings screen offers it, otherwise that screen's default voice. */
    static String voiceOrDefault(String stored) {
        SettingDefinition setting = SettingsCatalog.find(SettingKeys.COPILOT_VOICE);
        return setting.choiceValues().contains(stored) ? stored : (String) setting.defaultValue();
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }
}
