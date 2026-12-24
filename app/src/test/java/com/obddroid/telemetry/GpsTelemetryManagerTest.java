package com.obddroid.telemetry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.LiveSelection;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.link.Clock;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Switching GPS on adds its values to a saved "Values to read" selection, once (obd-0d4;
 * docs/ui-spec.md 3.2).
 */
public class GpsTelemetryManagerTest {

    private static final String RPM = "01/0C/value";
    private static final Set<String> GPS_KEYS = new HashSet<>(Arrays.asList(
            "01/F100/gps_latitude", "01/F101/gps_longitude", "01/F102/gps_altitude",
            "01/F103/gps_bearing", "01/F104/gps_speed"));

    private final ValueStore store = new ValueStore(PidTable.standard(), Clock.SYSTEM);

    private static Set<String> saved(MemoryPreferences preferences) {
        return preferences.getStringSet(LiveSelection.PREF_KEY, null);
    }

    @Test
    public void aSavedSelectionGetsTheGpsValuesWhenGpsIsSwitchedOn() {
        MemoryPreferences preferences = new MemoryPreferences()
                .with(LiveSelection.PREF_KEY, Collections.singleton(RPM));

        assertTrue(GpsTelemetryManager.offerValues(preferences));

        Set<String> expected = new HashSet<>(GPS_KEYS);
        expected.add(RPM);
        assertEquals(expected, saved(preferences));
        assertTrue(preferences.getBoolean(GpsTelemetryManager.PREF_VALUES_OFFERED, false));
        // The live data list reads the setting like this
        LiveSelection selection = LiveSelection.load(preferences, store);
        for (ValueKey key : GpsTelemetryManager.valueKeys()) {
            assertTrue(key.toString(), GpsTelemetryManager.isGpsPid(key.pid()));
            assertTrue(key.toString(), selection.includes(store, key));
        }
        assertTrue(selection.includes(store, GpsTelemetryManager.LATITUDE));
        assertTrue(selection.includes(store, GpsTelemetryManager.LONGITUDE));
        assertTrue(selection.includes(store, ValueKey.of(0x01, 0x0C, "value")));
    }

    @Test
    public void withNoSavedSelectionNothingIsWritten() {
        MemoryPreferences preferences = new MemoryPreferences();

        assertFalse(GpsTelemetryManager.offerValues(preferences));

        assertEquals(0, preferences.writes);
        assertFalse(preferences.contains(LiveSelection.PREF_KEY));
        assertFalse(preferences.contains(GpsTelemetryManager.PREF_VALUES_OFFERED));
        assertTrue(LiveSelection.load(preferences, store).isAll());
    }

    @Test
    public void aSecondSwitchOnAfterTheValuesWereUntickedAddsNothing() {
        MemoryPreferences preferences = new MemoryPreferences()
                .with(LiveSelection.PREF_KEY, Collections.singleton(RPM));
        assertTrue(GpsTelemetryManager.offerValues(preferences));
        // The user unticks the GPS values in Settings > Values to read
        preferences.edit().putStringSet(LiveSelection.PREF_KEY, Collections.singleton(RPM)).apply();
        int writes = preferences.writes;

        assertFalse(GpsTelemetryManager.offerValues(preferences));

        assertEquals(Collections.singleton(RPM), saved(preferences));
        assertEquals(writes, preferences.writes);
        assertFalse(LiveSelection.load(preferences, store).includes(store, GpsTelemetryManager.LATITUDE));
    }

    @Test
    public void theMotionSensorsMarkDoesNotStandForGps() {
        MemoryPreferences preferences = new MemoryPreferences()
                .with(LiveSelection.PREF_KEY, Collections.singleton(RPM));
        assertTrue(SensorTelemetryManager.offerValues(preferences));

        assertTrue(GpsTelemetryManager.offerValues(preferences));

        assertTrue(saved(preferences).containsAll(GPS_KEYS));
    }
}
