package com.obddroid.legacybridge;

import android.content.SharedPreferences;

import com.obddroid.link.LinkOptions;
import com.obddroid.link.elm.ElmProtocol;

import java.util.Collection;
import java.util.Locale;

/**
 * The app's adapter settings as {@link LinkOptions} for the new engine (protocol spec section 11).
 * Read at every connection, so a change takes effect at the next one.
 *
 * <p>The values are stored as the settings screen and the adapter screen write them: the timing
 * mode by name ({@code OFF}, {@code ELM_AT1}, {@code ELM_AT2}, {@code SOFTWARE}), the protocol as
 * the position in the protocol list (0 = automatic, then the ELM327 protocol numbers in order),
 * numbers as strings.
 */
public final class LinkSettings {

    public static final String ADAPTIVE_TIMING = "adaptive_timing_mode";
    public static final String CUSTOM_INIT_COMMANDS = "elm_custom_init_cmds";
    public static final String DISABLED_COMMANDS = "elm_cmd_disable";
    public static final String RESET_ON_NRC = "elm_reset_on_nrc";
    public static final String PROTOCOL = "protocol";
    public static final String DATA_DISABLE_MAX = "data_disable_max";

    /** The app's default for {@link #DATA_DISABLE_MAX} (settings.xml). */
    private static final int DEFAULT_DATA_DISABLE_MAX = 3;

    private LinkSettings() {
    }

    /** The options for the stored settings. */
    public static LinkOptions fromPreferences(SharedPreferences prefs) {
        return toOptions(
                string(prefs, ADAPTIVE_TIMING),
                string(prefs, CUSTOM_INIT_COMMANDS),
                stringSet(prefs, DISABLED_COMMANDS),
                bool(prefs, RESET_ON_NRC),
                string(prefs, PROTOCOL),
                string(prefs, DATA_DISABLE_MAX));
    }

    /**
     * The options for settings values as stored; null for any value not set.
     *
     * @param adaptiveTiming   the timing mode name; unset means off, as in the app
     * @param customInit       custom init commands, one per line
     * @param disabled         commands never to send
     * @param resetOnNrc       re-initialise the adapter after an error reply
     * @param protocolIndex    the protocol list position, as a string
     * @param dataDisableMax   failures before a value is suspended, as a string
     */
    static LinkOptions toOptions(String adaptiveTiming, String customInit, Collection<String> disabled,
            boolean resetOnNrc, String protocolIndex, String dataDisableMax) {
        LinkOptions.Builder b = LinkOptions.builder()
                .adaptiveTiming(timing(adaptiveTiming))
                .resetOnErrorCount(resetOnNrc ? 1 : 0)
                .preferredProtocol(protocol(protocolIndex))
                .dataDisableMax(number(dataDisableMax, DEFAULT_DATA_DISABLE_MAX));
        if (customInit != null) {
            for (String line : customInit.split("\n")) {
                b.customInitCommand(line);
            }
        }
        if (disabled != null) {
            for (String command : disabled) {
                if (command != null && !command.trim().isEmpty()) {
                    b.disableCommand(command);
                }
            }
        }
        return b.build();
    }

    static LinkOptions.AdaptiveTiming timing(String mode) {
        if (mode == null) {
            return LinkOptions.AdaptiveTiming.OFF;
        }
        switch (mode.trim().toUpperCase(Locale.ROOT)) {
            case "ELM_AT1":
                return LinkOptions.AdaptiveTiming.ADAPTER;
            case "ELM_AT2":
                return LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE;
            case "SOFTWARE":
                return LinkOptions.AdaptiveTiming.APP;
            default:
                return LinkOptions.AdaptiveTiming.OFF;
        }
    }

    /**
     * The protocol at a list position, which is its ELM327 protocol number ({@code ATSP h});
     * null (automatic) for 0 or anything out of range.
     */
    static ElmProtocol protocol(String index) {
        int i = number(index, 0);
        if (i <= 0 || i > 15) {
            return null;
        }
        return ElmProtocol.fromCode(Character.forDigit(i, 16));
    }

    private static int number(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // A preference stored under another type than expected reads as unset.

    private static String string(SharedPreferences prefs, String key) {
        try {
            return prefs.getString(key, null);
        } catch (ClassCastException e) {
            return null;
        }
    }

    private static Collection<String> stringSet(SharedPreferences prefs, String key) {
        try {
            return prefs.getStringSet(key, null);
        } catch (ClassCastException e) {
            return null;
        }
    }

    private static boolean bool(SharedPreferences prefs, String key) {
        try {
            return prefs.getBoolean(key, false);
        } catch (ClassCastException e) {
            return false;
        }
    }
}
