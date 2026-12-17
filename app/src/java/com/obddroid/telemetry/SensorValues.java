package com.obddroid.telemetry;

import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;

import java.util.Locale;

/**
 * Definitions of the phone-sensor values (GPS, accelerometer) the telemetry managers publish in
 * the app's {@link ValueStore}: Service 01, PIDs in the sensor part of the reserved range
 * (F100-F17F, spec 6.4), one field each named after the sensor's mnemonic.
 */
final class SensorValues {

    private SensorValues() {
    }

    /** The field name of a sensor value: its mnemonic in lower case. */
    static String field(String mnemonic) {
        return mnemonic.toLowerCase(Locale.ROOT);
    }

    /** A sensor definition; the unit has no imperial form, so both systems show it as is. */
    static ValueDefinition define(int pid, String mnemonic, String label, String unit, int decimals,
            double min, double max) {
        return ValueDefinition.builder(ValueDefinition.Source.SENSOR, ValueStore.RESERVED_SERVICE, pid,
                        field(mnemonic))
                .label(label)
                .mnemonic(mnemonic)
                .unitMetric(unit)
                .unitImperial(unit)
                .decimals(decimals)
                .range(min, max)
                .build();
    }
}
