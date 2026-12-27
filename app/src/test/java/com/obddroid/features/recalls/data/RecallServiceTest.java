package com.obddroid.features.recalls.data;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.obddroid.utils.VehicleData;

import org.junit.Test;

public class RecallServiceTest {

    /** obd-c5qy: NHTSA answers 400 for "Cr V" and "F 150". */
    @Test
    public void aModelWithADashIsAskedForAsNhtsaWritesIt() {
        assertArrayEquals(new String[]{"CR-V"}, asked("HONDA", "CR-V"));
        assertArrayEquals(new String[]{"F-150"}, asked("FORD", "F-150"));
    }

    @Test
    public void theLookupUsesTheDecodedNameNotTheShownOne() {
        VehicleData car = car("MERCEDES-BENZ", "SPRINTER");
        assertEquals("Mercedes-Benz", car.getMake());
        assertEquals("Sprinter", car.getModel());
        assertEquals("MERCEDES-BENZ", car.getDecodedMake());
        assertArrayEquals(new String[]{"SPRINTER"}, RecallService.generateModelVariations(car));
    }

    private static String[] asked(String make, String model) {
        return RecallService.generateModelVariations(car(make, model));
    }

    private static VehicleData car(String make, String model) {
        VehicleData car = new VehicleData();
        car.setMake(make);
        car.setModel(model);
        return car;
    }
}
