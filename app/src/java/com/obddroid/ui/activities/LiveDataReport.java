package com.obddroid.ui.activities;

import com.obddroid.connection.LiveSelection;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.ValueKeys;
import com.obddroid.ui.rows.ValueRow;

import java.util.HashMap;
import java.util.Map;

/**
 * What the saved Live Data reports say about each value on the list, in metric units. A value that
 * stopped answering is written as {@link ValueRow#NOT_AVAILABLE}, as the list shows it.
 */
final class LiveDataReport {

    private final ValueStore store;
    private final LiveSelection selection;

    LiveDataReport(ValueStore store, LiveSelection selection) {
        this.store = store;
        this.selection = selection;
    }

    /** The CSV report: a header and one line per value. */
    String csv() {
        StringBuilder out = new StringBuilder("PID,Description,Value,Units\n");
        for (DecodedValue listed : LiveValues.shown(store, selection)) {
            DecodedValue v = LiveValues.current(store, listed);
            out.append(quoted(ValueKeys.format(ValueKey.of(v)))).append(',')
                    .append(quoted(labelOf(v))).append(',')
                    .append(quoted(String.valueOf(valueOf(v)))).append(',')
                    .append(quoted(v.unit())).append('\n');
        }
        return out.toString();
    }

    /** The values of the JSON report, by key. */
    Map<String, Map<String, Object>> pids() {
        Map<String, Map<String, Object>> out = new HashMap<>();
        for (DecodedValue listed : LiveValues.shown(store, selection)) {
            DecodedValue v = LiveValues.current(store, listed);
            Map<String, Object> entry = new HashMap<>();
            entry.put("description", labelOf(v));
            entry.put("value", valueOf(v));
            entry.put("units", v.unit());
            out.put(ValueKeys.format(ValueKey.of(v)), entry);
        }
        return out;
    }

    /** The number, else the text, else "n/a". */
    private static Object valueOf(DecodedValue v) {
        if (v.hasNumber()) {
            return v.value();
        }
        return v.text() != null ? v.text() : ValueRow.NOT_AVAILABLE;
    }

    /** The label of a value: its definition's, else the name it came with. */
    private String labelOf(DecodedValue v) {
        ValueDefinition d = store.definition(v.service(), v.pid(), v.field());
        if (d != null && d.label() != null) {
            return d.label();
        }
        return v.name() != null ? v.name() : "";
    }

    private static String quoted(String cell) {
        return '"' + (cell == null ? "" : cell.replace("\"", "\"\"")) + '"';
    }
}
