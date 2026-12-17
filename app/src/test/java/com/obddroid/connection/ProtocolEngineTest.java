package com.obddroid.connection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ProtocolEngineTest {

    @Test
    public void debugBuildsFollowTheSetting() {
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference("new", true));
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference(" NEW ", true));
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.fromPreference("legacy", true));
    }

    @Test
    public void legacyIsTheDefault() {
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.fromPreference(null, true));
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.fromPreference("", true));
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.fromPreference("other", true));
    }

    @Test
    public void releaseBuildsIgnoreTheSetting() {
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.fromPreference("new", false));
    }

    @Test
    public void preferenceValuesMatchTheSettingsResource() {
        assertEquals("legacy", ProtocolEngine.LEGACY.prefValue());
        assertEquals("new", ProtocolEngine.NEW.prefValue());
    }

    @Test
    public void mediumOrdinalsStayWhereTheStoredPreferenceExpectsThem() {
        // comm_medium stores the ordinal; CommService.MEDIUM had this order.
        assertEquals(0, ConnectionMedium.BLUETOOTH.ordinal());
        assertEquals(1, ConnectionMedium.USB.ordinal());
        assertEquals(2, ConnectionMedium.NETWORK.ordinal());
    }
}
