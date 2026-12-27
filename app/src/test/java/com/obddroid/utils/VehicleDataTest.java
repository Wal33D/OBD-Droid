package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class VehicleDataTest {

    private static VehicleData offline(String make, String model) {
        NhtsaOfflineVINDecoder.VehicleInfo info = new NhtsaOfflineVINDecoder.VehicleInfo();
        info.make = make;
        info.model = model;
        return VehicleData.fromOfflineDecoder(info);
    }

    private static void assertName(String shown, String decoded) {
        VehicleData data = offline(decoded, decoded);
        assertEquals(shown, data.getMake());
        assertEquals(shown, data.getModel());
        assertEquals("the lookup name", decoded, data.getDecodedMake());
        assertEquals("the lookup name", decoded, data.getDecodedModel());
    }

    /** obd-c5qy: the dash became a space, and the rest of a code became small letters. */
    @Test
    public void namesWithADashKeepIt() {
        assertName("CR-V", "CR-V");
        assertName("F-150", "F-150");
        assertName("F-150 Heritage", "F-150 Heritage");
        assertName("MX-5", "MX-5");
        assertName("Mercedes-Benz", "Mercedes-Benz");
        assertName("Mercedes-Benz", "MERCEDES-BENZ");
        assertName("Mercedes-Benz", "mercedes-benz");
    }

    @Test
    public void shortCodesStayAsTheyAre() {
        for (String code : new String[]{"HR-V", "RAV4", "BMW", "GMC", "CX-30", "Civic LX", "GLE-Class", "e-Golf"}) {
            assertName(code, code);
        }
    }

    @Test
    public void namesInCapitalsOrSmallLettersAreCapitalised() {
        assertName("Honda Civic", "HONDA CIVIC");
        assertName("Honda Civic", "honda civic");
        assertName("Land Cruiser", "Land Cruiser");
    }

    @Test
    public void missingNamesStayMissing() {
        VehicleData none = offline(null, "");
        assertNull(none.getMake());
        assertNull(none.getDecodedMake());
        assertEquals("", none.getModel());
        assertEquals("", none.getDecodedModel());
    }

    /** The online decoder writes the fields itself. */
    @Test
    public void aNameNotTidiedIsTheLookupName() {
        VehicleData online = new VehicleData();
        online.make = "HONDA";
        online.model = "CR-V";
        assertEquals("HONDA", online.getDecodedMake());
        assertEquals("CR-V", online.getDecodedModel());
    }
}
