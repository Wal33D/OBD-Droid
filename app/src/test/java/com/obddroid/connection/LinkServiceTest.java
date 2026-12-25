package com.obddroid.connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * What {@link LinkService#setCustomValues} does to the value store: Live Data sets its custom
 * values at every resume, and only those that changed may lose their reading (obd-hn3). The
 * reading itself, through a link, is in {@link CustomValuePollerTest}.
 */
public class LinkServiceTest {

    private static final int BOOST = 0xF180;
    private static final int OIL = 0xF181;

    private final LinkService service = new LinkService();
    private final ValueStore store = service.values();
    /** What an observer of the store is told, one line each. */
    private final List<String> told = new ArrayList<>();

    @Before
    public void setUp() {
        service.setCustomValues(Arrays.asList(boost("A", "221634", "kPa"), oil()));
        store.publish(0x01, BOOST, "value", 50, null);
        store.publish(0x01, OIL, "value", 42, null);
        store.observeAll(new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                told.add("value " + key);
            }

            @Override
            public void onUnavailable(int service, int pid) {
                told.add("unavailable " + Integer.toHexString(pid));
            }

            @Override
            public void onDropped(ValueKey key) {
                told.add("dropped " + Integer.toHexString(key.pid()));
            }
        });
    }

    @Test
    public void theSameValuesSetAgainChangeNothing() {
        List<CustomValue> before = service.customValues();
        List<ValueDefinition> registered = store.registeredDefinitions();

        // New objects with the same content, as every resume makes them
        service.setCustomValues(Arrays.asList(boost("A", "221634", "kPa"), oil()));
        service.setCustomValues(Arrays.asList(boost("A", "221634", "kPa"), oil()));

        assertEquals(Collections.emptyList(), told);
        assertReading(50, BOOST);
        assertReading(42, OIL);
        assertSame(before, service.customValues());
        assertEquals(registered, store.registeredDefinitions());
    }

    @Test
    public void theSameValuesSetAgainKeepAnUnavailableMark() {
        store.markUnavailable(0x01, BOOST);
        told.clear();

        service.setCustomValues(Arrays.asList(boost("A", "221634", "kPa"), oil()));

        assertTrue(store.isUnavailable(0x01, BOOST));
        assertEquals(Collections.emptyList(), told);
    }

    @Test
    public void anEditedFormulaUnitOrRequestDropsThatReadingOnly() {
        for (CustomValue edited : new CustomValue[] {
                boost("A*2", "221634", "kPa"), boost("A", "221634", "bar"), boost("A", "221635", "kPa")}) {
            service.setCustomValues(Arrays.asList(boost("A", "221634", "kPa"), oil()));
            store.publish(0x01, BOOST, "value", 50, null);
            told.clear();

            service.setCustomValues(Arrays.asList(edited, oil()));

            assertEquals(edited.toString(), Collections.singletonList("dropped f180"), told);
            assertNull(store.latest(0x01, BOOST, "value"));
            assertSame(edited.definition(), store.definition(0x01, BOOST, "value"));
            assertReading(42, OIL);
        }
    }

    @Test
    public void anEditedRequestDropsTheUnavailableMark() {
        store.markUnavailable(0x01, BOOST);

        service.setCustomValues(Arrays.asList(boost("A", "221635", "kPa"), oil()));

        assertFalse(store.isUnavailable(0x01, BOOST));
    }

    @Test
    public void aReplacedValueLeavesNoReadingToItsSuccessor() {
        CustomValue other = value(BOOST, "custom_fuel", "Fuel", "A-40", "2105", "°C", 0);

        service.setCustomValues(Arrays.asList(other, oil()));

        assertEquals(Collections.singletonList("dropped f180"), told);
        assertNull(store.latest(0x01, BOOST, "value"));
        assertReading(42, OIL);
    }

    @Test
    public void aRemovedValueGoesAndAnAddedOneComesWithoutTouchingTheRest() {
        service.setCustomValues(Collections.singletonList(oil()));

        assertEquals(Collections.singletonList("dropped f180"), told);
        assertNull(store.definition(0x01, BOOST, "value"));
        assertNull(store.latest(0x01, BOOST, "value"));
        assertReading(42, OIL);

        told.clear();
        service.setCustomValues(Arrays.asList(oil(), boost("A", "221634", "kPa")));

        assertEquals(Collections.emptyList(), told);
        assertNull(store.latest(0x01, BOOST, "value"));
        assertReading(42, OIL);
    }

    /** A change that does not alter the number: the definition is taken over, the reading stays. */
    @Test
    public void anEditedPeriodKeepsTheReading() {
        CustomValue slower = value(BOOST, "custom_boost", "Boost", "A", "221634", "kPa", 5_000);

        service.setCustomValues(Arrays.asList(slower, oil()));

        assertEquals(Collections.emptyList(), told);
        assertReading(50, BOOST);
        assertEquals(5_000, store.definition(0x01, BOOST, "value").pollPeriodMillis());
        assertSame(slower, service.customValues().get(0));
    }

    private void assertReading(double expected, int pid) {
        DecodedValue v = store.latest(0x01, pid, "value");
        assertTrue("no reading", v != null);
        assertEquals(expected, v.value(), 1e-9);
    }

    private static CustomValue boost(String formula, String request, String unit) {
        return value(BOOST, "custom_boost", "Boost", formula, request, unit, 0);
    }

    private static CustomValue oil() {
        return value(OIL, "custom_oil", "Oil", "A-48", "2101", "°C", 0);
    }

    private static CustomValue value(int pid, String mnemonic, String label, String formula, String request,
            String unit, long period) {
        return new CustomValue(ValueDefinition.builder(ValueDefinition.Source.CUSTOM,
                        ValueStore.RESERVED_SERVICE, pid, "value")
                .label(label).unitMetric(unit).formula(formula).mnemonic(mnemonic)
                .pollPeriodMillis(period).build(), request);
    }
}
