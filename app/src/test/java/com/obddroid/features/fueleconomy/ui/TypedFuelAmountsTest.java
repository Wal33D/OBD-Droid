package com.obddroid.features.fueleconomy.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.fueleconomy.data.FuelUnits;

import org.junit.Test;

/** obd-gneu: the tank size and the fill-up are typed in the units of the Units setting and kept in US units. */
public class TypedFuelAmountsTest {

    @Test
    public void typedTankSizeIsStoredInGallons() {
        assertEquals(13.2f, TankCapacity.typedGallons("50", FuelUnits.METRIC), 0.01f);
        assertEquals(13.2f, TankCapacity.typedGallons(" 13.2 ", FuelUnits.IMPERIAL), 0f);
        assertEquals("60.6", TankCapacity.fieldText(16f, FuelUnits.METRIC));
        assertEquals("16.0", TankCapacity.fieldText(16f, FuelUnits.IMPERIAL));
    }

    @Test
    public void tankSizeLimitsAreTheSameInBothUnits() {
        assertTrue(Float.isNaN(TankCapacity.typedGallons("18", FuelUnits.METRIC)));
        assertEquals(5.02f, TankCapacity.typedGallons("19", FuelUnits.METRIC), 0.01f);
        assertEquals(99.86f, TankCapacity.typedGallons("378", FuelUnits.METRIC), 0.01f);
        assertTrue(Float.isNaN(TankCapacity.typedGallons("379", FuelUnits.METRIC)));
        assertEquals("Please enter a value between 19 and 378 liters", TankCapacity.rangeMessage(FuelUnits.METRIC));

        assertTrue(Float.isNaN(TankCapacity.typedGallons("4.9", FuelUnits.IMPERIAL)));
        assertEquals(100f, TankCapacity.typedGallons("100", FuelUnits.IMPERIAL), 0f);
        assertEquals("Please enter a value between 5 and 100 gallons", TankCapacity.rangeMessage(FuelUnits.IMPERIAL));
    }

    @Test
    public void sameFillUpGivesTheSameMpgInBothUnits() {
        FuelCalibrationDialog.FillUp imperial = new FuelCalibrationDialog.FillUp("300", "10", FuelUnits.IMPERIAL);
        FuelCalibrationDialog.FillUp metric = new FuelCalibrationDialog.FillUp("482.8", "37.854", FuelUnits.METRIC);
        assertNull(imperial.problem);
        assertNull(metric.problem);
        assertEquals(30f, imperial.mpg(), 0f);
        assertEquals(30f, metric.mpg(), 0.01f);
    }

    @Test
    public void fillUpOutsideTheLimitsSaysSoInTheTypedUnits() {
        assertNull(new FuelCalibrationDialog.FillUp("1609", "189", FuelUnits.METRIC).problem);
        assertEquals("Distance driven must be between 0 and 1609 km",
                new FuelCalibrationDialog.FillUp("1610", "40", FuelUnits.METRIC).problem);
        assertEquals("Fuel added must be between 0 and 189 liters",
                new FuelCalibrationDialog.FillUp("500", "190", FuelUnits.METRIC).problem);
        assertEquals("Fuel added must be between 0 and 50 gallons",
                new FuelCalibrationDialog.FillUp("500", "51", FuelUnits.IMPERIAL).problem);
        assertNotNull(new FuelCalibrationDialog.FillUp("0", "10", FuelUnits.IMPERIAL).problem);
        assertNotNull(new FuelCalibrationDialog.FillUp("100", "0", FuelUnits.IMPERIAL).problem);
    }
}
