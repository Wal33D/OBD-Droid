package com.obddroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.legacybridge.LinkSettings;
import com.obddroid.link.LinkOptions;
import com.obddroid.ui.activities.SettingsActivity;
import com.obddroid.ui.settings.AppSettingsActivity;
import com.obddroid.ui.settings.SettingDefinition;
import com.obddroid.ui.settings.SettingsCatalog;

import org.junit.Test;

/** The setting "Reply timing", from the choice on the settings screen to the connection (obd-2apk). */
public class ReplyTimingSettingTest {

    private static final String KEY = "adaptive_timing_mode";

    private static LinkOptions.AdaptiveTiming connectionTiming(MemoryPreferences prefs) {
        return LinkSettings.fromPreferences(prefs).adaptiveTiming();
    }

    @Test
    public void everyChoiceOfTheSettingsScreenReachesTheConnection() {
        SettingDefinition setting = SettingsCatalog.find(KEY);
        assertFalse(setting.choiceValues().isEmpty());
        for (String choice : setting.choiceValues()) {
            assertEquals(choice, connectionTiming(new MemoryPreferences().with(KEY, choice)).name());
        }
    }

    @Test
    public void aChoiceOfTheOldScreenIsShownOnTheNewOneAndKeepsItsTiming() {
        assertCarriedOver("ELM_AT1", LinkOptions.AdaptiveTiming.ADAPTER);
        assertCarriedOver("ELM_AT2", LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE);
        assertCarriedOver("SOFTWARE", LinkOptions.AdaptiveTiming.APP);
        assertCarriedOver("unknown", LinkOptions.AdaptiveTiming.OFF);
    }

    private static void assertCarriedOver(String stored, LinkOptions.AdaptiveTiming expected) {
        MemoryPreferences prefs = new MemoryPreferences().with(KEY, stored);
        assertEquals(stored, expected, connectionTiming(prefs));

        ObdDroidApplication.carryOverSettings(AppSettingsActivity.class, prefs);
        assertNotNull(stored, SettingsCatalog.find(KEY).choice(prefs.getString(KEY, null)));
        assertEquals(stored, expected, connectionTiming(prefs));
        assertEquals(stored, 1, prefs.writes);

        ObdDroidApplication.carryOverSettings(AppSettingsActivity.class, prefs);
        assertEquals(stored + ": carried over once", 1, prefs.writes);
    }

    @Test
    public void aChoiceOfTheNewScreenAndNoChoiceAreLeftAlone() {
        for (String choice : SettingsCatalog.find(KEY).choiceValues()) {
            MemoryPreferences prefs = new MemoryPreferences().with(KEY, choice);
            ObdDroidApplication.carryOverSettings(AppSettingsActivity.class, prefs);
            assertEquals(choice, prefs.getString(KEY, null));
            assertEquals(0, prefs.writes);
        }
        MemoryPreferences none = new MemoryPreferences();
        ObdDroidApplication.carryOverSettings(AppSettingsActivity.class, none);
        assertFalse(none.contains(KEY));
    }

    @Test
    public void theOldScreenKeepsItsOwnNames() {
        MemoryPreferences prefs = new MemoryPreferences().with(KEY, "ELM_AT1");
        ObdDroidApplication.carryOverSettings(SettingsActivity.class, prefs);
        assertEquals("ELM_AT1", prefs.getString(KEY, null));
    }
}
