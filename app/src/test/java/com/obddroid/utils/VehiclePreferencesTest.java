package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;

import org.junit.Test;

/** obd-pfzu: VE values calibrated with the old fuel-rate formula are cleared once. */
public class VehiclePreferencesTest {

    private static final String VIN = "TESTVN00000000001"; // invented

    private final MemoryPreferences saved = new MemoryPreferences();

    @Test
    public void oldVEIsClearedOnceAndTheTankSizeStays() {
        saved.with("volumetric_efficiency_" + VIN, 105f).with("tank_capacity_" + VIN, 15f);

        VehiclePreferences first = open();
        assertNull(first.getVolumetricEfficiency(VIN));
        assertEquals(15f, first.getTankCapacity(VIN), 0f);

        first.setVolumetricEfficiency(VIN, 92f);
        assertEquals("a new calibration is kept", 92f, open().getVolumetricEfficiency(VIN), 0f);
    }

    @Test
    public void calibrationAfterClearAllIsKept() {
        VehiclePreferences preferences = open();
        preferences.clearAllPreferences();
        preferences.setVolumetricEfficiency(VIN, 92f);
        assertEquals(92f, open().getVolumetricEfficiency(VIN), 0f);
    }

    private VehiclePreferences open() {
        return new VehiclePreferences(new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return saved;
            }
        });
    }
}
