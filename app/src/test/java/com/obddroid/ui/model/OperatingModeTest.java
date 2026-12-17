package com.obddroid.ui.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.logging.Level;

/** docs/ui-spec.md 2.1 and 2.2: the shared mode types, and the immersive and logging keys. */
public class OperatingModeTest {

    @Test
    public void onlyOfflineShowsDisconnected() {
        // UI-MAIN-01: "connect" in OFFLINE, "connected" in ONLINE, DEMO and FILE.
        assertFalse(OperatingMode.OFFLINE.showsConnected());
        assertTrue(OperatingMode.ONLINE.showsConnected());
        assertTrue(OperatingMode.DEMO.showsConnected());
        assertTrue(OperatingMode.FILE.showsConnected());
    }

    @Test
    public void viewModesAreTheFiveOfTheSpec() {
        assertEquals(5, DataViewMode.values().length);
        assertEquals(DataViewMode.HEADUP, DataViewMode.valueOf("HEADUP"));
    }

    @Test
    public void logLevelReadsNamesInAnyCaseAndFallsBackToInfo() {
        assertEquals(Level.FINE, UiPreferences.logLevel("fine"));
        assertEquals(Level.OFF, UiPreferences.logLevel("OFF"));
        assertEquals(Level.ALL, UiPreferences.logLevel(" all "));
        assertEquals(Level.INFO, UiPreferences.logLevel(null));
        assertEquals(Level.INFO, UiPreferences.logLevel(""));
        assertEquals(Level.INFO, UiPreferences.logLevel("loud"));
    }

    @Test
    public void readersHandleMissingPreferences() {
        assertFalse(UiPreferences.immersive(null));
        assertTrue(UiPreferences.autoReconnect(null));
    }
}
