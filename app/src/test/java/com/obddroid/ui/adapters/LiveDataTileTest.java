package com.obddroid.ui.adapters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.rows.ValueRow;

import org.junit.Test;

/** What a Live Data tile shows for a value that stopped answering (obd-ypmk). */
public class LiveDataTileTest {

    private static final int BLUE = 0xFF42A5F5;

    private final ValueStore store = new ValueStore(PidTable.standard(), () -> 1000);

    @Test
    public void aValueThatStoppedAnsweringShowsNotAvailableUntilItAnswersAgain() {
        DecodedValue listed = rpm(3200);
        store.put(listed);
        assertEquals("3200", tile(listed).valueText());

        store.markUnavailable(0x01, 0x0C);
        assertEquals(ValueRow.NOT_AVAILABLE, tile(listed).valueText());
        assertEquals("rpm", tile(listed).unit());
        assertFalse(tile(listed).available());

        store.put(rpm(900));
        assertEquals("900", tile(listed).valueText());
        assertTrue(tile(listed).available());
    }

    @Test
    public void aTextValueThatStoppedAnsweringShowsNotAvailable() {
        DecodedValue listed = DecodedValue.replayed(0x01, 0x03, "value", "Fuel system", "", 0, Double.NaN,
                "Closed loop", 0x7E8);
        store.put(listed);
        assertEquals("Closed loop", tile(listed).valueText());

        store.markUnavailable(0x01, 0x03);
        assertEquals(ValueRow.NOT_AVAILABLE, tile(listed).valueText());
    }

    private ValueRow tile(DecodedValue listed) {
        return ObdRecyclerAdapter.row(store, listed, BLUE, Units.UnitSystem.METRIC, false);
    }

    private static DecodedValue rpm(double value) {
        return DecodedValue.replayed(0x01, 0x0C, "value", "Engine speed", "rpm", 0, value, null, 0x7E8);
    }
}
