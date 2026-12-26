package com.obddroid.ecu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** obd-g58x: a saved scan is named after the VIN, and the log gets the masked VIN and the time instead. */
public class EcuScanLogNameTest {

    private static final String VIN = "1ZZTEST00XY004321"; // invented

    @Test
    public void theLogTextHasTheTimeAndNotTheVin() {
        String text = EcuScanHistoryManager.logName(VIN + "_1766770000000.json");
        assertEquals("***4321 1766770000000", text);
        assertFalse(text.contains(VIN.substring(0, 13)));
    }

    @Test
    public void aNameOfAnotherShapeIsMaskedToo() {
        assertEquals("***4321", EcuScanHistoryManager.logName(VIN));
        assertEquals("***4321 7", EcuScanHistoryManager.logName("1ZZ_TEST00XY004321_7.json"));
    }
}
