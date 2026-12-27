package com.obddroid.ui.settings;

import com.obddroid.connection.LiveSelection;
import com.obddroid.connection.LiveValues;
import com.obddroid.recording.CsvFormat;
import com.obddroid.services.telemetry.RemoteTelemetryManager;
import com.obddroid.ui.model.UiPreferences;
import com.obddroid.utils.OnlineVinDecoding;

/**
 * The preference keys of the settings screen (docs/ui-spec.md 3.2).
 *
 * <p>Keys that OBD-Droid's own code or protocol-spec section 11 fixes are kept as they are. The
 * keys marked "new" are this screen's own; obd-7ba.9 moves saved values to them (ui-spec open
 * question 3). A key that another screen reads is named once, in {@link UiPreferences}, and
 * referred to here.
 */
public final class SettingKeys {

    private SettingKeys() {
    }

    /** The note that secrets are weakly protected; nothing is stored under it. New. */
    public static final String WEAK_SECRETS = "appset_weak_secrets";

    // General
    public static final String MEASURE_SYSTEM = LiveValues.PREF_MEASURE_SYSTEM;
    /** New: hide the system bars on every screen (ui-spec 2.8). */
    public static final String IMMERSIVE_MODE = UiPreferences.KEY_IMMERSIVE;
    /** Whether a VIN may go to NHTSA; {@link OnlineVinDecoding} asks it before every request. */
    public static final String DECODE_VIN_ONLINE = OnlineVinDecoding.KEY;

    // Connection
    public static final String AUTO_RECONNECT_ON_STARTUP = UiPreferences.KEY_AUTO_RECONNECT;

    // Remote telemetry
    public static final String REMOTE_HOST = RemoteTelemetryManager.PREF_HOST;
    public static final String REMOTE_PORT = RemoteTelemetryManager.PREF_PORT;
    public static final String REMOTE_PREFIX = RemoteTelemetryManager.PREF_PREFIX;
    public static final String REMOTE_USERNAME = RemoteTelemetryManager.PREF_USERNAME;
    /** Kept in {@code SecurePreferences} under this key, never in the default preferences. */
    public static final String REMOTE_PASSWORD = RemoteTelemetryManager.PREF_PASSWORD;
    /** The status entry; it stores nothing and reads the three {@code _last_status_} keys. */
    public static final String REMOTE_STATUS = RemoteTelemetryManager.PREF_STATUS;
    public static final String REMOTE_LAST_STATUS_CODE = RemoteTelemetryManager.PREF_LAST_STATUS_CODE;
    public static final String REMOTE_LAST_STATUS_MESSAGE = RemoteTelemetryManager.PREF_LAST_STATUS_MESSAGE;
    public static final String REMOTE_LAST_STATUS_TIME = RemoteTelemetryManager.PREF_LAST_STATUS_TIME;
    public static final String REMOTE_CLIENT_ID = RemoteTelemetryManager.PREF_CLIENT_ID;
    public static final String REMOTE_QOS = RemoteTelemetryManager.PREF_QOS;
    public static final String REMOTE_UPDATE_PERIOD = RemoteTelemetryManager.PREF_UPDATE_PERIOD;
    public static final String REMOTE_RETAIN = RemoteTelemetryManager.PREF_RETAIN;
    public static final String REMOTE_SELECTED_ITEMS = RemoteTelemetryManager.PREF_SELECTED_ITEMS;

    // CSV export (keys from the R6a export code)
    public static final String CSV_FIELD_SEPARATOR = CsvFormat.KEY_FIELD_SEPARATOR;
    public static final String CSV_LINE_SEPARATOR = CsvFormat.KEY_LINE_SEPARATOR;
    public static final String CSV_QUOTE_TEXT = CsvFormat.KEY_QUOTE_TEXT;
    public static final String CSV_SHARE_AFTER_EXPORT = CsvFormat.KEY_SHARE_AFTER_EXPORT;

    // CoPilot
    public static final String COPILOT_ENABLED = "copilot_enabled";
    /** Opens the conversation list; stores nothing. */
    public static final String COPILOT_HISTORY = "appset_copilot_history";
    /** Deletes all conversations after asking; stores nothing. */
    public static final String COPILOT_DELETE_ALL = "appset_copilot_delete_all";
    public static final String COPILOT_TTS_ENABLED = "copilot_tts_enabled";
    /** New: the voice of spoken replies. */
    public static final String COPILOT_VOICE = "copilot_voice";
    public static final String COPILOT_TTS_AUTO_PLAY = "copilot_tts_auto_play";

    // Adapter (protocol-spec section 11)
    public static final String DATA_ITEMS = LiveSelection.PREF_KEY;
    public static final String ELM_CUSTOM_INIT_CMDS = "elm_custom_init_cmds";
    public static final String ADAPTIVE_TIMING_MODE = "adaptive_timing_mode";
    public static final String ELM_RESET_ON_NRC = "elm_reset_on_nrc";
    /** Failures in a row before a value stops being polled (protocol-spec 5.2). */
    public static final String SUSPEND_AFTER_FAILURES = "data_disable_max";
    public static final String ELM_CMD_DISABLE = "elm_cmd_disable";

    // AI
    /** Kept in {@code SecurePreferences} under this key, never in the default preferences. */
    public static final String OPENAI_API_KEY = "openai_api_key";
    /**
     * Attach scan reports to CoPilot conversations. CoPilotConsent.allowsScanUpload reads it, and the
     * legacy settings.xml switch writes the same key (obd-8xg).
     */
    public static final String AI_ATTACH_SCAN_REPORTS = "ai_attach_scan_reports";
    /** Opens the page that explains how to get a key; stores nothing. */
    public static final String AI_API_KEY_HELP = "appset_ai_api_key_help";
    /** Static privacy text; stores nothing. */
    public static final String AI_PRIVACY = "appset_ai_privacy";

    // Debugging
    /** New: a {@link java.util.logging.Level} name. */
    public static final String LOGGING_LEVEL = UiPreferences.KEY_LOG_LEVEL;
}
