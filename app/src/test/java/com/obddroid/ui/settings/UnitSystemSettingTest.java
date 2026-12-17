package com.obddroid.ui.settings;

import static org.junit.Assert.assertEquals;

import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** UI-SET-07: changing measure_system changes the unit an open list shows (store-level fake). */
public class UnitSystemSettingTest {

    /** Stands in for an open value list: one row showing one value in the current unit system. */
    private static final class OpenList {
        private final ValueStore store;
        private final ValueKey key;
        private Units.UnitSystem system;
        String row;

        OpenList(ValueStore store, ValueKey key, Units.UnitSystem system) {
            this.store = store;
            this.key = key;
            this.system = system;
            redraw();
        }

        void onUnitSystemChanged(Units.UnitSystem now) {
            system = now;
            redraw();
        }

        private void redraw() {
            row = store.get(key).display(system);
        }
    }

    private final FakePreferenceValues prefs = new FakePreferenceValues();
    private final ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(0));
    private final ValueKey speed = ValueKey.of(0x01, 0x0D, "value");

    @Test
    public void changingTheSettingChangesTheUnitOfAnOpenList() {
        store.put(DecodedValue.computed(0x01, 0x0D, "value", "Vehicle speed", "km/h", 0, 100, null));
        OpenList list = new OpenList(store, speed, UnitSystemSetting.read(prefs));
        UnitSystemSetting.Watch watch = UnitSystemSetting.watch(prefs, list::onUnitSystemChanged);
        assertEquals("100 km/h", list.row);

        prefs.putString(SettingKeys.MEASURE_SYSTEM, "1");
        assertEquals("62 mph", list.row);

        prefs.putString(SettingKeys.MEASURE_SYSTEM, "0");
        assertEquals("100 km/h", list.row);

        watch.stop();
        assertEquals(0, prefs.listenerCount());
        prefs.putString(SettingKeys.MEASURE_SYSTEM, "1");
        assertEquals("a stopped watch tells nobody", "100 km/h", list.row);
    }

    @Test
    public void onlyARealChangeIsReported() {
        List<Units.UnitSystem> heard = new ArrayList<>();
        UnitSystemSetting.watch(prefs, heard::add);
        prefs.putString("remote_telemetry_host", "x");
        prefs.putString(SettingKeys.MEASURE_SYSTEM, "0");
        assertEquals(0, heard.size());
        prefs.putString(SettingKeys.MEASURE_SYSTEM, "1");
        prefs.putString(SettingKeys.MEASURE_SYSTEM, "1");
        assertEquals(1, heard.size());
        assertEquals(Units.UnitSystem.IMPERIAL, heard.get(0));
        prefs.remove(SettingKeys.MEASURE_SYSTEM);
        assertEquals(Units.UnitSystem.METRIC, heard.get(1));
    }

    @Test
    public void storedValuesMapBothWays() {
        assertEquals(Units.UnitSystem.METRIC, UnitSystemSetting.fromPreference(null));
        assertEquals(Units.UnitSystem.METRIC, UnitSystemSetting.fromPreference("0"));
        assertEquals(Units.UnitSystem.IMPERIAL, UnitSystemSetting.fromPreference("1"));
        assertEquals(Units.UnitSystem.METRIC, UnitSystemSetting.fromPreference("metric"));
        for (Units.UnitSystem s : Units.UnitSystem.values()) {
            assertEquals(s, UnitSystemSetting.fromPreference(UnitSystemSetting.toPreference(s)));
        }
        assertEquals("1", UnitSystemSetting.toPreference(Units.UnitSystem.IMPERIAL));
    }
}
