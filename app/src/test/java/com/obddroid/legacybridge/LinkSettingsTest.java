package com.obddroid.legacybridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.link.LinkOptions;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.obd.ElmProt;
import com.obddroid.ui.settings.SettingsCatalog;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** The app's stored adapter settings as the new engine's options. */
public class LinkSettingsTest {

    @Test
    public void unsetSettingsAreTheAppsDefaults() {
        LinkOptions o = LinkSettings.toOptions(null, null, null, false, null, null);
        assertEquals(LinkOptions.AdaptiveTiming.OFF, o.adaptiveTiming());
        assertTrue(o.customInitCommands().isEmpty());
        assertFalse(o.isDisabled("ATZ"));
        assertEquals(0, o.resetOnErrorCount());
        assertNull(o.preferredProtocol());
        assertEquals(3, o.dataDisableMax());
    }

    @Test
    public void timingModesByStoredName() {
        assertEquals(LinkOptions.AdaptiveTiming.OFF, LinkSettings.timing("OFF"));
        assertEquals(LinkOptions.AdaptiveTiming.ADAPTER, LinkSettings.timing("ELM_AT1"));
        assertEquals(LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE, LinkSettings.timing("ELM_AT2"));
        assertEquals(LinkOptions.AdaptiveTiming.APP, LinkSettings.timing("SOFTWARE"));
        assertEquals(LinkOptions.AdaptiveTiming.OFF, LinkSettings.timing("bogus"));
    }

    /** The old main screen looks the stored name up at every start; a name it does not know throws. */
    @Test
    public void theOldEngineKnowsEveryStoredTimingName() {
        for (String choice : SettingsCatalog.find(LinkSettings.ADAPTIVE_TIMING).choiceValues()) {
            assertOldEngineRuns(choice, LinkOptions.AdaptiveTiming.valueOf(choice));
        }
        for (ElmProt.AdaptTimingMode mode : ElmProt.AdaptTimingMode.values()) {
            assertEquals(mode.toString(), LinkSettings.oldTimingName(stored(mode.toString())));
        }
        assertOldEngineRuns("bogus", LinkOptions.AdaptiveTiming.OFF);
        assertOldEngineRuns(null, LinkOptions.AdaptiveTiming.OFF);
    }

    private static void assertOldEngineRuns(String stored, LinkOptions.AdaptiveTiming expected) {
        ElmProt.AdaptTimingMode mode = ElmProt.AdaptTimingMode.valueOf(LinkSettings.oldTimingName(stored(stored)));
        assertEquals(expected, LinkSettings.timing(mode.toString()));
    }

    private static MemoryPreferences stored(String timing) {
        MemoryPreferences prefs = new MemoryPreferences();
        return timing == null ? prefs : prefs.with(LinkSettings.ADAPTIVE_TIMING, timing);
    }

    @Test
    public void protocolListPositionIsTheElmProtocolNumber() {
        assertNull(LinkSettings.protocol("0"));
        assertEquals(ElmProtocol.J1850_PWM, LinkSettings.protocol("1"));
        assertEquals(ElmProtocol.ISO_15765_4_CAN_11_500, LinkSettings.protocol("6"));
        assertEquals(ElmProtocol.SAE_J1939_CAN_29_250, LinkSettings.protocol("10"));
        assertEquals(ElmProtocol.USER2_CAN, LinkSettings.protocol("12"));
        assertNull(LinkSettings.protocol("13"));
        assertNull(LinkSettings.protocol("-1"));
        assertNull(LinkSettings.protocol("x"));
    }

    @Test
    public void storedValuesBecomeOptions() {
        LinkOptions o = LinkSettings.toOptions("ELM_AT2", "ATSH7E0\n\n  ATCAF1 \n",
                Arrays.asList("ATLP", "", "at i"), true, "6", "5");
        assertEquals(LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE, o.adaptiveTiming());
        assertEquals(Arrays.asList("ATSH7E0", "ATCAF1"), o.customInitCommands());
        assertTrue(o.isDisabled("ATLP"));
        assertTrue(o.isDisabled("ATI"));
        assertFalse(o.isDisabled("ATZ"));
        assertEquals(1, o.resetOnErrorCount());
        assertEquals(ElmProtocol.ISO_15765_4_CAN_11_500, o.preferredProtocol());
        assertEquals(5, o.dataDisableMax());
    }

    @Test
    public void unreadableNumbersFallBack() {
        LinkOptions o = LinkSettings.toOptions(null, "", Collections.emptySet(), false, "auto", "many");
        assertNull(o.preferredProtocol());
        assertEquals(3, o.dataDisableMax());
    }
}
