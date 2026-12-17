package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.R;

import org.junit.Test;

/** The main screen's toolbar entries (docs/ui-spec.md 3.1 and 4, UI-MAIN-01). */
public class HomeToolbarTest {

    @Test
    public void entriesUseTheIdsTheMenuControllerHandles() {
        int[] expected = {R.id.secure_connect_scan, R.id.disconnect, R.id.action_info, R.id.settings};
        assertEquals(expected.length, HomeToolbar.ENTRIES.size());
        for (int i = 0; i < expected.length; i++) {
            assertEquals("entry " + i, expected[i], HomeToolbar.ENTRIES.get(i).id);
        }
    }

    @Test
    public void connectShowsBeforeTheLinkStateIsKnownAndDisconnectWaits() {
        HomeToolbar.Entry connect = HomeToolbar.ENTRIES.get(0);
        HomeToolbar.Entry disconnect = HomeToolbar.ENTRIES.get(1);
        assertTrue(connect.shownFirst);
        assertFalse(disconnect.shownFirst);
        assertTrue(connect.onBar && disconnect.onBar);
    }

    @Test
    public void helpAndSettingsLiveInTheOverflow() {
        assertFalse(HomeToolbar.ENTRIES.get(2).onBar);
        assertFalse(HomeToolbar.ENTRIES.get(3).onBar);
        assertTrue(HomeToolbar.ENTRIES.get(2).shownFirst && HomeToolbar.ENTRIES.get(3).shownFirst);
    }
}
