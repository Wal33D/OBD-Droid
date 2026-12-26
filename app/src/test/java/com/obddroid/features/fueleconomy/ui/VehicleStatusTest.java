package com.obddroid.features.fueleconomy.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.fueleconomy.data.FuelUnits;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** obd-boy9: a speed that is not known is not shown as a standing car. */
public class VehicleStatusTest {

    @Test
    public void noSpeedIsNotStopped() {
        assertEquals(VehicleStatus.NO_SPEED, VehicleStatus.of(Float.NaN));
        assertEquals("-- mph", FuelEconomyFormat.speed(Float.NaN, FuelUnits.IMPERIAL));
        assertEquals("-- km/h", FuelEconomyFormat.speed(Float.NaN, FuelUnits.METRIC));
    }

    @Test
    public void aRealZeroIsStopped() {
        assertEquals(VehicleStatus.STOPPED, VehicleStatus.of(0f));
        assertEquals(VehicleStatus.STOPPED, VehicleStatus.of(0.9f));
        assertEquals(VehicleStatus.MOVING, VehicleStatus.of(1f));
    }

    /** The views cannot run on the JVM, so their source is read. */
    @Test
    public void theScreenStartsWithoutASpeedAndShowsTheStatus() throws Exception {
        File file = new File("src/java/com/obddroid/features/fueleconomy/ui/FuelEconomyViews.java");
        String views = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(views.contains("float speedMph = Float.NaN;"));
        assertTrue(views.contains("VehicleStatus.of(mph)"));
        assertTrue(views.contains("setText(status.text)"));
        assertTrue(views.contains("snapshot.vehicleSpeedMph = speedMph;"));
    }
}
