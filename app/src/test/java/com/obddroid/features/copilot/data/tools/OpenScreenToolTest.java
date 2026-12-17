package com.obddroid.features.copilot.data.tools;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OpenScreenToolTest {

    @Test
    public void vehicleHistoryIsOfferedOnlyWithAProxy() {
        assertFalse(OpenScreenTool.isScreenOffered("vehicle_history", false));
        assertFalse(OpenScreenTool.isScreenOffered("VEHICLE_HISTORY", false));
        assertTrue(OpenScreenTool.isScreenOffered("vehicle_history", true));
        assertFalse(OpenScreenTool.availableScreens(false).contains("vehicle_history"));
        assertTrue(OpenScreenTool.availableScreens(true).contains("vehicle_history"));
    }

    @Test
    public void otherScreensAreAlwaysOffered() {
        for (String screen : OpenScreenTool.availableScreens(false).split(", ")) {
            assertTrue(screen, OpenScreenTool.isScreenOffered(screen, false));
        }
    }
}
