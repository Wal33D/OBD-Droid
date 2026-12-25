package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.LiveSelection;
import com.obddroid.connection.MemoryPreferences;
import com.obddroid.link.Clock;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.telemetry.RemoteTelemetryManager;
import com.obddroid.services.telemetry.RemoteTelemetrySelection;
import com.obddroid.ui.model.DisplayPreferences;
import com.obddroid.ui.model.DisplayPreferencesStore;

import org.junit.Test;

import java.util.Set;

/** What goes with a deleted custom PID (obd-zwm): the choices saved under its number, no others. */
public class CustomPidSavedKeysTest {

    private static final int DELETED = 0xF181;
    private static final String DELETED_KEY = "01/F181/value";
    private static final String OTHER_KEY = "01/F180/value";
    private static final String REMOTE = RemoteTelemetryManager.PREF_SELECTED_ITEMS;

    private final MemoryPreferences settings = new MemoryPreferences();
    private final DisplayPreferencesStore display =
            new DisplayPreferencesStore(DisplayPreferencesStore.memoryBackend());

    private void remove() {
        CustomPidSavedKeys.remove(settings, display, DELETED);
    }

    @Test
    public void bothSelectionsLoseTheKeyAndKeepTheRest() {
        settings.with(LiveSelection.PREF_KEY, Set.of(OTHER_KEY, DELETED_KEY));
        settings.with(REMOTE, Set.of("01/0C/rpm", DELETED_KEY));
        remove();
        assertEquals(Set.of(OTHER_KEY), settings.getStringSet(LiveSelection.PREF_KEY, null));
        assertEquals(Set.of("01/0C/rpm"), settings.getStringSet(REMOTE, null));
    }

    @Test
    public void theLabelColourAndScaleGoOnlyForThatNumber() {
        ValueKey deleted = ValueKey.of(1, DELETED, "value");
        ValueKey other = ValueKey.of(1, 0xF180, "value");
        DisplayPreferences chosen = new DisplayPreferences(0xFF112233, "Mine", 0, 10);
        display.save(deleted, chosen);
        display.save(other, chosen);
        remove();
        assertTrue(display.get(deleted).isEmpty());
        assertEquals("Mine", display.get(other).label());
    }

    @Test
    public void deletingTheOnlyChosenValueDoesNotReadOrShareEveryValue() {
        settings.with(LiveSelection.PREF_KEY, Set.of(DELETED_KEY));
        settings.with(REMOTE, Set.of(DELETED_KEY));
        remove();

        ValueStore store = new ValueStore(PidTable.standard(), Clock.SYSTEM);
        ValueKey rpm = ValueKey.of(1, 0x0C, "rpm");
        ValueKey reused = ValueKey.of(1, DELETED, "value");
        LiveSelection selection = LiveSelection.load(settings, store);
        assertFalse(selection.isAll());
        assertFalse(selection.includes(store, rpm));
        assertFalse(selection.includes(store, reused));
        Set<String> shared = RemoteTelemetrySelection.load(settings, store);
        assertFalse(RemoteTelemetrySelection.isShared(shared, null, rpm));
        assertFalse(RemoteTelemetrySelection.isShared(shared, null, reused));
    }

    @Test
    public void aSelectionThatDoesNotNameItIsNotWritten() {
        settings.with(REMOTE, Set.of(OTHER_KEY));
        remove();
        assertEquals(0, settings.writes);
        assertFalse(settings.contains(LiveSelection.PREF_KEY));
    }
}
