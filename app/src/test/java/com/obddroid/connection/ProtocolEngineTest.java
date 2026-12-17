package com.obddroid.connection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ProtocolEngineTest {

    @Test
    public void debugBuildsFollowTheSetting() {
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference("new", true));
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.fromPreference("legacy", true));
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.fromPreference(" LEGACY ", true));
    }

    @Test
    public void newIsTheDefault() {
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference(null, true));
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference("", true));
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference("other", true));
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference(null, false));
    }

    @Test
    public void releaseBuildsNeverRunTheLegacyEngine() {
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference("legacy", false));
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.fromPreference("new", false));
        assertEquals(ProtocolEngine.NEW, ProtocolEngine.forBuild(ProtocolEngine.LEGACY, false));
        assertEquals(ProtocolEngine.LEGACY, ProtocolEngine.forBuild(ProtocolEngine.LEGACY, true));
    }

    @Test
    public void settingUsesTheNewKey() {
        // the old key holds a "legacy" the preference framework wrote on debug installs
        assertEquals("protocol_engine_debug", ProtocolEngine.PREF_KEY);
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
