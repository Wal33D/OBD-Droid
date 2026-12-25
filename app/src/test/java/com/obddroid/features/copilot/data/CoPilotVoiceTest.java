package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** obd-onc: a spoken reply uses the voice chosen in settings, and alloy when none is usable. */
public class CoPilotVoiceTest {

    @Test
    public void everyOfferedVoiceIsUsedAsStored() {
        for (String voice : new String[] {"alloy", "echo", "fable", "onyx", "nova", "shimmer"}) {
            assertEquals(voice, CoPilotSettings.voiceOrDefault(voice));
        }
    }

    @Test
    public void nothingStoredOrBlankMeansAlloy() {
        assertEquals("alloy", CoPilotSettings.voiceOrDefault(null));
        assertEquals("alloy", CoPilotSettings.voiceOrDefault(""));
        assertEquals("alloy", CoPilotSettings.voiceOrDefault("  "));
    }

    @Test
    public void aVoiceTheSettingsScreenDoesNotOfferMeansAlloy() {
        assertEquals("alloy", CoPilotSettings.voiceOrDefault("robot"));
        assertEquals("alloy", CoPilotSettings.voiceOrDefault("Nova"));
    }
}
