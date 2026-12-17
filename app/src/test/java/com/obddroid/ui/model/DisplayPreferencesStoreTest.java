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
}
