package com.obddroid.ui.adapters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.recyclerview.widget.RecyclerView;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueKey;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** A tick on the Live Data list stays on its value when the list is rebuilt (obd-5022). */
public class TickedValuesTest {

    // Labels and PIDs that no other test's definitions name, so each goes to the section its label says
    private static final DecodedValue REVS = value(0xE0, "Shaft revolutions");
    private static final DecodedValue DISTANCE = value(0xE1, "Shaft travel");
    private static final DecodedValue MIL = value(0xE2, "MIL status");
    private static final DecodedValue ACCEL = value(0xE3, "Accel side");

    /** The counts the screen is told, in order. */
    private final List<Integer> told = new ArrayList<>();
    private ObdRecyclerAdapter adapter;

    @Before
    public void setUp() throws Exception {
        adapter = new ObdRecyclerAdapter(null, Collections.<DecodedValue>emptyList(), told::add);
        // android.jar's stub leaves the observer list of the RecyclerView base class unset
        Field observable = RecyclerView.Adapter.class.getDeclaredField("mObservable");
        observable.setAccessible(true);
        Field observers = android.database.Observable.class.getDeclaredField("mObservers");
        observers.setAccessible(true);
        observers.set(observable.get(adapter), new ArrayList<>());
    }

    @Test
    public void aSectionAddedAboveLeavesTheTickOnItsValue() {
        adapter.updateData(Arrays.asList(REVS, DISTANCE));
        adapter.toggleSelection(key(DISTANCE));
        assertEquals(Collections.singletonList(key(DISTANCE)), adapter.getSelectedItems());

        // Diagnostic Status comes first on the list, so every row below it moves
        adapter.updateData(Arrays.asList(REVS, DISTANCE, MIL));

        assertEquals(Collections.singletonList(key(DISTANCE)), adapter.getSelectedItems());
        assertEquals(Collections.singletonList(1), told);
    }

    @Test
    public void aTickedValueThatLeavesTheListIsNoLongerCounted() {
        adapter.updateData(Arrays.asList(REVS, DISTANCE));
        adapter.toggleSelection(key(REVS));
        adapter.toggleSelection(key(DISTANCE));

        adapter.updateData(Collections.singletonList(DISTANCE));
        assertEquals(Collections.singletonList(key(DISTANCE)), adapter.getSelectedItems());
        assertEquals(Arrays.asList(1, 2, 1), told);

        adapter.updateData(Collections.<DecodedValue>emptyList());
        assertEquals(Collections.emptyList(), adapter.getSelectedItems());
        assertEquals(Arrays.asList(1, 2, 1, 0), told);
    }

    @Test
    public void tickedValuesComeInListOrderWithoutTheTilesThatHoldNoValue() {
        adapter.updateData(Arrays.asList(ACCEL, REVS, MIL)); // the motion section ends with the tilt tile
        adapter.toggleSelection(key(ACCEL));
        adapter.toggleSelection(key(MIL));
        assertEquals(Arrays.asList(key(MIL), key(ACCEL)), adapter.getSelectedItems());

        adapter.toggleSelection(key(DISTANCE)); // not listed: nothing to tick
        assertEquals(Arrays.asList(1, 2), told);
    }

    @Test
    public void aSecondTapTakesTheTickAwayAndClearingIsSilent() {
        TickedValues ticked = new TickedValues(told::add);
        ticked.toggle(key(REVS));
        ticked.toggle(key(REVS));
        assertFalse(ticked.contains(key(REVS)));
        assertEquals(Arrays.asList(1, 0), told);

        ticked.toggle(key(REVS));
        assertTrue(ticked.contains(key(REVS)));
        ticked.clear();
        ticked.retain(Collections.<ValueKey>emptyList());
        assertFalse(ticked.contains(key(REVS)));
        assertEquals(Arrays.asList(1, 0, 1), told);
    }

    private static ValueKey key(DecodedValue v) {
        return ValueKey.of(v);
    }

    private static DecodedValue value(int pid, String label) {
        return DecodedValue.replayed(0x01, pid, "ticktest", label, "", 0, 1, null, 0x7E8);
    }
}
