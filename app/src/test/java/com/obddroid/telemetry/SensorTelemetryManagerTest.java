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
 * Switching the motion sensor on adds its values to a saved "Values to read" selection, once
 * (obd-0d4; docs/ui-spec.md 3.2).
 */
public class SensorTelemetryManagerTest {

    private static final String RPM = "01/0C/value";
    private static final Set<String> MOTION_KEYS = new HashSet<>(Arrays.asList(
            "01/F120/acc_x", "01/F121/acc_y", "01/F122/acc_z"));

    private final ValueStore store = new ValueStore(PidTable.standard(), Clock.SYSTEM);

    private static Set<String> saved(MemoryPreferences preferences) {
        return preferences.getStringSet(LiveSelection.PREF_KEY, null);
    }

    @Test
    public void aSavedSelectionGetsTheMotionValuesWhenTheSensorIsSwitchedOn() {
        MemoryPreferences preferences = new MemoryPreferences()
                .with(LiveSelection.PREF_KEY, Collections.singleton(RPM));

        assertTrue(SensorTelemetryManager.offerValues(preferences));

        Set<String> expected = new HashSet<>(MOTION_KEYS);
        expected.add(RPM);
        assertEquals(expected, saved(preferences));
        assertTrue(preferences.getBoolean(SensorTelemetryManager.PREF_VALUES_OFFERED, false));
        // The live data list reads the setting like this
        LiveSelection selection = LiveSelection.load(preferences, store);
        for (ValueKey key : SensorTelemetryManager.valueKeys()) {
            assertTrue(key.toString(), SensorTelemetryManager.isMotionPid(key.pid()));
            assertTrue(key.toString(), selection.includes(store, key));
        }
        assertTrue(selection.includes(store, SensorTelemetryManager.ACC_X));
        assertTrue(selection.includes(store, SensorTelemetryManager.ACC_Y));
        assertTrue(selection.includes(store, ValueKey.of(0x01, 0x0C, "value")));
    }

    @Test
    public void withNoSavedSelectionNothingIsWritten() {
        MemoryPreferences preferences = new MemoryPreferences();

        assertFalse(SensorTelemetryManager.offerValues(preferences));

        assertEquals(0, preferences.writes);
        assertFalse(preferences.contains(LiveSelection.PREF_KEY));
        assertFalse(preferences.contains(SensorTelemetryManager.PREF_VALUES_OFFERED));
        assertTrue(LiveSelection.load(preferences, store).isAll());
    }

    @Test
    public void aSecondSwitchOnAfterTheValuesWereUntickedAddsNothing() {
        MemoryPreferences preferences = new MemoryPreferences()
                .with(LiveSelection.PREF_KEY, Collections.singleton(RPM));
        assertTrue(SensorTelemetryManager.offerValues(preferences));
        // The user unticks the motion values in Settings > Values to read
        preferences.edit().putStringSet(LiveSelection.PREF_KEY, Collections.singleton(RPM)).apply();
        int writes = preferences.writes;

        assertFalse(SensorTelemetryManager.offerValues(preferences));

        assertEquals(Collections.singleton(RPM), saved(preferences));
        assertEquals(writes, preferences.writes);
        assertFalse(LiveSelection.load(preferences, store).includes(store, SensorTelemetryManager.ACC_X));
    }

    @Test
    public void theGpsMarkDoesNotStandForTheMotionSensor() {
        MemoryPreferences preferences = new MemoryPreferences()
                .with(LiveSelection.PREF_KEY, Collections.singleton(RPM));
        assertTrue(GpsTelemetryManager.offerValues(preferences));

        assertTrue(SensorTelemetryManager.offerValues(preferences));

        assertTrue(saved(preferences).containsAll(MOTION_KEYS));
    }
}
