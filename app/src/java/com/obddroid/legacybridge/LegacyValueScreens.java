package com.obddroid.legacybridge;

import android.app.Activity;
import android.content.Intent;

import com.obddroid.R;
import com.obddroid.ecu.EcuDataPv;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueKey;
import com.obddroid.obd.ObdProt;
import com.obddroid.ui.activities.ChartActivity;
import com.obddroid.ui.activities.DashBoardActivity;
import com.obddroid.ui.adapters.ObdItemAdapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Opens the old chart and gauge dashboard screens, which still take the old engine's PVs, for
 * values the live data list selected by key. Type conversion only: each key is matched to the PV
 * the old engine forwards under it ({@link LegacyValueForwarder}). Values the old engine does not
 * hold (phone sensors, the new engine's values) are left out. Deleted when the chart and dashboard
 * are rewritten (P6) or with the old engine (P5).
 */
public final class LegacyValueScreens {

    private static final int SERVICE_01 = 0x01;

    private LegacyValueScreens() {
    }

    /** Opens the chart for the PVs behind the keys; returns how many it shows. */
    public static int openChart(Activity activity, List<ValueKey> keys) {
        List<EcuDataPv> pvs = pvsFor(keys);
        if (pvs.isEmpty()) {
            return 0;
        }
        ChartActivity.setAdapter(adapterFor(activity, pvs));
        Intent intent = new Intent(activity, ChartActivity.class);
        intent.putExtra(ChartActivity.POSITIONS, positions(pvs.size()));
        activity.startActivity(intent);
        return pvs.size();
    }

    /** Opens the gauge dashboard for the PVs behind the keys; returns how many it shows. */
    public static int openDashboard(Activity activity, List<ValueKey> keys) {
        List<EcuDataPv> pvs = pvsFor(keys);
        if (pvs.isEmpty()) {
            return 0;
        }
        DashBoardActivity.setAdapter(adapterFor(activity, pvs));
        Intent intent = new Intent(activity, DashBoardActivity.class);
        intent.putExtra(DashBoardActivity.POSITIONS, positions(pvs.size()));
        activity.startActivity(intent);
        return pvs.size();
    }

    private static ObdItemAdapter adapterFor(Activity activity, List<EcuDataPv> pvs) {
        ObdItemAdapter adapter = new ObdItemAdapter(activity, R.layout.obd_item, ObdProt.PidPvs);
        adapter.clear();
        adapter.addAll(pvs);
        return adapter;
    }

    private static int[] positions(int count) {
        int[] positions = new int[count];
        for (int i = 0; i < count; i++) {
            positions[i] = i;
        }
        return positions;
    }

    /** The old engine's Service 01 PVs whose forwarded key is one of the keys (any ECU), in key order. */
    static List<EcuDataPv> pvsFor(List<ValueKey> keys) {
        List<EcuDataPv> candidates = new ArrayList<>();
        synchronized (ObdProt.PidPvs) {
            for (Map.Entry<String, EcuDataPv> e : ObdProt.PidPvs.entrySetTyped()) {
                candidates.add(e.getValue());
            }
        }
        List<EcuDataPv> out = new ArrayList<>();
        Set<EcuDataPv> taken = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<String> seen = new HashSet<>();
        for (ValueKey key : keys) {
            String wanted = key.service() + "/" + key.pid() + "/" + key.field();
            if (!seen.add(wanted)) {
                continue;
            }
            for (EcuDataPv pv : candidates) {
                DecodedValue value = LegacyValueForwarder.convert(SERVICE_01, pv);
                if (value != null && !taken.contains(pv)
                        && value.service() == key.service() && value.pid() == key.pid()
                        && value.field().equals(key.field())) {
                    out.add(pv);
                    taken.add(pv);
                    break;
                }
            }
        }
        return out;
    }
}
