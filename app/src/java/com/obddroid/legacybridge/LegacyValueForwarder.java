package com.obddroid.legacybridge;

import com.obddroid.common.ProcessVariables.PvChangeEvent;
import com.obddroid.common.ProcessVariables.PvChangeListener;
import com.obddroid.common.ProcessVariables.PvList;
import com.obddroid.ecu.EcuDataPv;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidDefinition;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Forwards one of the old engine's value lists into the app's {@link ValueStore}: each value
 * an {@link EcuDataPv} takes becomes a {@link DecodedValue} under the list's service, and
 * clearing the list clears the service. Type conversion only (PLAN.md 5.3).
 *
 * <p>What counts as a value: a change of a PV's value field, or a PV put into the list as
 * modified (the old engine does that for Service 08 and 09 results). A PV merely added still
 * holds its placeholder (0) and is not forwarded until its value changes.
 *
 * <p>Keys: the PV's PID, and as field the new PID table's key when the table has exactly one
 * field for that Service 01/02 PID (so a value has the same key on both engines), else the old
 * mnemonic. Custom values ({@link LegacyCustomValues}) go to their reserved keys. PIDs above
 * FF (the old engine's synthetic GPS and sensor items) are not forwarded.
 */
final class LegacyValueForwarder {

    static final String DEFAULT_FIELD = "value";

    private static final Pattern DECIMALS = Pattern.compile("%[-+ 0#,]*\\d*\\.(\\d+)");

    private final int service;
    private final ValueStore store;

    /** On every PV of the list: a change of its value field. */
    private final PvChangeListener pvListener = this::onPvChanged;

    /** On the list: PVs added or replaced, and the list cleared. */
    private final PvChangeListener listListener = this::onListChanged;

    private PvList list;

    LegacyValueForwarder(int service, ValueStore store) {
        this.service = service;
        this.store = store;
    }

    /** Starts forwarding the list's value changes from now on. */
    void attach(PvList list) {
        this.list = list;
        list.addPvChangeListener(listListener,
                PvChangeEvent.PV_ADDED | PvChangeEvent.PV_MODIFIED | PvChangeEvent.PV_CLEARED);
        List<Object> current = new ArrayList<>();
        synchronized (list) {
            for (Object pv : list.values()) {
                current.add(pv);
            }
        }
        for (Object pv : current) {
            track(pv);
        }
    }

    private void onListChanged(PvChangeEvent event) {
        if (event.isChildEvent()) {
            return; // the PV's own listener has it
        }
        if ((event.getType() & PvChangeEvent.PV_CLEARED) != 0) {
            store.clear(service);
            return;
        }
        // A put over an existing PV merges into the stored one: track the stored one.
        Object stored = event.getKey() != null && list != null ? list.get(event.getKey()) : null;
        Object pv = stored != null ? stored : event.getValue();
        track(pv);
        if ((event.getType() & PvChangeEvent.PV_MODIFIED) != 0 && pv instanceof EcuDataPv) {
            forward((EcuDataPv) pv);
        }
    }

    /** Listens to the PV's value changes; adding the same listener again is a no-op. */
    private void track(Object candidate) {
        if (candidate instanceof EcuDataPv) {
            ((EcuDataPv) candidate).addPvChangeListener(pvListener, PvChangeEvent.PV_MODIFIED);
        }
    }

    private void onPvChanged(PvChangeEvent event) {
        if (event.getSource() instanceof EcuDataPv
                && EcuDataPv.FIELDS[EcuDataPv.FID_VALUE].equals(event.getKey())) {
            forward((EcuDataPv) event.getSource());
        }
    }

    private void forward(EcuDataPv pv) {
        DecodedValue value = convert(service, pv);
        if (value != null) {
            store.put(value);
        }
    }

    /** The value a PV holds now, or null when it holds none or is not forwarded. */
    static DecodedValue convert(int service, EcuDataPv pv) {
        Object raw = pv.get(EcuDataPv.FID_VALUE);
        if (raw == null) {
            return null;
        }
        double number = raw instanceof Number ? ((Number) raw).doubleValue() : Double.NaN;
        String text = raw instanceof Number ? null : String.valueOf(raw);

        ValueDefinition custom = LegacyCustomValues.definitionFor(pv);
        if (custom != null) {
            return DecodedValue.computed(custom.service(), custom.pid(), custom.field(), custom.label(),
                    custom.unitMetric(), custom.decimals(), number, text);
        }

        Object pidObject = pv.get(EcuDataPv.FID_PID);
        if (!(pidObject instanceof Number)) {
            return null;
        }
        int pid = ((Number) pidObject).intValue();
        if (pid < 0 || pid > 0xFF) {
            return null;
        }
        Object descript = pv.get(EcuDataPv.FID_DESCRIPT);
        String name = descript != null ? String.valueOf(descript) : null;
        return DecodedValue.computed(service, pid, field(service, pid, pv), name, units(pv),
                decimals(pv.get(EcuDataPv.FID_FORMAT)), number, text);
    }

    static String field(int service, int pid, EcuDataPv pv) {
        if (service == 0x01 || service == 0x02) {
            PidDefinition definition = PidTable.standard().definition(pid);
            if (definition != null && definition.fields().size() == 1) {
                return definition.fields().get(0).key();
            }
        }
        Object mnemonic = pv.get(EcuDataPv.FID_MNEMONIC);
        if (mnemonic != null && !String.valueOf(mnemonic).isEmpty()) {
            return String.valueOf(mnemonic).toLowerCase(Locale.ROOT);
        }
        return DEFAULT_FIELD;
    }

    /** Decimal places of a printf format such as "%.1f"; 0 when it has none. */
    static int decimals(Object format) {
        if (format == null) {
            return 0;
        }
        Matcher m = DECIMALS.matcher(String.valueOf(format));
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static String units(EcuDataPv pv) {
        try {
            return pv.getUnits();
        } catch (RuntimeException e) {
            return "";
        }
    }

    @Override
    public String toString() {
        return "LegacyValueForwarder[" + service + "]";
    }
}
