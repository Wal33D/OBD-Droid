package com.obddroid.ui.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.value.ValueKey;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

/** docs/ui-spec.md 2.5 and 3.6: UI-DISP-04, UI-DISP-05 (UI-HLP-03 points here). */
public class ValuePaletteTest {

    private static final ValueKey RPM = ValueKey.of(0x01, 0x0C, "rpm");
    private static final ValueKey SPEED = ValueKey.of(0x01, 0x0D, "speed");

    @Test
    public void uiDisp04_paletteHasAtLeastTwelveDistinctOpaqueColours() {
        int[] colours = ValuePalette.colours();
        assertTrue("palette size " + colours.length, colours.length >= 12);
        Set<Integer> distinct = new HashSet<>();
        for (int c : colours) {
            distinct.add(c);
            assertEquals("opaque", 0xFF, c >>> 24);
        }
        assertEquals(colours.length, distinct.size());
        assertEquals(colours.length, ValuePalette.size());
    }

    @Test
    public void uiDisp04_paletteColoursAreLightEnoughForTheDarkBackground() {
        for (int c : ValuePalette.colours()) {
            int r = (c >> 16) & 0xFF;
            int g = (c >> 8) & 0xFF;
            int b = c & 0xFF;
            double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            assertTrue(String.format("#%08X too dark (%.0f)", c, luma), luma >= 110);
        }
    }

    @Test
    public void uiDisp04_sameKeySameColourAcrossRuns() {
        // Pinned: a change here means every user's colours move. FNV-1a of the stored key form.
        assertEquals(8, ValuePalette.paletteIndexFor(RPM));
        assertEquals(7, ValuePalette.paletteIndexFor(SPEED));
        assertEquals(7, ValuePalette.paletteIndexFor(ValueKey.of(0x01, 0x05, "temp")));
        assertEquals(3, ValuePalette.paletteIndexFor(new ValueKey(0x01, 0x05, "temp", 0x7E8)));
        assertEquals(1, ValuePalette.paletteIndexFor(ValueKey.of(0x01, 0xF100, "gps_speed")));
    }

    @Test
    public void uiDisp04_sameKeySameColourAcrossInstancesAndEqualKeys() {
        ValuePalette a = new ValuePalette(null);
        ValuePalette b = new ValuePalette(new DisplayPreferencesStore(DisplayPreferencesStore.memoryBackend()));
        assertEquals(a.colourFor(RPM), b.colourFor(ValueKey.of(0x01, 0x0C, "rpm")));
        assertEquals(ValuePalette.paletteColourFor(RPM), a.colourFor(RPM));
    }

    @Test
    public void uiDisp04_keysSpreadOverThePalette() {
        Set<Integer> used = new HashSet<>();
        for (int pid = 0x04; pid < 0x04 + 64; pid++) {
            used.add(ValuePalette.paletteIndexFor(ValueKey.of(0x01, pid, "value")));
        }
        assertTrue("indexes used: " + used.size(), used.size() >= ValuePalette.size() * 3 / 4);
    }

    @Test
    public void uiDisp05_storedColourOverridesThePalette() {
        DisplayPreferencesStore store = new DisplayPreferencesStore(DisplayPreferencesStore.memoryBackend());
        ValuePalette palette = new ValuePalette(store);
        int chosen = 0xFF123456;
        assertNotEquals(chosen, palette.colourFor(RPM));

        store.save(RPM, DisplayPreferences.NONE.withColour(chosen));
        assertEquals(chosen, palette.colourFor(RPM));
        // Another palette over the same store (another screen) sees it too.
        assertEquals(chosen, new ValuePalette(store).colourFor(RPM));
        // Other values keep their palette colour.
        assertEquals(ValuePalette.paletteColourFor(SPEED), palette.colourFor(SPEED));

        store.reset(RPM);
        assertEquals(ValuePalette.paletteColourFor(RPM), palette.colourFor(RPM));
    }

    @Test
    public void uiDisp05_colourWithoutOtherPreferencesStillOverrides() {
        DisplayPreferencesStore store = new DisplayPreferencesStore(DisplayPreferencesStore.memoryBackend());
        store.save(SPEED, new DisplayPreferences(0xFF00FF00, "Road speed", 0, 200));
        store.save(SPEED, store.get(SPEED).withLabel(null).withScale(Double.NaN, Double.NaN));
        assertEquals(0xFF00FF00, new ValuePalette(store).colourFor(SPEED));
    }

    @Test
    public void stableHashIsFnv1a() {
        assertEquals(0x811C9DC5, ValuePalette.stableHash(""));
        assertEquals(0xE40C292C, ValuePalette.stableHash("a"));
    }
}
