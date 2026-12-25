package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The value store (spec 2.2, C18, C19). */
public class ValueStoreTest {

    private final VirtualClock clock = new VirtualClock(1_000);
    private final ValueStore store = new ValueStore(TestSupport.table(), clock);
    private final PidDecoder decoder = new PidDecoder(TestSupport.table());

    private List<DecodedValue> decode(int ecu, String hex) {
        int[] payload = TestSupport.msg(hex).payload();
        return decoder.decodeService01(EcuMessage.of(ecu, payload)).values();
    }

    /** Records every event as text. */
    private static final class Log implements ValueStore.Observer {
        final List<String> events = new ArrayList<>();

        @Override
        public void onValue(ValueKey key, DecodedValue value, long atMillis) {
            events.add("value " + key + " @" + atMillis);
        }

        @Override
        public void onUnavailable(int service, int pid) {
            events.add("unavailable " + service + "/" + pid);
        }

        @Override
        public void onCleared(int service) {
            events.add("cleared " + service);
        }

        @Override
        public void onVehicleValuesCleared() {
            events.add("vehicle cleared");
        }

        @Override
        public void onDropped(ValueKey key) {
            events.add("dropped " + key);
        }
    }

    @Test
    public void valuesAreKeyedByServicePidFieldAndEcu() {
        store.putAll(decode(0x7E8, "41 0C 1A F8"));
        clock.advance(5);
        store.putAll(decode(0x7E9, "41 0C 0F A0"));

        DecodedValue e8 = store.get(new ValueKey(0x01, 0x0C, "value", 0x7E8));
        DecodedValue e9 = store.get(new ValueKey(0x01, 0x0C, "value", 0x7E9));
        TestSupport.assertNumber("1726.00", e8);
        TestSupport.assertNumber("1000.00", e9);
        assertSame(e9, store.latest(0x01, 0x0C, "value"));
        assertEquals(2, store.values(0x01, 0x0C).size());
        assertEquals(1_000, store.timestamp(new ValueKey(0x01, 0x0C, "value", 0x7E8)));
        assertEquals(-1, store.timestamp(ValueKey.of(0x01, 0x0D, "value")));
        assertNull(store.latest(0x01, 0x0D, "value"));
    }

    @Test
    public void observersSeeOnlyWhatTheyAskFor() {
        Log rpm = new Log();
        Log all = new Log();
        Log service2 = new Log();
        store.observe(0x01, 0x0C, rpm);
        ValueStore.Subscription s = store.observeAll(all);
        store.observe(0x02, ValueStore.ANY, service2);

        store.putAll(decode(EcuMessage.UNKNOWN_ECU, "41 0C 1A F8 0D 3C"));
        assertEquals(1, rpm.events.size());
        assertEquals(2, all.events.size());
        assertTrue(service2.events.isEmpty());

        s.cancel();
        store.putAll(decode(EcuMessage.UNKNOWN_ECU, "41 0D 3C"));
        assertEquals(2, all.events.size());
    }

    @Test
    public void clearRemovesOneServiceOrAll() {
        Log log = new Log();
        store.observeAll(log);
        store.putAll(decode(EcuMessage.UNKNOWN_ECU, "41 0C 1A F8"));
        store.register(custom(0xF101));
        store.publish(0x01, 0xF101, "value", 1.5, null);
        store.clear(0x02);
        assertEquals(2, store.values(ValueStore.ANY, ValueStore.ANY).size());
        store.clear(0x01);
        assertTrue(store.values(ValueStore.ANY, ValueStore.ANY).isEmpty());
        assertTrue(log.events.contains("cleared 1"));
        assertNotNull("definitions stay", store.definition(0x01, 0xF101, "value"));
    }

    @Test
    public void clearAnyRemovesValuesAndUnavailablePidsOfEveryService() {
        Log log = new Log();
        store.observeAll(log);
        store.putAll(decode(EcuMessage.UNKNOWN_ECU, "41 0C 1A F8"));
        store.register(custom(0xF101));
        store.publish(0x01, 0xF101, "value", 1.5, null);
        store.markUnavailable(0x01, 0x0A);
        store.markUnavailable(0x02, 0x0B);
        store.clear(ValueStore.ANY);
        assertTrue(store.values(ValueStore.ANY, ValueStore.ANY).isEmpty());
        assertFalse(store.isUnavailable(0x01, 0x0A));
        assertFalse(store.isUnavailable(0x02, 0x0B));
        assertTrue(log.events.contains("cleared " + ValueStore.ANY));
        assertNotNull("definitions stay", store.definition(0x01, 0xF101, "value"));
    }

    /** obd-r5j: what a connection read does not outlive it; the phone's own values do. */
    @Test
    public void clearingTheVehiclesValuesKeepsSensorValuesAndEveryDefinition() {
        store.putAll(decode(0x7E8, "41 0C 1A F8"));
        store.putAll(decode(0x7E8, "41 0D 3C"));
        store.register(custom(0xF181));
        store.publish(0x01, 0xF181, "value", 1.5, null);
        store.register(sensor(0xF101));
        store.publish(0x01, 0xF101, "value", 12.0, null);
        store.markUnavailable(0x01, 0x0A);

        store.clearVehicleValues();

        assertNull(store.latest(0x01, 0x0C, "value"));
        assertNull(store.latest(0x01, 0x0D, "value"));
        assertNull("a custom value is computed from the vehicle's replies", store.latest(0x01, 0xF181, "value"));
        assertFalse(store.isUnavailable(0x01, 0x0A));
        TestSupport.assertNumber("12.00", store.latest(0x01, 0xF101, "value"));
        assertEquals(1, store.values(ValueStore.ANY, ValueStore.ANY).size());
        assertNotNull("definitions stay", store.definition(0x01, 0xF181, "value"));
        assertNotNull("definitions stay", store.definition(0x01, 0xF101, "value"));
        assertEquals(2, store.registeredDefinitions().size());
    }

    @Test
    public void clearingTheVehiclesValuesTellsThoseWhoWatchedOne() {
        Log all = new Log();
        Log rpm = new Log();
        Log marked = new Log();
        Log sensorOnly = new Log();
        Log other = new Log();
        store.putAll(decode(0x7E8, "41 0C 1A F8"));
        store.register(sensor(0xF101));
        store.publish(0x01, 0xF101, "value", 12.0, null);
        store.markUnavailable(0x01, 0x0A);
        store.observeAll(all);
        store.observe(0x01, 0x0C, rpm);
        store.observe(0x01, 0x0A, marked);
        store.observe(0x01, 0xF101, sensorOnly);
        store.observe(0x01, 0x0D, other);

        store.clearVehicleValues();

        assertEquals(Arrays.asList("vehicle cleared"), all.events);
        assertEquals(Arrays.asList("vehicle cleared"), rpm.events);
        assertEquals(Arrays.asList("vehicle cleared"), marked.events);
        assertTrue(sensorOnly.events.toString(), sensorOnly.events.isEmpty());
        assertTrue(other.events.toString(), other.events.isEmpty());

        store.clearVehicleValues();
        assertEquals("nothing left to clear, nothing to tell", 1, all.events.size());
    }

    private static ValueDefinition sensor(int pid) {
        return ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, pid, "value")
                .label("GPS speed").unitMetric("km/h").decimals(1).mnemonic("GPS_SPEED").build();
    }

    @Test
    public void unavailableIsReportedOnceAndClearedByAValue() {
        Log log = new Log();
        store.observe(0x01, 0x0A, log);
        store.markUnavailable(0x01, 0x0A);
        store.markUnavailable(0x01, 0x0A);
        assertEquals(1, log.events.size());
        assertTrue(store.isUnavailable(0x01, 0x0A));
        store.putAll(decode(EcuMessage.UNKNOWN_ECU, "41 0A 64"));
        assertFalse(store.isUnavailable(0x01, 0x0A));
    }

    private static ValueDefinition custom(int pid) {
        return ValueDefinition.builder(ValueDefinition.Source.CUSTOM, 0x01, pid, "value")
                .label("Boost").unitMetric("kPa").decimals(1).formula("A*2").range(0, 300)
                .mnemonic("BOOST").pollPeriodMillis(500).build();
    }

    @Test
    public void customAndSensorValuesUseTheReservedRange() {
        assertTrue(ValueStore.isReserved(0x01, 0xF100));
        assertTrue(ValueStore.isReserved(0x01, 0xF1FF));
        assertFalse(ValueStore.isReserved(0x01, 0xF200));
        assertFalse(ValueStore.isReserved(0x01, 0x0C));
        assertFalse(ValueStore.isReserved(0x22, 0xF101));

        store.register(custom(0xF101));
        store.register(ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF1A0, "lat")
                .label("Latitude").unitMetric("°").decimals(6).build());
        try {
            store.register(custom(0x0C));
            fail("custom value outside the reserved range accepted");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0xF102, "value").build());
            fail("standard value inside the reserved range accepted");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        assertEquals(2, store.registeredDefinitions().size());

        Log log = new Log();
        store.observe(0x01, 0xF101, log);
        store.publish(0x01, 0xF101, "value", 142.5, null);
        DecodedValue v = store.latest(0x01, 0xF101, "value");
        assertEquals(142.5, v.value(), 0.0);
        assertEquals("Boost", v.name());
        assertEquals("kPa", v.unit());
        assertEquals(EcuMessage.UNKNOWN_ECU, v.ecu());
        assertEquals(1, log.events.size());

        try {
            store.publish(0x01, 0xF1FE, "value", 1, null);
            fail("publish without a definition accepted");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        store.unregister(ValueKey.of(0x01, 0xF101, "value"));
        assertNull(store.definition(0x01, 0xF101, "value"));
    }

    private static ValueDefinition.Builder boost() {
        return ValueDefinition.builder(ValueDefinition.Source.CUSTOM, 0x01, 0xF180, "value")
                .label("Boost").unitMetric("kPa").decimals(1).formula("A").mnemonic("custom_boost_221634");
    }

    /** Registers {@link #boost()} with a reading of 77 and an observer that starts after it. */
    private Log boostReads77() {
        store.register(boost().build());
        store.publish(0x01, 0xF180, "value", 77, null);
        Log log = new Log();
        store.observe(0x01, 0xF180, log);
        return log;
    }

    /** obd-pid: the next value under a reserved PID does not take over the last one's reading. */
    @Test
    public void aRemovedCustomValueTakesItsReadingWithIt() {
        Log log = boostReads77();
        Log other = new Log();
        store.observe(0x01, 0xF181, other);

        store.unregister(ValueKey.of(0x01, 0xF180, "value"));
        assertNull(store.latest(0x01, 0xF180, "value"));
        assertEquals(Arrays.asList("dropped 01/F180/value"), log.events);

        store.register(boost().label("Oil").mnemonic("custom_oil_2101").build());
        assertNull(store.latest(0x01, 0xF180, "value"));
        assertEquals("nothing left to drop, nothing to tell", 1, log.events.size());
        assertTrue(other.events.toString(), other.events.isEmpty());
    }

    @Test
    public void aCustomValueThatNowMeansSomethingElseLosesItsReading() {
        List<ValueDefinition> edits = Arrays.asList(
                boost().formula("A*2").build(),
                boost().unitMetric("bar").build(),
                boost().mnemonic("custom_boost_221635").build(),
                ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF180, "value")
                        .unitMetric("kPa").formula("A").mnemonic("custom_boost_221634").build());
        for (ValueDefinition edited : edits) {
            store.unregister(edited.key());
            Log log = boostReads77();
            store.register(edited);
            assertNull(edited.toString(), store.latest(0x01, 0xF180, "value"));
            assertEquals(Arrays.asList("dropped 01/F180/value"), log.events);
            assertSame(edited, store.definition(0x01, 0xF180, "value"));
        }
    }

    @Test
    public void aCustomValueRegisteredAgainKeepsItsReadingAndItsMark() {
        Log log = boostReads77();
        store.register(boost().build());
        store.register(boost().label("Boost pressure").range(0, 300).pollPeriodMillis(500).build());
        assertEquals(77, store.latest(0x01, 0xF180, "value").value(), 0.0);
        assertEquals("Boost pressure", store.definition(0x01, 0xF180, "value").label());

        store.markUnavailable(0x01, 0xF180);
        store.register(boost().build());
        assertTrue(store.isUnavailable(0x01, 0xF180));
        assertEquals(Arrays.asList("unavailable 1/61824"), log.events);
    }

    /** A reply under way when the definition was removed can still store its reading. */
    @Test
    public void aNewCustomValueDoesNotTakeOverAReadingLeftBehind() {
        store.put(DecodedValue.computed(0x01, 0xF180, "value", "Oil", "°C", 1, 95, null));
        store.register(boost().build());
        assertNull(store.latest(0x01, 0xF180, "value"));
    }

    @Test
    public void theUnavailableMarkGoesWithTheDefinition() {
        Log log = new Log();
        store.observe(0x01, 0xF180, log);
        store.register(boost().build());
        store.markUnavailable(0x01, 0xF180);
        store.register(boost().formula("A*2").build());
        assertFalse(store.isUnavailable(0x01, 0xF180));

        store.markUnavailable(0x01, 0xF180);
        store.unregister(ValueKey.of(0x01, 0xF180, "value"));
        assertFalse(store.isUnavailable(0x01, 0xF180));
        assertEquals(Arrays.asList("unavailable 1/61824", "dropped 01/F180/value",
                "unavailable 1/61824", "dropped 01/F180/value"), log.events);
    }

    @Test
    public void anObserverWithoutItsOwnAnswerToADropHearsUnavailable() {
        boostReads77();
        final List<String> heard = new ArrayList<>();
        store.observeAll(new ValueStore.Observer() {
            @Override
            public void onUnavailable(int service, int pid) {
                heard.add(service + "/" + pid);
            }
        });
        store.unregister(ValueKey.of(0x01, 0xF180, "value"));
        assertEquals(Arrays.asList("1/61824"), heard);
    }

    /** A standard value is the vehicle's answer whatever the app calls it. */
    @Test
    public void overridingAStandardDefinitionKeepsTheReading() {
        store.putAll(decode(0x7E8, "41 0C 1A F8"));
        Log log = new Log();
        store.observeAll(log);
        store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "value")
                .label("Engine speed").unitMetric("1/min").mnemonic("RPM").build());
        TestSupport.assertNumber("1726.00", store.latest(0x01, 0x0C, "value"));
        store.unregister(ValueKey.of(0x01, 0x0C, "value"));
        TestSupport.assertNumber("1726.00", store.latest(0x01, 0x0C, "value"));
        assertTrue(log.events.toString(), log.events.isEmpty());
    }

    @Test
    public void standardDefinitionsComeFromThePidTable() {
        ValueDefinition rpm = store.definition(0x01, 0x0C, "value");
        assertNotNull(rpm);
        assertEquals(ValueDefinition.Source.STANDARD, rpm.source());
        assertEquals("rpm", rpm.unitMetric());
        assertEquals(0.0, rpm.min(), 0.0);
        assertEquals(16383.75, rpm.max(), 1e-9);
        assertEquals("0C_VALUE", rpm.mnemonic());

        ValueDefinition coolant = store.definition(0x01, 0x05, "value");
        assertEquals(-40.0, coolant.min(), 0.0);
        assertEquals(215.0, coolant.max(), 0.0);

        assertNull(store.definition(0x01, 0x0C, "nope"));
        assertNull(store.definition(0x09, 0x02, "value"));

        // A registered standard definition overrides the table's metadata.
        store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "value")
                .label("Engine speed").unitMetric("rpm").pollPeriodMillis(100).build());
        assertEquals("Engine speed", store.definition(0x01, 0x0C, "value").label());
    }

    @Test
    public void aThrowingObserverDoesNotStopOthers() {
        final List<String> seen = new ArrayList<>();
        store.observeAll(new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                seen.add("first");
                throw new IllegalStateException("observer bug");
            }
        });
        store.observeAll(new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                seen.add("second");
            }
        });
        store.putAll(decode(EcuMessage.UNKNOWN_ECU, "41 0C 1A F8"));
        assertEquals(2, seen.size());
    }

    @Test
    public void definitionsListTheTableFieldsWithoutBitmapsThenRegisteredOnes() {
        ValueDefinition override = ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "value")
                .label("Engine speed").mnemonic("RPM").build();
        store.register(override);
        store.register(custom(0xF101));
        store.register(ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF102, "value")
                .label("GPS speed").build());

        List<ValueDefinition> defs = store.definitions(0x01);
        List<String> keys = new ArrayList<>();
        for (ValueDefinition d : defs) {
            keys.add(d.key().toString());
        }
        assertFalse(keys.contains("01/00/value"));
        assertFalse(keys.contains("01/20/value"));
        assertTrue(keys.indexOf("01/03/system1") < keys.indexOf("01/03/system2"));
        assertTrue(keys.indexOf("01/05/value") < keys.indexOf("01/0C/value"));
        assertSame(override, defs.get(keys.indexOf("01/0C/value")));
        assertEquals(1, java.util.Collections.frequency(keys, "01/0C/value"));
        assertEquals("01/F101/value", keys.get(keys.size() - 2));
        assertEquals("01/F102/value", keys.get(keys.size() - 1));
        assertTrue(store.definitions(0x09).isEmpty());
        assertTrue(new ValueStore(null, clock).definitions(0x01).isEmpty());
    }
}
