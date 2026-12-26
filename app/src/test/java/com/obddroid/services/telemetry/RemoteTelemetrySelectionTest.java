package com.obddroid.services.telemetry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.obddroid.R;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.link.Clock;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.ValueKeys;
import com.obddroid.ui.settings.ValueChoices;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** Which values Remote Telemetry shares, and the move off old-engine item keys (obd-t96). */
public class RemoteTelemetrySelectionTest {

    private final ValueStore store = new ValueStore(PidTable.standard(), Clock.SYSTEM);

    private static Set<String> set(String... entries) {
        return new LinkedHashSet<>(Arrays.asList(entries));
    }

    @Test
    public void emptySelectionSharesEverything() {
        ValueKey rpm = new ValueKey(0x01, 0x0C, "value", 0x7E8);
        assertTrue(RemoteTelemetrySelection.isShared(Collections.emptySet(), "0C_VALUE", rpm));
        assertTrue(RemoteTelemetrySelection.isShared(null, "0C_VALUE", rpm));
    }

    @Test
    public void selectionMatchesTheValueKeyWhateverTheEcu() {
        Set<String> selected = set("01/0C/value");
        assertTrue(RemoteTelemetrySelection.isShared(selected, "0C_VALUE",
                new ValueKey(0x01, 0x0C, "value", 0x7E8)));
        assertTrue(RemoteTelemetrySelection.isShared(selected, null, ValueKey.of(0x01, 0x0C, "value")));
        assertFalse(RemoteTelemetrySelection.isShared(selected, "0D_VALUE",
                new ValueKey(0x01, 0x0D, "value", 0x7E8)));
    }

    @Test
    public void selectionMatchesTheMnemonic() {
        assertTrue(RemoteTelemetrySelection.isShared(set("RPM"), "RPM", ValueKey.of(0x01, 0x0C, "value")));
        assertFalse(RemoteTelemetrySelection.isShared(set("RPM"), "SPEED", ValueKey.of(0x01, 0x0D, "value")));
    }

    @Test
    public void oldItemKeyMatchesNothing() {
        // the bug: the old picker saved 0C.0.0, which names no value
        assertFalse(RemoteTelemetrySelection.isShared(set("0C.0.0"), "0C_VALUE",
                ValueKey.of(0x01, 0x0C, "value")));
    }

    @Test
    public void choicesAreValueKeysTheMatchAccepts() {
        for (ValueDefinition d : RemoteTelemetrySelection.choices(store)) {
            String key = ValueKeys.format(d.key());
            assertEquals(d.key(), ValueKeys.parse(key));
            assertTrue(key, RemoteTelemetrySelection.isShared(set(key), null,
                    new ValueKey(d.service(), d.pid(), d.field(), 0x7E8)));
        }
        assertFalse(RemoteTelemetrySelection.choices(store).isEmpty());
    }

    @Test
    public void migrateTurnsOldItemKeysIntoTheirPidsFields() {
        Set<String> migrated = RemoteTelemetrySelection.migrate(set("0C.0.0", "03.1.0", "01/05/value"), store);
        assertEquals(new HashSet<>(Arrays.asList("01/0C/value", "01/03/system1", "01/03/system2", "01/05/value")),
                migrated);
        for (String key : migrated) {
            assertTrue(key, ValueKeys.tryParse(key) != null);
        }
    }

    @Test
    public void migrateDropsOldKeysForUnknownPidsAndKeepsOtherEntries() {
        assertEquals(set("RPM"), RemoteTelemetrySelection.migrate(set("FE.0.0", "RPM"), store));
    }

    @Test
    public void migrateLeavesCurrentSelectionsAlone() {
        Set<String> current = set("01/0C/value", "RPM");
        assertSame(current, RemoteTelemetrySelection.migrate(current, store));
        Set<String> empty = Collections.emptySet();
        assertSame(empty, RemoteTelemetrySelection.migrate(empty, store));
    }

    // ---- a selection with nothing left to share (obd-0bkq) ---------------------------------

    private static final String SETTING = RemoteTelemetryManager.PREF_SELECTED_ITEMS;

    private final MemoryPreferences settings = new MemoryPreferences();

    /** What one start of sharing reads from the settings. */
    private Set<String> start() {
        return RemoteTelemetrySelection.load(settings, store);
    }

    private int sharedCount(Set<String> selected) {
        int n = 0;
        for (ValueDefinition d : RemoteTelemetrySelection.choices(store)) {
            if (RemoteTelemetrySelection.isShared(selected, d.mnemonic(), d.key())) {
                n++;
            }
        }
        return n;
    }

    @Test
    public void onlyUnknownOldKeysShareNothingAlsoAfterASecondStart() {
        settings.with(SETTING, set("6B.0.0", "FE.1.0"));
        for (int i = 1; i <= 2; i++) {
            Set<String> selected = start();
            assertEquals("start " + i, 0, sharedCount(selected));
            assertFalse("start " + i, RemoteTelemetrySelection.isShared(selected, "05_VALUE",
                    new ValueKey(0x01, 0x05, "value", 0x7E8)));
            assertEquals("start " + i, R.string.remote_telemetry_status_choose_again,
                    RemoteTelemetryManager.startedMessage(selected));
        }
        assertEquals("saved once", 1, settings.writes);
    }

    @Test
    public void aMixOfOldKeysSharesTheKnownOnesOnly() {
        settings.with(SETTING, set("6B.0.0", "05.0.0"));
        for (int i = 1; i <= 2; i++) {
            Set<String> selected = start();
            assertEquals(set("01/05/value"), selected);
            assertEquals(1, sharedCount(selected));
            assertEquals(R.string.remote_telemetry_status_waiting_for_data,
                    RemoteTelemetryManager.startedMessage(selected));
        }
    }

    @Test
    public void anEmptyOrMissingSelectionStillSharesEverything() {
        int all = RemoteTelemetrySelection.choices(store).size();
        assertEquals(all, sharedCount(start()));
        settings.with(SETTING, Collections.<String>emptySet());
        assertEquals(all, sharedCount(start()));
        assertEquals(all, sharedCount(start()));
        assertEquals(R.string.remote_telemetry_status_waiting_for_data,
                RemoteTelemetryManager.startedMessage(start()));
        assertEquals(0, settings.writes);
    }

    @Test
    public void theMarkerMatchesNoValueWhateverItsMnemonic() {
        assertFalse(RemoteTelemetrySelection.isShared(set(RemoteTelemetrySelection.CHOOSE_AGAIN),
                RemoteTelemetrySelection.CHOOSE_AGAIN, ValueKey.of(0x01, 0x05, "value")));
    }

    @Test
    public void choosingValuesOnTheSettingsScreenDropsTheMarker() {
        settings.with(SETTING, set("6B.0.0"));
        Set<String> selected = start();
        ValueChoices choices = ValueChoices.of(store);
        assertTrue(choices.selection(selected).isEmpty());
        assertEquals(set("01/05/value"), choices.toSaved(set("01/05/value"), selected));
    }
}
