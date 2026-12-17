package com.obddroid.legacybridge;

import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.ecu.Conversion;
import com.obddroid.ecu.EcuDataItem;
import com.obddroid.ecu.EcuDataPv;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.obd.ObdProt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Hands the user's custom values to the old engine: each becomes an {@link EcuDataItem} in
 * {@link ObdProt#PidPvs} under the key "CUSTOM_" + its request, as the custom PID screen did
 * before, and the values its PV takes are forwarded to the custom value's reserved key in the
 * value store. Type conversion and forwarding only. Deleted with the old engine (P5).
 */
final class LegacyCustomValues {

    private static final Logger log = Logger.getLogger(LegacyCustomValues.class.getName());

    static final String KEY_PREFIX = "CUSTOM_";

    /** The custom PVs now in PidPvs, by identity (PVs compare by content). */
    private static final Map<EcuDataPv, ValueDefinition> definitions = new IdentityHashMap<>();
    private static final List<String> keys = new ArrayList<>();

    private LegacyCustomValues() {
    }

    /** Replaces the custom items in PidPvs with these; returns how many were added. */
    static int apply(List<CustomValue> values) {
        List<String> oldKeys;
        synchronized (LegacyCustomValues.class) {
            oldKeys = new ArrayList<>(keys);
            keys.clear();
            definitions.clear();
        }
        for (String key : oldKeys) {
            ObdProt.PidPvs.remove(key);
        }
        int added = 0;
        for (CustomValue value : values) {
            try {
                EcuDataItem item = toItem(value);
                String key = KEY_PREFIX + value.request();
                synchronized (LegacyCustomValues.class) {
                    definitions.put(item.pv, value.definition());
                    keys.add(key);
                }
                ObdProt.PidPvs.put(key, item.pv);
                added++;
            } catch (RuntimeException e) {
                log.warning("custom value " + value + " not given to the old engine: " + e);
            }
        }
        return added;
    }

    /** The custom value a PV in PidPvs stands for, or null. */
    static synchronized ValueDefinition definitionFor(EcuDataPv pv) {
        return definitions.get(pv);
    }

    static EcuDataItem toItem(CustomValue value) {
        ValueDefinition d = value.definition();
        int request = Integer.parseInt(value.request(), 16);
        LegacyFormulaConversion conversion = new LegacyFormulaConversion(d.label(), d.formula(), d.unitMetric());
        Conversion[] conversions = {conversion, conversion}; // metric and imperial alike
        return new EcuDataItem(
                request,
                0,                    // offset
                4,                    // bytes A to D
                0,                    // bit offset
                32,                   // bits
                0xFFFFFFFFL,          // mask
                conversions,
                "%." + d.decimals() + "f",
                Double.isNaN(d.min()) ? null : d.min(),
                Double.isNaN(d.max()) ? null : d.max(),
                d.pollPeriodMillis(),
                d.label(),
                d.mnemonic());
    }
}
