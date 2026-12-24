package com.obddroid.connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.Clock;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.ValueKeys;
import com.obddroid.ui.settings.SettingKeys;
import com.obddroid.ui.settings.ValueChoices;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** Reading the setting "Values to read" (obd-9af; docs/protocol-spec.md 11, docs/ui-spec.md 3.2). */
public class LiveSelectionTest {

    private static final int SERVICE_01 = 0x01;
    private static final String RPM = "01/0C/value";
    private static final String SPEED = "01/0D/value";

    private final ValueStore store = new ValueStore(PidTable.standard(), Clock.SYSTEM);

    private static Set<String> set(String... entries) {
        return new LinkedHashSet<>(Arrays.asList(entries));
    }

    private static ValueKey key(int pid) {
        return ValueKey.of(SERVICE_01, pid, "value");
    }

    @Test
    public void theSettingsKeyIsTheOneTheSettingsScreenSaves() {
        assertEquals("data_items", LiveSelection.PREF_KEY);
        assertEquals(LiveSelection.PREF_KEY, SettingKeys.DATA_ITEMS);
    }

    @Test
    public void noSavedSelectionAndAnEmptyOneMeanEveryValue() {
        for (LiveSelection all : new LiveSelection[] {
                LiveSelection.all(), LiveSelection.of(null, store),
                LiveSelection.of(Collections.<String>emptySet(), store)}) {
            assertTrue(all.isAll());
            assertTrue(all.includes(store, key(0x0C)));
            assertTrue(all.includes(store, ValueKey.of(SERVICE_01, 0xF1FF, "never defined")));
            assertTrue(all.includes(store.definition(SERVICE_01, 0x0D, "value")));
        }
        assertSame(LiveSelection.all(), LiveSelection.of(null, store));
    }

    @Test
    public void aSavedSelectionIncludesOnlyTheValuesItNames() {
        LiveSelection onlyRpm = LiveSelection.of(set(RPM), store);
        assertFalse(onlyRpm.isAll());
        assertTrue(onlyRpm.includes(store, key(0x0C)));
        assertTrue(onlyRpm.includes(store.definition(SERVICE_01, 0x0C, "value")));
        assertFalse(onlyRpm.includes(store, key(0x0D)));
        assertFalse(onlyRpm.includes(store.definition(SERVICE_01, 0x0D, "value")));
        assertEquals(Collections.singleton(0x0C), onlyRpm.pids(store, SERVICE_01));
    }

    @Test
    public void theEcuThatSentAValueDoesNotMatter() {
        LiveSelection onlyRpm = LiveSelection.of(set(RPM), store);
        assertTrue(onlyRpm.includes(store, new ValueKey(SERVICE_01, 0x0C, "value", 0x7E8)));
        assertFalse(onlyRpm.includes(store, new ValueKey(SERVICE_01, 0x0D, "value", 0x7E8)));
    }

    @Test
    public void aPidIsAskedForWhenAnyOfItsFieldsIsChosen() {
        // PID 03 has two fields (fuel system 1 and 2)
        LiveSelection chosen = LiveSelection.of(set("01/03/system2", SPEED), store);
        assertEquals(new HashSet<>(Arrays.asList(0x03, 0x0D)), chosen.pids(store, SERVICE_01));
        assertTrue(chosen.includes(store, ValueKey.of(SERVICE_01, 0x03, "system2")));
        assertFalse(chosen.includes(store, ValueKey.of(SERVICE_01, 0x03, "system1")));
    }

    @Test
    public void aMnemonicChoosesItsValue() {
        String mnemonic = store.definition(SERVICE_01, 0x0C, "value").mnemonic();
        LiveSelection chosen = LiveSelection.of(set(mnemonic), store);
        assertTrue(chosen.includes(store, key(0x0C)));
        assertFalse(chosen.includes(store, key(0x0D)));
        assertEquals(Collections.singleton(0x0C), chosen.pids(store, SERVICE_01));
    }

    @Test
    public void anOldEngineItemKeyChoosesEveryFieldOfItsPid() {
        LiveSelection chosen = LiveSelection.of(set("03.1.0", "0D.0.0"), store);
        assertTrue(chosen.includes(store, ValueKey.of(SERVICE_01, 0x03, "system1")));
        assertTrue(chosen.includes(store, ValueKey.of(SERVICE_01, 0x03, "system2")));
        assertTrue(chosen.includes(store, key(0x0D)));
        assertFalse(chosen.includes(store, key(0x0C)));
        assertEquals(new HashSet<>(Arrays.asList(0x03, 0x0D)), chosen.pids(store, SERVICE_01));
    }

    @Test
    public void aSelectionThatNamesNoKnownValueChoosesNothing() {
        for (LiveSelection none : new LiveSelection[] {
                LiveSelection.of(set("junk"), store), LiveSelection.of(set("FE.0.0"), store)}) {
            assertFalse(none.isAll());
            assertFalse(none.includes(store, key(0x0C)));
            assertTrue(none.pids(store, SERVICE_01).isEmpty());
        }
    }

    @Test
    public void customAndSensorValuesAreChosenLikeAnyOther() {
        ValueDefinition boost = ValueDefinition.builder(ValueDefinition.Source.CUSTOM, SERVICE_01, 0xF180, "value")
                .label("Boost").mnemonic("custom_boost").build();
        ValueDefinition latitude = ValueDefinition.builder(ValueDefinition.Source.SENSOR, SERVICE_01, 0xF100,
                "gps_latitude").label("Latitude").mnemonic("gps_latitude").build();
        store.register(boost);
        store.register(latitude);

        LiveSelection chosen = LiveSelection.of(set(RPM, "01/F180/value"), store);
        assertTrue(chosen.includes(boost));
        assertTrue(chosen.includes(store, boost.key()));
        assertFalse(chosen.includes(latitude));
        assertFalse(chosen.includes(store, latitude.key()));
        assertEquals(new HashSet<>(Arrays.asList(0x0C, 0xF180)), chosen.pids(store, SERVICE_01));
    }

    /** The link and the list read a saved selection exactly as the settings screen shows it. */
    @Test
    public void theSelectionIsTheOneTheSettingsListShows() {
        String mnemonic = store.definition(SERVICE_01, 0x05, "value").mnemonic();
        for (Set<String> saved : Arrays.asList(null, set(), set(RPM), set(RPM, SPEED), set(mnemonic, "0C.0.0"),
                set("03.1.0"), set("junk"), set(RPM, "01/F1FF/gone"))) {
            ValueChoices choices = ValueChoices.of(store);
            Set<String> ticked = choices.selection(saved);
            LiveSelection selection = LiveSelection.of(saved, store);
            for (ValueChoices.Choice c : choices.choices()) {
                assertEquals(saved + " " + c.key(), ticked.contains(c.key()),
                        selection.includes(store, ValueKeys.parse(c.key())));
            }
            assertEquals(String.valueOf(saved), choices.isAll(saved), selection.isAll());
        }
    }

    /** A sensor's values join a saved selection the first time the sensor is switched on (obd-0d4). */
    @Test
    public void aSensorsValuesAreAddedToASavedSelectionOnce() {
        Set<String> handedOut = Collections.unmodifiableSet(set(RPM));
        MemoryPreferences preferences = new MemoryPreferences().with(LiveSelection.PREF_KEY, handedOut);
        ValueKey x = ValueKey.of(SERVICE_01, 0xF120, "acc_x");
        ValueKey y = ValueKey.of(SERVICE_01, 0xF121, "acc_y");

        assertTrue(LiveSelection.offerOnce(preferences, "offered", Arrays.asList(x, y)));

        assertEquals(set(RPM, "01/F120/acc_x", "01/F121/acc_y"),
                preferences.getStringSet(LiveSelection.PREF_KEY, null));
        assertTrue(preferences.getBoolean("offered", false));
        assertEquals(1, preferences.writes);
        assertEquals(set(RPM), handedOut);

        // The user unticks one; the next switch-on leaves the selection alone
        preferences.edit().putStringSet(LiveSelection.PREF_KEY, set(RPM, "01/F121/acc_y")).apply();
        assertFalse(LiveSelection.offerOnce(preferences, "offered", Arrays.asList(x, y)));
        assertEquals(set(RPM, "01/F121/acc_y"), preferences.getStringSet(LiveSelection.PREF_KEY, null));
        assertEquals(2, preferences.writes);
    }

    @Test
    public void withoutASavedSelectionNothingIsAddedAndTheSensorIsNotMarked() {
        ValueKey x = ValueKey.of(SERVICE_01, 0xF120, "acc_x");
        for (MemoryPreferences preferences : new MemoryPreferences[] {
                new MemoryPreferences(),
                new MemoryPreferences().with(LiveSelection.PREF_KEY, set()),
                // Not a set: unreadable, read as every value
                new MemoryPreferences().with(LiveSelection.PREF_KEY, "junk")}) {
            assertFalse(LiveSelection.offerOnce(preferences, "offered", Collections.singleton(x)));
            assertEquals(0, preferences.writes);
            assertFalse(preferences.contains("offered"));
            assertTrue(LiveSelection.load(preferences, store).isAll());
        }

        // The first switch-on after the user saves a selection adds the values
        MemoryPreferences preferences = new MemoryPreferences();
        assertFalse(LiveSelection.offerOnce(preferences, "offered", Collections.singleton(x)));
        preferences.edit().putStringSet(LiveSelection.PREF_KEY, set(RPM)).apply();
        assertTrue(LiveSelection.offerOnce(preferences, "offered", Collections.singleton(x)));
        assertTrue(LiveSelection.load(preferences, store).includes(store, x));
    }
}
