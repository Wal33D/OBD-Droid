package com.obddroid.connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

/** Reading the live values the screens show from the value store (obd-7ba.5). */
public class LiveValuesTest {

    private VirtualClock clock;
    private ValueStore store;

    @Before
    public void setUp() {
        clock = new VirtualClock(1000);
        store = new ValueStore(PidTable.standard(), clock);
    }

    private static DecodedValue value(int pid, String field, double number) {
        return DecodedValue.computed(0x01, pid, field, "PID " + pid, "", 0, number, null);
    }

    @Test
    public void numberIsNullUntilAValueArrives() {
        assertNull(LiveValues.number(store, 0x0C));
        assertFalse(LiveValues.has(store, 0x0C));
        store.put(value(0x0C, "rpm", 1500));
        assertEquals(1500.0, LiveValues.number(store, 0x0C), 0.0);
        assertTrue(LiveValues.has(store, 0x0C));
    }

    /** obd-427w: the store keeps the last reading of a PID that stopped answering. */
    @Test
    public void numberIsNullWhileThePidDoesNotAnswer() {
        ValueKey key = ValueKey.of(0x01, 0x0C, "rpm");
        store.put(value(0x0C, "rpm", 1500));
        store.markUnavailable(0x01, 0x0C);
        assertNull(LiveValues.number(store, 0x0C));
        assertNull(LiveValues.number(store, key));
        assertFalse(LiveValues.has(store, 0x0C));

        store.put(value(0x0C, "rpm", 1600));
        assertEquals(1600.0, LiveValues.number(store, 0x0C), 0.0);
        assertEquals(1600.0, LiveValues.number(store, key), 0.0);
        assertTrue(LiveValues.has(store, 0x0C));
    }

    @Test
    public void numberSkipsTextValues() {
        store.put(DecodedValue.computed(0x01, 0x0C, "rpm", "RPM", "", 0, Double.NaN, "n/a"));
        assertNull(LiveValues.number(store, 0x0C));
    }

    @Test
    public void numberTakesTheNewestField() {
        store.put(value(0x0D, "speed", 40));
        clock.advance(100);
        store.put(value(0x0D, "vss", 55));
        assertEquals(55.0, LiveValues.number(store, 0x0D), 0.0);
        clock.advance(100);
        store.put(value(0x0D, "speed", 60));
        assertEquals(60.0, LiveValues.number(store, 0x0D), 0.0);
    }

    @Test
    public void numberByKeyIgnoresTheEcu() {
        store.put(value(0x05, "temp", 90));
        assertEquals(90.0, LiveValues.number(store, ValueKey.of(0x01, 0x05, "temp")), 0.0);
        assertNull(LiveValues.number(store, ValueKey.of(0x01, 0x05, "other")));
    }

    @Test
    public void shownIsOrderedByPid() {
        store.put(value(0x0D, "speed", 1));
        store.put(value(0x04, "load", 2));
        store.put(value(0x0C, "rpm", 3));
        List<DecodedValue> shown = LiveValues.shown(store);
        assertEquals(3, shown.size());
        assertEquals(0x04, shown.get(0).pid());
        assertEquals(0x0C, shown.get(1).pid());
        assertEquals(0x0D, shown.get(2).pid());
    }

    @Test
    public void shownLeavesOutUnregisteredSensorValues() {
        ValueDefinition sensor = ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF100, "gps_latitude")
                .label("Latitude").unitMetric("°").decimals(6).build();
        store.register(sensor);
        store.publish(0x01, 0xF100, "gps_latitude", 42.5, null);
        store.put(value(0x0C, "rpm", 800));
        assertEquals(2, LiveValues.shown(store).size());

        store.unregister(sensor.key());
        List<DecodedValue> shown = LiveValues.shown(store);
        assertEquals(1, shown.size());
        assertEquals(0x0C, shown.get(0).pid());
    }

    /** obd-9af: the list shows the values the user chose to read, whatever else the store holds. */
    @Test
    public void shownIsLimitedToTheChosenValues() {
        ValueDefinition sensor = ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF100, "gps_latitude")
                .label("Latitude").unitMetric("°").decimals(6).build();
        store.register(sensor);
        store.publish(0x01, 0xF100, "gps_latitude", 42.5, null);
        store.put(value(0x0C, "value", 800));
        store.put(value(0x0D, "value", 50));
        assertEquals(3, LiveValues.shown(store, LiveSelection.all()).size());
        assertEquals(3, LiveValues.shown(store, LiveSelection.of(null, store)).size());

        List<DecodedValue> shown = LiveValues.shown(store,
                LiveSelection.of(java.util.Collections.singleton("01/0C/value"), store));
        assertEquals(1, shown.size());
        assertEquals(0x0C, shown.get(0).pid());

        shown = LiveValues.shown(store, LiveSelection.of(
                new java.util.HashSet<>(java.util.Arrays.asList("01/0D/value", "01/F100/gps_latitude")), store));
        assertEquals(2, shown.size());
        assertEquals(0x0D, shown.get(0).pid());
        assertEquals(0xF100, shown.get(1).pid());

        assertTrue(LiveValues.shown(store, LiveSelection.of(java.util.Collections.singleton("junk"), store)).isEmpty());
    }

    @Test
    public void shownLeavesOutOtherServices() {
        store.put(DecodedValue.computed(0x02, 0x0C, "rpm", "RPM", "", 0, 900, null));
        assertTrue(LiveValues.shown(store).isEmpty());
    }
}
