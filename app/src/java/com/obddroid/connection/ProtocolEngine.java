package com.obddroid.connection;

import java.util.Locale;

/**
 * Which protocol engine talks to the adapter. Chosen by the debug-only setting
 * {@value #PREF_KEY}; release builds always use {@link #LEGACY} until the cutover (PLAN.md P5).
 */
public enum ProtocolEngine {
    /** The old engine (ElmProt over the CommService transports). */
    LEGACY,
    /** com.obddroid.link (VehicleLink over the com.obddroid.link.android transports). */
    NEW;

    public static final String PREF_KEY = "protocol_engine";

    /** The preference value ("legacy" or "new"). */
    public String prefValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * The engine for a preference value.
     *
     * @param value      the stored value, or null
     * @param debugBuild false in release builds, where the setting is ignored
     */
    public static ProtocolEngine fromPreference(String value, boolean debugBuild) {
        if (debugBuild && value != null && NEW.prefValue().equals(value.trim().toLowerCase(Locale.ROOT))) {
            return NEW;
        }
        return LEGACY;
    }
}
