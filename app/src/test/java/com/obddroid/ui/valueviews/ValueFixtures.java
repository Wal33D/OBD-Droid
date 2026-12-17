package com.obddroid.ui.valueviews;

import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ValueKeys;
import com.obddroid.ui.model.ValuePalette;

import java.util.ArrayList;
import java.util.List;

/** A value store with three standard values and one without a range, for the R6d tests. */
final class ValueFixtures {

    static final ValueKey RPM = ValueKey.of(0x01, 0x0C, "value");
    static final ValueKey SPEED = ValueKey.of(0x01, 0x0D, "value");
    static final ValueKey COOLANT = ValueKey.of(0x01, 0x05, "value");
    /** A value whose definition has no range (min = max = 0): its scale is derived. */
    static final ValueKey MAF = ValueKey.of(0x01, 0x10, "value");

    final VirtualClock clock = new VirtualClock(1_000_000L);
    final ValueStore store = new ValueStore(null, clock);
    final DisplayPreferencesStore preferences = new DisplayPreferencesStore(DisplayPreferencesStore.memoryBackend());
    final ValuePalette palette = new ValuePalette(preferences);

    ValueFixtures() {
        store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "value")
                .label("Engine speed").unitMetric("rpm").unitImperial("rpm").decimals(0).range(0, 8000).build());
        store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x0D, "value")
                .label("Vehicle speed").unitMetric("km/h").unitImperial("mph").decimals(0).range(0, 250).build());
        store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x05, "value")
                .label("Coolant temperature").unitMetric("°C").unitImperial("°F").decimals(0).range(-40, 215).build());
        store.register(ValueDefinition.builder(ValueDefinition.Source.STANDARD, 0x01, 0x10, "value")
                .label("Air flow").unitMetric("g/s").unitImperial("lb/min").decimals(1).range(0, 0).build());
    }

    /** A reading with a number. */
    static DecodedValue reading(ValueKey key, double value) {
        return DecodedValue.computed(key.service(), key.pid(), key.field(), "v", unitOf(key), decimalsOf(key), value, null);
    }

    /** A reading the ECU marked not available: no number, no text. */
    static DecodedValue notAvailable(ValueKey key) {
        return DecodedValue.computed(key.service(), key.pid(), key.field(), "v", unitOf(key), 0, Double.NaN, null);
    }

    /** A text-only reading (an enumeration): no number. */
    static DecodedValue textOnly(ValueKey key, String text) {
        return DecodedValue.computed(key.service(), key.pid(), key.field(), "v", unitOf(key), 0, Double.NaN, text);
    }

    void put(ValueKey key, double value) {
        store.put(reading(key, value));
    }

    static List<String> texts(ValueKey... keys) {
        List<ValueKey> list = new ArrayList<>();
        for (ValueKey k : keys) {
            list.add(k);
        }
        return ValueKeys.formatAll(list);
    }

    ValueBoard board(ValueKey... keys) {
        return ValueBoard.open(texts(keys), store, preferences, palette);
    }

    private static String unitOf(ValueKey key) {
        switch (key.pid()) {
            case 0x0C:
                return "rpm";
            case 0x0D:
                return "km/h";
            case 0x05:
                return "°C";
            case 0x10:
                return "g/s";
            default:
                return "";
        }
    }

    private static int decimalsOf(ValueKey key) {
        return key.pid() == 0x10 ? 1 : 0;
    }
}
