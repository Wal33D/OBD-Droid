package com.obddroid.connection;

import java.util.Locale;

/**
 * Which protocol engine talks to the adapter. {@link #NEW} is the default in every build
 * (PLAN.md R5). Debug builds can still pick {@link #LEGACY} with the setting
 * {@value #PREF_KEY} until the owner's bench run passes; release builds ignore the setting
 * and always use {@link #NEW}.
 */
public enum ProtocolEngine {
    /** The old engine (ElmProt over the CommService transports). Debug builds only. */
    LEGACY,
    /** com.obddroid.link (VehicleLink over the com.obddroid.link.android transports). */
    NEW;

    /**
     * The debug-only setting. Its key changed when {@link #NEW} became the default: the old
     * key ("protocol_engine") holds "legacy" on every debug install whose settings screen
     * was opened, written there by the preference framework rather than chosen.
     */
    public static final String PREF_KEY = "protocol_engine_debug";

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
        return forBuild(parse(value), debugBuild);
    }

    /** The engine a build may run: release builds never run {@link #LEGACY}. */
    public static ProtocolEngine forBuild(ProtocolEngine wanted, boolean debugBuild) {
        return debugBuild && wanted == LEGACY ? LEGACY : NEW;
    }

    private static ProtocolEngine parse(String value) {
        if (value != null && LEGACY.prefValue().equals(value.trim().toLowerCase(Locale.ROOT))) {
            return LEGACY;
        }
        return NEW;
    }
}
