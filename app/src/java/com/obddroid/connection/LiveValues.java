package com.obddroid.connection;

import android.content.Context;

import androidx.preference.PreferenceManager;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Reads the live values the screens show from the app's {@link ValueStore}, whichever engine
 * put them there.
 */
public final class LiveValues {

    /** Current powertrain data, the service the live data screens poll. */
    public static final int SERVICE_01 = 0x01;

    /** The settings key of the unit system: "0" metric, "1" imperial. */
    public static final String PREF_MEASURE_SYSTEM = "measure_system";

    private LiveValues() {
    }

    /** The unit system chosen in settings. */
    public static Units.UnitSystem unitSystem(Context context) {
        try {
            String chosen = PreferenceManager.getDefaultSharedPreferences(context)
                    .getString(PREF_MEASURE_SYSTEM, "0");
            return "1".equals(chosen) ? Units.UnitSystem.IMPERIAL : Units.UnitSystem.METRIC;
        } catch (ClassCastException e) {
            return Units.UnitSystem.METRIC;
        }
    }

    /**
     * The newest number stored for a Service 01 PID, from any field and ECU, in metric units;
     * null when none has arrived or the PID stopped answering (the store keeps its last reading, which
     * is not live). For the single-value PIDs the screens read (speed, RPM, load).
     */
    public static Double number(ValueStore store, int pid) {
        if (store.isUnavailable(SERVICE_01, pid)) {
            return null;
        }
        DecodedValue newest = null;
        long newestAt = Long.MIN_VALUE;
        for (DecodedValue v : store.values(SERVICE_01, pid)) {
            if (!v.hasNumber()) {
                continue;
            }
            long at = store.timestamp(ValueKey.of(v));
            if (newest == null || at > newestAt) {
                newest = v;
                newestAt = at;
            }
        }
        return newest != null ? newest.value() : null;
    }

    /** {@link #number(ValueStore, int)} in the app's shared store. */
    public static Double number(int pid) {
        return number(LinkService.get().values(), pid);
    }

    /** True when the PID has a live number, as {@link #number(ValueStore, int)} reads it. */
    public static boolean has(ValueStore store, int pid) {
        return number(store, pid) != null;
    }

    /** The newest number stored for the key's field from any ECU, or null, also when its PID stopped answering. */
    public static Double number(ValueStore store, ValueKey key) {
        if (store.isUnavailable(key.service(), key.pid())) {
            return null;
        }
        DecodedValue v = store.latest(key.service(), key.pid(), key.field());
        return v != null && v.hasNumber() ? v.value() : null;
    }

    /**
     * What a listed value reads now: the newest reading under its key, or the same value without
     * number and text (not {@link DecodedValue#isAvailable available}) when its PID stopped
     * answering or the reading is gone. The store keeps the last reading of a PID it marks
     * unavailable, so a screen that shows values as live must ask here.
     */
    public static DecodedValue current(ValueStore store, DecodedValue listed) {
        DecodedValue now = store.get(ValueKey.of(listed));
        if (now != null && !store.isUnavailable(listed.service(), listed.pid())) {
            return now;
        }
        return DecodedValue.replayed(listed.service(), listed.pid(), listed.field(), listed.name(),
                listed.unit(), listed.decimals(), Double.NaN, null, listed.ecu());
    }

    /**
     * Every Service 01 value the live data list shows: vehicle values, custom values and phone
     * sensors, ordered by PID. Left out: the supported-PID bitmaps, and any custom or sensor value
     * without a definition. The store drops those readings with their definition (a sensor switched
     * off, a custom value deleted); one that arrives just then is not shown either.
     */
    public static List<DecodedValue> shown(ValueStore store) {
        return shown(store, LiveSelection.all());
    }

    /**
     * As {@link #shown(ValueStore)}, limited to the values the user chose to read (the setting
     * "Values to read"). The store may hold more: values read before the setting changed, the
     * PIDs a feature screen asked for ({@link ObdLink#startLiveData(java.util.Set)}), or a
     * sensor that is on but not chosen.
     */
    public static List<DecodedValue> shown(ValueStore store, LiveSelection selection) {
        List<DecodedValue> out = new ArrayList<>();
        for (DecodedValue v : store.values(SERVICE_01, ValueStore.ANY)) {
            if (v.supportedPids() != null) {
                continue;
            }
            if (!selection.includes(store, ValueKey.of(v))) {
                continue;
            }
            if (ValueStore.isReserved(v.service(), v.pid())
                    && store.definition(v.service(), v.pid(), v.field()) == null) {
                continue;
            }
            out.add(v);
        }
        out.sort(Comparator.comparingInt(DecodedValue::pid)
                .thenComparing(DecodedValue::field)
                .thenComparingInt(DecodedValue::ecu));
        return out;
    }
}
