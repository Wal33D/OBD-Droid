package com.obddroid.features.copilot.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.obddroid.features.copilot.CoPilotFeature;

/**
 * Whether the user has agreed to CoPilot sending their data to OpenAI.
 * <p>
 * Agreement is the first-use privacy dialog in CoPilotActivity. A scan report goes to OpenAI only
 * when the build has CoPilot, the user has switched CoPilot on, the dialog was accepted, and the user
 * has not turned off "Attach scan reports to CoPilot" (obd-8xg); and then only with a message the
 * user sends (review P-2, obd-jln.6).
 */
public final class CoPilotConsent {

    private static final String PREFS_PRIVACY = "copilot_privacy";
    private static final String KEY_FIRST_USE_ACK = "copilot_first_use_ack";

    private CoPilotConsent() {
        // static only
    }

    /** True once the user has accepted the CoPilot first-use privacy dialog. */
    public static boolean isAcknowledged(Context context) {
        return prefs(context).getBoolean(KEY_FIRST_USE_ACK, false);
    }

    /** Records that the user accepted the CoPilot first-use privacy dialog. */
    public static void acknowledge(Context context) {
        prefs(context).edit().putBoolean(KEY_FIRST_USE_ACK, true).apply();
    }

    /**
     * True when CoPilot may send anything at all to OpenAI: the build has it, the user has switched it
     * on and has accepted the privacy dialog (obd-nxuk).
     */
    public static boolean allowsSending(Context context) {
        return allowsSending(CoPilotFeature.isBuilt(), CoPilotSettings.isEnabled(context),
            isAcknowledged(context));
    }

    static boolean allowsSending(boolean built, boolean switchedOn, boolean acknowledged) {
        return built && switchedOn && acknowledged;
    }

    /** True when a scan report may be uploaded to OpenAI with the user's next CoPilot message. */
    public static boolean allowsScanUpload(Context context) {
        return allowsScanUpload(CoPilotFeature.isBuilt(), CoPilotSettings.isEnabled(context),
            isAcknowledged(context), CoPilotSettings.attachesScanReports(context));
    }

    static boolean allowsScanUpload(boolean built, boolean switchedOn, boolean acknowledged,
                                    boolean attachScans) {
        return allowsSending(built, switchedOn, acknowledged) && attachScans;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_PRIVACY, Context.MODE_PRIVATE);
    }
}
