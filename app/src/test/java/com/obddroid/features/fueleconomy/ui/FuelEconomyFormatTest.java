package com.obddroid.features.fueleconomy.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.fueleconomy.data.FuelUnits;

import org.junit.Test;

public class FuelEconomyFormatTest {

    @Test
    public void speedIsInTheChosenUnit() {
        float mph = 100 * 0.621371f; // as FuelObdReader converts 100 km/h
        assertEquals("62 mph", FuelEconomyFormat.speed(mph, FuelUnits.IMPERIAL));
        assertEquals("100 km/h", FuelEconomyFormat.speed(mph, FuelUnits.METRIC));
    }

    @Test
    public void cleanTextDropsPlaceholders() {
        assertEquals("2:30", FuelEconomyFormat.cleanText(" 2:30 "));
        assertNull(FuelEconomyFormat.cleanText("--"));
        assertNull(FuelEconomyFormat.cleanText("   "));
        assertNull(FuelEconomyFormat.cleanText(null));
    }

    @Test
    public void timeToEmptyIsHoursAndMinutesUnderTenHours() {
        assertEquals("2:30", FuelEconomyFormat.timeToEmpty(5f, 2f));
        assertEquals("0:15", FuelEconomyFormat.timeToEmpty(0.5f, 2f));
        assertEquals("12.5", FuelEconomyFormat.timeToEmpty(12.5f, 1f));
        assertEquals("no meaningful flow", "--", FuelEconomyFormat.timeToEmpty(10f, 0.05f));
        assertEquals("--", FuelEconomyFormat.timeToEmpty(10f, Float.NaN));
        assertEquals("no fuel level", "--", FuelEconomyFormat.timeToEmpty(Float.NaN, 2f));
    }

    @Test
    public void calibratedVEScalesByMpgRatioWithinBounds() {
        assertEquals("the app reads too high: more VE", 106.25f,
            FuelEconomyFormat.calibratedVE(85f, 20f, 25f), 0.001f);
        assertEquals("the app reads too low: less VE", 68f,
            FuelEconomyFormat.calibratedVE(85f, 25f, 20f), 0.001f);
        assertEquals("capped at 130", 130f, FuelEconomyFormat.calibratedVE(85f, 5f, 25f), 0.001f);
        assertEquals("floored at 50", 50f, FuelEconomyFormat.calibratedVE(85f, 60f, 25f), 0.001f);
    }

    @Test
    public void infoMessageNamesTheMethodInUse() {
        String map = FuelEconomyFormat.infoMessage(true, false, FuelUnits.IMPERIAL);
        assertTrue(map.contains("Method: MAP-based Speed-Density\nAccuracy: ~88% (uncalibrated)\nCalibrated: No"));
        assertTrue(map.contains("TIP: Use the calibration tool"));

        String calibrated = FuelEconomyFormat.infoMessage(true, true, FuelUnits.IMPERIAL);
        assertTrue(calibrated.contains("Accuracy: ~95% (calibrated)\nCalibrated: Yes ✓"));
        assertFalse(calibrated.contains("TIP:"));

        String estimate = FuelEconomyFormat.infoMessage(false, false, FuelUnits.METRIC);
        assertTrue(estimate.contains("Method: RPM/Load Estimation\nAccuracy: ~65%"));
        assertTrue(estimate.contains("doesn't have MAP/IAT sensors"));
        assertTrue(estimate.endsWith("Live Data is active for accurate readings."));
    }

    @Test
    public void infoMessageNamesTheChosenUnits() {
        String metric = FuelEconomyFormat.infoMessage(true, false, FuelUnits.METRIC);
        assertTrue(metric.contains("Instant L/100 km"));
        assertTrue(metric.contains("Estimated kilometers to empty"));
        assertTrue(metric.contains("(L/h)"));
        assertFalse(metric.contains("MPG"));

        String imperial = FuelEconomyFormat.infoMessage(true, false, FuelUnits.IMPERIAL);
        assertTrue(imperial.contains("Instant MPG"));
        assertTrue(imperial.contains("Estimated miles to empty"));
        assertTrue(imperial.contains("(gal/h)"));
    }
}
