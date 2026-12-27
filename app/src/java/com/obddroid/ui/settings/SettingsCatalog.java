package com.obddroid.ui.settings;

import com.obddroid.R;
import com.obddroid.link.LinkOptions;
import com.obddroid.recording.CsvFormat;
import com.obddroid.services.telemetry.RemoteTelemetryManager;
import com.obddroid.ui.settings.SettingDefinition.Choice;
import com.obddroid.ui.settings.SettingDefinition.Kind;
import com.obddroid.ui.settings.SettingDefinition.Section;
import com.obddroid.utils.OnlineVinDecoding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Every entry of the settings screen, in screen order (docs/ui-spec.md 3.2). The screen is
 * built from {@link #forBuild}, so the table tests (UI-SET-01, UI-SET-08) check what the user
 * sees.
 */
public final class SettingsCatalog {

    /**
     * The adapter commands offered in "commands never to send": the stems of the commands the
     * link sends at start-up and during a session (protocol-spec 4.2, 4.5 and section 11). A stem
     * covers the command with any hex parameter, so {@code ATE} covers {@code ATE0}.
     */
    static final String[] ADAPTER_COMMAND_STEMS = {
            "ATE", "ATL", "ATS", "ATH", "ATAT", "ATSP", "ATST", "ATSH", "ATCRA", "ATI", "AT@1",
            "ATRV", "ATDPN"
    };

    /** The voices offered for spoken replies (OpenAI text-to-speech). */
    static final String[] VOICES = {"alloy", "echo", "fable", "onyx", "nova", "shimmer"};

    /** The default voice. */
    static final String DEFAULT_VOICE = "alloy";

    private static final List<SettingDefinition> ALL = Collections.unmodifiableList(build());

    private static final List<SettingDefinition> WITHOUT_COPILOT = Collections.unmodifiableList(withoutCoPilot(ALL));

    /**
     * Shown once, above all other entries, on a phone without a working key store. It is not in
     * {@link #all()}, because no other phone shows it.
     */
    static final SettingDefinition WEAK_SECRETS_NOTE = SettingDefinition.builder(Section.GENERAL,
                    SettingKeys.WEAK_SECRETS, Kind.NOTE, R.string.appset_weak_secrets)
            .description(R.string.appset_weak_secrets_descr).build();

    private SettingsCatalog() {
    }

    /** All entries, in screen order: what a build with CoPilot shows. */
    public static List<SettingDefinition> all() {
        return ALL;
    }

    /**
     * The entries the screen shows, in screen order. A build with CoPilot shows {@link #all()}.
     * A build without it ({@code CoPilotFeature.isBuilt()} is false) leaves out the sections that
     * {@link #needsCoPilot} names, because nothing in such a build reads those settings.
     */
    public static List<SettingDefinition> forBuild(boolean copilotBuilt) {
        return copilotBuilt ? ALL : WITHOUT_COPILOT;
    }

    /** True for a section that only a build with CoPilot shows: CoPilot and AI. */
    public static boolean needsCoPilot(Section section) {
        return section == Section.COPILOT || section == Section.AI;
    }

    private static List<SettingDefinition> withoutCoPilot(List<SettingDefinition> entries) {
        List<SettingDefinition> kept = new ArrayList<>();
        for (SettingDefinition d : entries) {
            if (!needsCoPilot(d.section())) {
                kept.add(d);
            }
        }
        return kept;
    }

    /** The entry with this key, or null. */
    public static SettingDefinition find(String key) {
        for (SettingDefinition d : ALL) {
            if (d.key().equals(key)) {
                return d;
            }
        }
        return null;
    }

    /** The section's title. */
    public static int sectionTitle(Section section) {
        switch (section) {
            case GENERAL:
                return R.string.appset_section_general;
            case CONNECTION:
                return R.string.appset_section_connection;
            case REMOTE_TELEMETRY:
                return R.string.appset_section_remote;
            case CSV_EXPORT:
                return R.string.appset_section_csv;
            case COPILOT:
                return R.string.appset_section_copilot;
            case ADAPTER:
                return R.string.appset_section_adapter;
            case AI:
                return R.string.appset_section_ai;
            case DEBUGGING:
            default:
                return R.string.appset_section_debugging;
        }
    }

    /** A note shown under the section title, or 0. */
    public static int sectionNote(Section section) {
        return section == Section.ADAPTER ? R.string.appset_section_adapter_note : 0;
    }

    private static List<SettingDefinition> build() {
        List<SettingDefinition> l = new ArrayList<>();

        // General
        l.add(SettingDefinition.builder(Section.GENERAL, SettingKeys.MEASURE_SYSTEM, Kind.SINGLE_CHOICE,
                        R.string.appset_measure_system)
                .choice(Choice.of("0", R.string.appset_measure_metric))
                .choice(Choice.of("1", R.string.appset_measure_imperial))
                .defaultValue("0").build());
        l.add(SettingDefinition.builder(Section.GENERAL, SettingKeys.IMMERSIVE_MODE, Kind.SWITCH,
                        R.string.appset_immersive)
                .description(R.string.appset_immersive_descr).defaultValue(false).build());
        l.add(SettingDefinition.builder(Section.GENERAL, SettingKeys.DECODE_VIN_ONLINE, Kind.SWITCH,
                        R.string.appset_decode_vin_online)
                .description(R.string.appset_decode_vin_online_descr)
                .defaultValue(OnlineVinDecoding.DEFAULT).build());

        // Connection
        l.add(SettingDefinition.builder(Section.CONNECTION, SettingKeys.AUTO_RECONNECT_ON_STARTUP, Kind.SWITCH,
                        R.string.appset_auto_reconnect)
                .description(R.string.appset_auto_reconnect_descr).defaultValue(true).build());

        // Remote telemetry
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_HOST, Kind.TEXT,
                R.string.appset_remote_host).build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_PORT, Kind.NUMBER,
                        R.string.appset_remote_port)
                .description(R.string.appset_remote_port_descr)
                .defaultValue(RemoteTelemetryManager.DEFAULT_TLS_PORT).range(1, 65535).build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_PREFIX, Kind.TEXT,
                R.string.appset_remote_prefix).defaultValue("obddroid/").build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_USERNAME, Kind.TEXT,
                R.string.appset_remote_username).build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_PASSWORD, Kind.SECRET,
                R.string.appset_remote_password).build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_STATUS, Kind.STATUS,
                R.string.appset_remote_status).build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_CLIENT_ID, Kind.TEXT,
                R.string.appset_remote_client_id).build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_QOS, Kind.SINGLE_CHOICE,
                        R.string.appset_remote_qos)
                .choice(Choice.of("0", R.string.appset_remote_qos_0))
                .choice(Choice.of("1", R.string.appset_remote_qos_1))
                .choice(Choice.of("2", R.string.appset_remote_qos_2))
                .defaultValue("0").build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_UPDATE_PERIOD,
                        Kind.SINGLE_CHOICE, R.string.appset_remote_period)
                .choice(Choice.of("5", R.string.appset_seconds_5))
                .choice(Choice.of("10", R.string.appset_seconds_10))
                .choice(Choice.of("30", R.string.appset_seconds_30))
                .choice(Choice.of("60", R.string.appset_seconds_60))
                .defaultValue("30").build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_RETAIN, Kind.SWITCH,
                        R.string.appset_remote_retain)
                .description(R.string.appset_remote_retain_descr).defaultValue(true).build());
        l.add(SettingDefinition.builder(Section.REMOTE_TELEMETRY, SettingKeys.REMOTE_SELECTED_ITEMS,
                Kind.VALUE_LIST, R.string.appset_remote_items).build());

        // CSV export
        l.add(SettingDefinition.builder(Section.CSV_EXPORT, SettingKeys.CSV_FIELD_SEPARATOR, Kind.SINGLE_CHOICE,
                        R.string.appset_csv_field_separator)
                .choice(Choice.of(CsvFormat.FieldSeparator.TAB.preferenceValue, R.string.appset_csv_tab))
                .choice(Choice.of(CsvFormat.FieldSeparator.COMMA.preferenceValue, R.string.appset_csv_comma))
                .choice(Choice.of(CsvFormat.FieldSeparator.SEMICOLON.preferenceValue, R.string.appset_csv_semicolon))
                .defaultValue(CsvFormat.FieldSeparator.COMMA.preferenceValue).build());
        l.add(SettingDefinition.builder(Section.CSV_EXPORT, SettingKeys.CSV_LINE_SEPARATOR, Kind.SINGLE_CHOICE,
                        R.string.appset_csv_line_separator)
                .choice(Choice.of(CsvFormat.LineSeparator.CR.preferenceValue, R.string.appset_csv_cr))
                .choice(Choice.of(CsvFormat.LineSeparator.LF.preferenceValue, R.string.appset_csv_lf))
                .choice(Choice.of(CsvFormat.LineSeparator.CRLF.preferenceValue, R.string.appset_csv_crlf))
                .defaultValue(CsvFormat.LineSeparator.LF.preferenceValue).build());
        l.add(SettingDefinition.builder(Section.CSV_EXPORT, SettingKeys.CSV_QUOTE_TEXT, Kind.SWITCH,
                        R.string.appset_csv_quote)
                .description(R.string.appset_csv_quote_descr).defaultValue(false).build());
        l.add(SettingDefinition.builder(Section.CSV_EXPORT, SettingKeys.CSV_SHARE_AFTER_EXPORT, Kind.SWITCH,
                        R.string.appset_csv_share)
                .description(R.string.appset_csv_share_descr).defaultValue(false).build());

        // CoPilot
        l.add(SettingDefinition.builder(Section.COPILOT, SettingKeys.COPILOT_ENABLED, Kind.SWITCH,
                        R.string.appset_copilot_enabled)
                .description(R.string.appset_copilot_enabled_descr).defaultValue(false).build());
        l.add(SettingDefinition.builder(Section.COPILOT, SettingKeys.COPILOT_HISTORY, Kind.OPEN,
                        R.string.appset_copilot_history)
                .description(R.string.appset_copilot_history_descr).build());
        l.add(SettingDefinition.builder(Section.COPILOT, SettingKeys.COPILOT_DELETE_ALL, Kind.ACTION,
                        R.string.appset_copilot_delete_all)
                .description(R.string.appset_copilot_delete_all_descr).build());
        l.add(SettingDefinition.builder(Section.COPILOT, SettingKeys.COPILOT_TTS_ENABLED, Kind.SWITCH,
                        R.string.appset_copilot_tts)
                .description(R.string.appset_copilot_tts_descr).defaultValue(true).build());
        SettingDefinition.Builder voice = SettingDefinition.builder(Section.COPILOT, SettingKeys.COPILOT_VOICE,
                Kind.SINGLE_CHOICE, R.string.appset_copilot_voice);
        for (String v : VOICES) {
            voice.choice(Choice.literal(v, Character.toUpperCase(v.charAt(0)) + v.substring(1)));
        }
        l.add(voice.defaultValue(DEFAULT_VOICE).dependsOn(SettingKeys.COPILOT_ENABLED).build());
        l.add(SettingDefinition.builder(Section.COPILOT, SettingKeys.COPILOT_TTS_AUTO_PLAY, Kind.SWITCH,
                        R.string.appset_copilot_auto_play)
                .description(R.string.appset_copilot_auto_play_descr).defaultValue(true).build());

        // Adapter
        l.add(SettingDefinition.builder(Section.ADAPTER, SettingKeys.DATA_ITEMS, Kind.VALUE_LIST,
                        R.string.appset_data_items)
                .description(R.string.appset_data_items_descr).build());
        l.add(SettingDefinition.builder(Section.ADAPTER, SettingKeys.ELM_CUSTOM_INIT_CMDS, Kind.MULTILINE_TEXT,
                        R.string.appset_custom_init)
                .description(R.string.appset_custom_init_descr).defaultValue("").build());
        l.add(SettingDefinition.builder(Section.ADAPTER, SettingKeys.ADAPTIVE_TIMING_MODE, Kind.SINGLE_CHOICE,
                        R.string.appset_adaptive_timing)
                .choice(Choice.of(LinkOptions.AdaptiveTiming.OFF.name(), R.string.appset_timing_off))
                .choice(Choice.of(LinkOptions.AdaptiveTiming.ADAPTER.name(), R.string.appset_timing_adapter))
                .choice(Choice.of(LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE.name(),
                        R.string.appset_timing_adapter_aggressive))
                .choice(Choice.of(LinkOptions.AdaptiveTiming.APP.name(), R.string.appset_timing_app))
                .defaultValue(LinkOptions.AdaptiveTiming.OFF.name()).build());
        l.add(SettingDefinition.builder(Section.ADAPTER, SettingKeys.ELM_RESET_ON_NRC, Kind.SWITCH,
                        R.string.appset_reset_on_errors)
                .description(R.string.appset_reset_on_errors_descr).defaultValue(false).build());
        l.add(SettingDefinition.builder(Section.ADAPTER, SettingKeys.SUSPEND_AFTER_FAILURES, Kind.NUMBER,
                        R.string.appset_data_disable_max)
                .defaultValue("3").range(1, 99).build());
        SettingDefinition.Builder commands = SettingDefinition.builder(Section.ADAPTER, SettingKeys.ELM_CMD_DISABLE,
                Kind.MULTI_CHOICE, R.string.appset_cmd_disable);
        for (String stem : ADAPTER_COMMAND_STEMS) {
            commands.choice(Choice.literal(stem, stem));
        }
        l.add(commands.defaultEmptySet().build());

        // AI
        l.add(SettingDefinition.builder(Section.AI, SettingKeys.OPENAI_API_KEY, Kind.SECRET,
                R.string.appset_ai_key).build());
        l.add(SettingDefinition.builder(Section.AI, SettingKeys.AI_ATTACH_SCAN_REPORTS, Kind.SWITCH,
                        R.string.appset_ai_attach)
                .description(R.string.appset_ai_attach_descr).defaultValue(true).build());
        l.add(SettingDefinition.builder(Section.AI, SettingKeys.AI_API_KEY_HELP, Kind.OPEN,
                        R.string.appset_ai_key_help)
                .description(R.string.appset_ai_key_help_descr).build());
        l.add(SettingDefinition.builder(Section.AI, SettingKeys.AI_PRIVACY, Kind.NOTE,
                        R.string.appset_ai_privacy)
                .description(R.string.appset_ai_privacy_descr).build());

        // Debugging
        l.add(SettingDefinition.builder(Section.DEBUGGING, SettingKeys.LOGGING_LEVEL, Kind.SINGLE_CHOICE,
                        R.string.appset_logging_level)
                .choice(Choice.of("OFF", R.string.appset_log_off))
                .choice(Choice.of("SEVERE", R.string.appset_log_severe))
                .choice(Choice.of("WARNING", R.string.appset_log_warning))
                .choice(Choice.of("INFO", R.string.appset_log_info))
                .choice(Choice.of("CONFIG", R.string.appset_log_config))
                .choice(Choice.of("FINE", R.string.appset_log_fine))
                .choice(Choice.of("FINER", R.string.appset_log_finer))
                .choice(Choice.of("FINEST", R.string.appset_log_finest))
                .choice(Choice.of("ALL", R.string.appset_log_all))
                .defaultValue("INFO").build());
        return l;
    }
}
