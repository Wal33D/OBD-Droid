package com.obddroid.link;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Setting {@code elm_cmd_disable}: an entry is a command stem, matched with its hex parameter (spec 11). */
public class LinkOptionsTest {

    private static LinkOptions disabling(String... stems) {
        LinkOptions.Builder b = LinkOptions.builder();
        for (String stem : stems) {
            b.disableCommand(stem);
        }
        return b.build();
    }

    @Test
    public void stemDisablesTheCommandWithItsParameter() {
        LinkOptions o = disabling("ATE", "ATL", "ATH");
        assertTrue(o.isDisabled("ATE0"));
        assertTrue(o.isDisabled("ATE1"));
        assertTrue(o.isDisabled("ATL0"));
        assertTrue(o.isDisabled("ATH0"));
        assertTrue(o.isDisabled("ATH1"));
    }

    @Test
    public void atspDisablesEveryProtocolChoice() {
        LinkOptions o = disabling("ATSP");
        assertTrue(o.isDisabled("ATSP6"));
        assertTrue(o.isDisabled("ATSP0"));
        assertTrue(o.isDisabled("ATSP"));
        assertTrue(o.isDisabled("ATSPA6"));
    }

    @Test
    public void atsDisablesSpacesOnlyNotLongerCommands() {
        LinkOptions o = disabling("ATS");
        assertTrue(o.isDisabled("ATS0"));
        assertTrue(o.isDisabled("ATS1"));
        assertFalse(o.isDisabled("ATSP6"));
        assertFalse(o.isDisabled("ATSH7E0"));
        assertFalse(o.isDisabled("ATST32"));
        assertFalse(o.isDisabled("ATSHDB33F1"));
    }

    @Test
    public void adaptiveTimingStemDisablesAllModes() {
        LinkOptions o = disabling("ATAT");
        assertTrue(o.isDisabled("ATAT0"));
        assertTrue(o.isDisabled("ATAT1"));
        assertTrue(o.isDisabled("ATAT2"));
    }

    @Test
    public void hexParametersAreMatched() {
        LinkOptions o = disabling("ATSH", "ATCRA", "ATST");
        assertTrue(o.isDisabled("ATSH7E0"));
        assertTrue(o.isDisabled("ATSHDA10F1"));
        assertTrue(o.isDisabled("ATCRA"));
        assertTrue(o.isDisabled("ATCRA18DAF110"));
        assertTrue(o.isDisabled("ATST32"));
    }

    @Test
    public void parameterlessStemsStillMatchExactly() {
        LinkOptions o = disabling("ATZ", "ATI", "ATDP");
        assertTrue(o.isDisabled("ATZ"));
        assertTrue(o.isDisabled("ATI"));
        assertTrue(o.isDisabled("ATDP"));
        assertFalse(o.isDisabled("ATDPN"));
        assertFalse(o.isDisabled("ATWS"));
    }

    @Test
    public void spacesAndCaseAreIgnoredOnBothSides() {
        LinkOptions o = disabling("at sp");
        assertTrue(o.isDisabled("AT SP 6"));
        assertTrue(o.isDisabled("atsp6"));
        assertFalse(disabling("ATE").isDisabled("ATL0"));
    }

    @Test
    public void blankEntryDisablesNothing() {
        LinkOptions o = disabling("", "  ");
        assertFalse(o.isDisabled("0100"));
        assertFalse(o.isDisabled("ATE0"));
    }

    @Test
    public void nothingDisabledByDefault() {
        LinkOptions o = LinkOptions.defaults();
        assertFalse(o.isDisabled("ATZ"));
        assertFalse(o.isDisabled("ATE0"));
    }
}
