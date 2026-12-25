package com.obddroid.services.telemetry;

import static org.junit.Assert.assertEquals;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** What one period of Remote Telemetry publishes and clears (obd-k0rm). Nothing is sent. */
public class RemoteTelemetryTopicsTest {

    private static final int BOOST = 0xF180;
    private static final int GPS = 0xF101;

    private long now = 1000;
    private final ValueStore store = new ValueStore(PidTable.standard(), () -> now);
    private final RemoteTelemetryTopics topics =
            new RemoteTelemetryTopics(store, "car/", Collections.emptySet());

    @Test
    public void everySharedValueHasItsTopicAndNewestReading() {
        put(0x0C, 1726, 0x7E8);
        put(0x0D, 60, 0x7E8);
        assertEquals(map(topic(0x0C), "1726.0", topic(0x0D), "60.0"), topics.readings());

        put(0x0D, 61, 0x7E8);
        assertEquals("61.0", topics.readings().get(topic(0x0D)));
    }

    @Test
    public void onlySelectedValuesAreRead() {
        put(0x0C, 1726, 0x7E8);
        put(0x0D, 60, 0x7E8);
        RemoteTelemetryTopics speedOnly =
                new RemoteTelemetryTopics(store, "car/", Collections.singleton("01/0D/value"));

        assertEquals(map(topic(0x0D), "60.0"), speedOnly.readings());
    }

    @Test
    public void ofTwoEcusTheNewestReadingCounts() {
        put(0x0C, 1000, 0x7E9);
        now++;
        put(0x0C, 1726, 0x7E8);
        assertEquals("1726.0", topics.readings().get(topic(0x0C)));

        now++;
        put(0x0C, 1001, 0x7E9);
        assertEquals("1001.0", topics.readings().get(topic(0x0C)));
    }

    @Test
    public void anUnavailableValueIsNotReadUntilItAnswersAgain() {
        put(0x0C, 1726, 0x7E8);
        put(0x0D, 60, 0x7E8);

        store.markUnavailable(0x01, 0x0D);
        assertEquals(map(topic(0x0C), "1726.0"), topics.readings());

        put(0x0D, 61, 0x7E8);
        assertEquals(map(topic(0x0C), "1726.0", topic(0x0D), "61.0"), topics.readings());
    }

    @Test
    public void aDeletedCustomValueIsNotReadEvenIfAReadingComesLate() {
        register(ValueDefinition.Source.CUSTOM, BOOST, "BOOST");
        store.publish(0x01, BOOST, "value", 50, null);
        assertEquals(map("car/boost", "50.0"), topics.readings());

        store.unregister(ValueKey.of(0x01, BOOST, "value"));
        assertEquals(Collections.emptyMap(), topics.readings());

        store.put(DecodedValue.computed(0x01, BOOST, "value", "Boost", "", 0, 51, null));
        assertEquals(Collections.emptyMap(), topics.readings());
    }

    @Test
    public void afterADisconnectOnlyThePhoneSensorsAreLeft() {
        register(ValueDefinition.Source.SENSOR, GPS, "GPS_SPEED");
        store.publish(0x01, GPS, "value", 12, null);
        put(0x0C, 1726, 0x7E8);
        publishAll();

        store.clearVehicleValues();

        assertEquals(map("car/gps_speed", "12.0"), topics.readings());
        assertEquals(set(topic(0x0C)), topics.toClear(topics.readings()));
    }

    @Test
    public void aRetainedTopicIsClearedOnceWhenItsValueGoes() {
        put(0x0C, 1726, 0x7E8);
        put(0x0D, 60, 0x7E8);
        publishAll();
        assertEquals(Collections.emptySet(), topics.toClear(topics.readings()));

        store.markUnavailable(0x01, 0x0D);
        assertEquals(set(topic(0x0D)), topics.toClear(topics.readings()));
        assertEquals("tried again until it was sent",
                set(topic(0x0D)), topics.toClear(topics.readings()));

        topics.cleared(topic(0x0D));
        assertEquals(Collections.emptySet(), topics.toClear(topics.readings()));
    }

    @Test
    public void aValueThatIsBackBeforeItsTopicWasClearedIsPublishedInstead() {
        put(0x0D, 60, 0x7E8);
        publishAll();
        store.clearVehicleValues();
        put(0x0D, 5, 0x7E8);

        assertEquals(map(topic(0x0D), "5.0"), topics.readings());
        assertEquals(Collections.emptySet(), topics.toClear(topics.readings()));
    }

    @Test
    public void aTopicThatWasNeverRetainedIsNotCleared() {
        put(0x0D, 60, 0x7E8);
        topics.readings();

        store.clearVehicleValues();

        assertEquals(Collections.emptySet(), topics.toClear(topics.readings()));
    }

    /** As the manager does with "Retain Messages" on. */
    private void publishAll() {
        for (String topic : topics.readings().keySet()) {
            topics.retaining(topic);
        }
    }

    private void put(int pid, double value, int ecu) {
        store.put(DecodedValue.replayed(0x01, pid, "value", "PID " + pid, "", 0, value, null, ecu));
    }

    private void register(ValueDefinition.Source source, int pid, String mnemonic) {
        store.register(ValueDefinition.builder(source, 0x01, pid, "value")
                .label(mnemonic).mnemonic(mnemonic).unitMetric("").decimals(0).build());
    }

    /** The topic of a standard value: its mnemonic in lower case. */
    private String topic(int pid) {
        return "car/" + store.definition(0x01, pid, "value").mnemonic().toLowerCase(java.util.Locale.ROOT);
    }

    private static Map<String, String> map(String... pairs) {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put(pairs[i], pairs[i + 1]);
        }
        return out;
    }

    private static Set<String> set(String... entries) {
        return new HashSet<>(Arrays.asList(entries));
    }
}
