package com.obddroid.recording;

import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;

/** Small recordings shared by the recording and export tests. No real vehicle data. */
final class RecordingTestData {

    static final ValueKey RPM = ValueKey.of(0x01, 0x0C, "value");
    static final ValueKey COOLANT = new ValueKey(0x01, 0x05, "value", 0x7E8);
    static final ValueKey FUEL_SYSTEM = ValueKey.of(0x01, 0x03, "system1");
    static final ValueKey GPS_SPEED = ValueKey.of(0x01, 0xF101, "gps_speed");

    private RecordingTestData() {
    }

    /** Three channels (number, number with an ECU, text) and samples out of time order. */
    static Recording sample() {
        Recording.Builder b = new Recording.Builder(1_765_958_400_000L);
        int rpm = b.channel(new Recording.Channel(RPM, "Engine speed", "rpm", null, 0, ValueDefinition.Source.STANDARD));
        int temp = b.channel(new Recording.Channel(COOLANT, "Coolant temperature", "°C", null, 1,
                ValueDefinition.Source.STANDARD));
        int fuel = b.channel(new Recording.Channel(FUEL_SYSTEM, "Fuel system", "", null, 0,
                ValueDefinition.Source.STANDARD));
        b.sample(0, rpm, 812.4, null);
        b.sample(0, temp, 85.25, null);
        b.sample(500, fuel, Double.NaN, "Closed loop");
        b.sample(250, rpm, 1500, null);
        b.sample(500, rpm, Double.NaN, null);
        return b.build();
    }

    /** A sensor channel in the reserved range, which the store does not know until replay registers it. */
    static Recording withSensor() {
        Recording.Builder b = new Recording.Builder(0);
        int gps = b.channel(new Recording.Channel(GPS_SPEED, "GPS speed", "km/h", "mph", 1,
                ValueDefinition.Source.SENSOR));
        b.sample(100, gps, 42.5, null);
        return b.build();
    }
}
