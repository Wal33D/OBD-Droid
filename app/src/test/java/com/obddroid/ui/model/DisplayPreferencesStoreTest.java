package com.obddroid.ui.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** docs/ui-spec.md 2.4: the display preferences store, its key form and the scale range. */
public class DisplayPreferencesStoreTest {

    private static final ValueKey RPM = ValueKey.of(0x01, 0x0C, "rpm");
    private static final ValueKey TEMP_ECU = new ValueKey(0x01, 0x05, "temp", 0x7E8);

    private final DisplayPreferencesStore.Backend backend = DisplayPreferencesStore.memoryBackend();
    private final DisplayPreferencesStore store = new DisplayPreferencesStore(backend);

    @Test
    public void nothingStoredGivesNone() {
        assertSame(DisplayPreferences.NONE, store.get(RPM));
        assertTrue(store.get(RPM).isEmpty());
    }

    @Test
    public void saveThenGetRoundTripsEveryField() {
        DisplayPreferences p = new DisplayPreferences(0x80FF8800, "  Engine  ", -100.5, 8000);
        store.save(RPM, p);
        DisplayPreferences back = store.get(RPM);
        assertEquals(p, back);
        assertEquals(Integer.valueOf(0x80FF8800), back.colour());
        assertEquals("Engine", back.label());
        assertEquals(-100.5, back.scaleMin(), 0);
        assertEquals(8000, back.scaleMax(), 0);
    }

    @Test
    public void keysAreKeptApartIncludingTheEcu() {
        store.save(ValueKey.of(0x01, 0x05, "temp"), DisplayPreferences.NONE.withLabel("any ECU"));
        store.save(TEMP_ECU, DisplayPreferences.NONE.withLabel("engine ECU"));
        assertEquals("any ECU", store.get(ValueKey.of(0x01, 0x05, "temp")).label());
        assertEquals("engine ECU", store.get(TEMP_ECU).label());
        assertTrue(store.get(RPM).isEmpty());
    }

    @Test
    public void resetAndSavingEmptyRemoveTheEntry() {
        store.save(RPM, DisplayPreferences.NONE.withLabel("x"));
        store.reset(RPM);
        assertNull(backend.get(DisplayPreferencesStore.entryName(RPM)));
        store.save(RPM, DisplayPreferences.NONE.withLabel("x"));
        store.save(RPM, DisplayPreferences.NONE);
        assertNull(backend.get(DisplayPreferencesStore.entryName(RPM)));
    }

    @Test
    public void listenersHearSaveAndResetAtOnce() {
        List<ValueKey> heard = new ArrayList<>();
        DisplayPreferencesStore.Listener l = heard::add;
        store.addListener(l);
        store.addListener(key -> {
            throw new IllegalStateException("a broken screen");
        });
        store.save(RPM, DisplayPreferences.NONE.withColour(0xFF000000));
        store.reset(TEMP_ECU);
        assertEquals(List.of(RPM, TEMP_ECU), heard);
        store.removeListener(l);
        store.reset(RPM);
        assertEquals(2, heard.size());
    }

    @Test
    public void invalidScaleIsRefusedAndNothingStored() {
        try {
            store.save(RPM, DisplayPreferences.NONE.withScale(10, 10));
            fail("equal ends accepted");
        } catch (IllegalArgumentException expected) {
            // refused
        }
        try {
            store.save(RPM, DisplayPreferences.NONE.withScale(10, 5));
            fail("min above max accepted");
        } catch (IllegalArgumentException expected) {
            // refused
        }
        assertTrue(store.get(RPM).isEmpty());
        assertTrue(DisplayPreferences.NONE.withScale(5, Double.NaN).hasValidScale());
    }

    @Test
    public void endsThatAreOneFloatNumberAreNotAValidScale() {
        // obd-n9t: the gauge takes float numbers; 100 and 100.000001 are the same one
        DisplayPreferences close = DisplayPreferences.NONE.withScale(100, 100.000001);
        assertFalse(close.hasValidScale());
        try {
            store.save(RPM, close);
            fail("ends that are one float number accepted");
        } catch (IllegalArgumentException expected) {
            // refused
        }
        assertTrue(store.get(RPM).isEmpty());
    }

    @Test
    public void damagedEntryReadsAsNone() {
        backend.put(DisplayPreferencesStore.entryName(RPM), "{not json");
        assertTrue(store.get(RPM).isEmpty());
        backend.put(DisplayPreferencesStore.entryName(RPM), "[1,2]");
        assertTrue(store.get(RPM).isEmpty());
        backend.put(DisplayPreferencesStore.entryName(RPM), "{\"colour\":\"red\",\"scaleMin\":\"low\",\"label\":\"ok\"}");
        DisplayPreferences p = store.get(RPM);
        assertNull(p.colour());
        assertTrue(Double.isNaN(p.scaleMin()));
        assertEquals("ok", p.label());
    }

    @Test
    public void labelFallsBackToTheDefinitionThenTheFallback() {
        ValueDefinition d = ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "rpm")
                .label("Engine speed").build();
        assertEquals("Engine speed", DisplayPreferences.NONE.labelFor(d, "rpm"));
        assertEquals("Revs", DisplayPreferences.NONE.withLabel("Revs").labelFor(d, "rpm"));
        assertEquals("rpm", DisplayPreferences.NONE.withLabel(" ").labelFor(null, "rpm"));
    }

    // ---- ValueKeys -----------------------------------------------------------------------------

    @Test
    public void keyStringsRoundTrip() {
        for (ValueKey k : List.of(RPM, TEMP_ECU, ValueKey.of(0x01, 0xF1A0, "accel_x"),
                ValueKey.of(0x02, 0x0C, "rpm"), new ValueKey(0x01, 0x0C, "a/b", 0x18))) {
            assertEquals(k, ValueKeys.parse(ValueKeys.format(k)));
        }
        assertEquals("01/0C/rpm", ValueKeys.format(RPM));
        assertEquals("01/05/temp@7E8", ValueKeys.format(TEMP_ECU));
    }

    @Test
    public void badKeyStringsAreRefused() {
        for (String bad : new String[] {null, "", "01", "01/0C", "01/0C/", "/0C/rpm", "zz/0C/rpm", "01//rpm"}) {
            assertNull(bad, ValueKeys.tryParse(bad));
        }
        assertEquals(List.of(RPM), ValueKeys.parseAll(List.of("junk", "01/0C/rpm")));
        assertEquals("rpm@", ValueKeys.parse("01/0C/rpm@").field());
    }

    // ---- ScaleRange ----------------------------------------------------------------------------

    @Test
    public void scaleUsesPreferencesThenDefinition() {
        ValueDefinition d = ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "rpm")
                .range(0, 16383.75).build();
        ScaleRange def = ScaleRange.of(DisplayPreferences.NONE, d);
        assertTrue(def.isFixed());
        assertEquals(0, def.min(), 0);
        assertEquals(16383.75, def.max(), 0);

        ScaleRange mixed = ScaleRange.of(DisplayPreferences.NONE.withScale(Double.NaN, 7000), d);
        assertEquals(0, mixed.min(), 0);
        assertEquals(7000, mixed.max(), 0);
        mixed.include(9000);
        assertEquals(7000, mixed.max(), 0);
    }

    @Test
    public void scaleIsDerivedWhenTheDefinitionHasNoUsableRange() {
        ValueDefinition zero = ValueDefinition.builder(ValueDefinition.Source.CUSTOM, 0x01, 0xF100, "boost")
                .range(0, 0).build();
        ScaleRange r = ScaleRange.of(null, zero);
        assertFalse(r.isFixed());
        assertFalse(r.isKnown());
        assertTrue(Double.isNaN(r.min()));
        r.include(Double.NaN);
        assertFalse(r.isKnown());
        r.include(50);
        assertTrue(r.isKnown());
        assertTrue(r.min() < 50 && r.max() > 50);
        r.include(20);
        r.include(80);
        assertEquals(20, r.min(), 0);
        assertEquals(80, r.max(), 0);
        assertFalse(ScaleRange.of(null, null).isFixed());
    }

    @Test
    public void aScaleIsDrawableWhenItsEndsAreApartAndFiniteAsFloatNumbers() {
        assertTrue(ScaleRange.drawable(0, 8000));
        assertTrue(ScaleRange.drawable(-40, 215));
        assertTrue(ScaleRange.drawable(100, Math.nextUp(100f)));

        assertFalse(ScaleRange.drawable(100, 100));
        assertFalse(ScaleRange.drawable(0, 0));
        assertFalse(ScaleRange.drawable(200, 100));
        assertFalse("one float number", ScaleRange.drawable(100, 100.000001));
        assertFalse(ScaleRange.drawable(Double.NaN, 100));
        assertFalse(ScaleRange.drawable(0, Double.NaN));
        assertFalse(ScaleRange.drawable(0, Double.POSITIVE_INFINITY));
        assertFalse("an end beyond the float range", ScaleRange.drawable(0, 1e39));
        assertFalse(ScaleRange.drawable(-1e39, 1e39));
        assertFalse(ScaleRange.drawable(1e39, 2e39));
        assertFalse("a width beyond the float range", ScaleRange.drawable(-3e38, 3e38));
    }

    @Test
    public void aStoredScaleWithEndsThatAreOneFloatNumberIsDerived() {
        // stored before the editor refused it (obd-n9t)
        backend.put(DisplayPreferencesStore.entryName(RPM), "{\"scaleMin\":100,\"scaleMax\":100.000001}");
        ValueDefinition d = ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "rpm")
                .range(0, 16383.75).build();

        ScaleRange r = ScaleRange.of(store.get(RPM), d);

        assertFalse(r.isFixed());
        assertFalse(r.isKnown());
        r.include(3000);
        assertTrue(r.min() < 3000 && r.max() > 3000);
    }

    @Test
    public void aDefinitionWithEndsThatAreOneFloatNumberHasNoUsableRange() {
        ValueDefinition d = ValueDefinition.builder(ValueDefinition.Source.CUSTOM, 0x01, 0xF100, "boost")
                .range(100, 100.000001).build();
        assertFalse(ScaleRange.of(null, d).isFixed());
    }

    @Test
    public void aDerivedRangeOfNearlyEqualValuesIsWidenedLikeOneValue() {
        ScaleRange r = ScaleRange.of(null, null);
        r.include(100);
        r.include(100.000001);
        assertTrue((float) r.min() < (float) r.max());
        assertEquals(90, r.min(), 1e-3);
        assertEquals(110, r.max(), 1e-3);
        r.include(101);
        assertEquals(100, r.min(), 0);
        assertEquals(101, r.max(), 0);
    }
}
