package com.obddroid.features.fueleconomy.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** obd-pfzu: the speed-density fuel rate against the ideal gas law worked out by hand. */
public class FuelEconomyCalculatorTest {

    @Test
    public void cruisePointMatchesTheGasLaw() {
        // 2.5 L * 1000 intakes/min * 85 % = 35.42 L/s of air at 0.4675 g/L = 16.56 g/s;
        // / 14.7 = 1.126 g/s of fuel = 1.45 gal/h
        float galH = FuelEconomyCalculator.calculateFuelRateMAP(2000f, 40f, 25f, 40f, 2.5f, 85f);
        assertEquals(1.448f, galH, 0.01f);
    }

    @Test
    public void largeEngineAtFullLoadIsNotCapped() {
        // 5 L at 6000 rpm, 100 kPa: 292 g/s of air, 25.5 gal/h
        float galH = FuelEconomyCalculator.calculateFuelRateMAP(6000f, 100f, 25f, 100f, 5f, 100f);
        assertEquals(25.5f, galH, 0.2f);
    }

    @Test
    public void calibrationMovesTheAppTowardsTheFillUp() {
        float speedMph = 45f;
        float appMpg = speedMph / FuelEconomyCalculator.calculateFuelRateMAP(2000f, 40f, 25f, 40f, 2.5f, 85f);
        float actualMpg = appMpg * 0.8f;

        float newVE = FuelEconomyCalculator.calculateCalibratedVE(85f, actualMpg, appMpg);

        assertTrue("the app read too high: VE goes up", newVE > 85f);
        float after = speedMph / FuelEconomyCalculator.calculateFuelRateMAP(2000f, 40f, 25f, 40f, 2.5f, newVE);
        assertEquals(actualMpg, after, 0.01f);
    }
}
