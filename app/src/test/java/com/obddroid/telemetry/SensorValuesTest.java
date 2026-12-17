package com.obddroid.telemetry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.LiveValues;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

/** Phone-sensor values as registered definitions in the value store (obd-7ba.5). */
public class SensorValuesTest {

    @Test
    public void definitionIsASensorInTheReservedRange() {
        ValueDefinition d = SensorValues.define(0xF100, "GPS_LATITUDE", "Latitude", "°", 6, -90, 90);
        assertEquals(ValueDefinition.Source.SENSOR, d.source());
        assertEquals(ValueStore.RESERVED_SERVICE, d.service());
        assertTrue(ValueStore.isReserved(d.service(), d.pid()));
        assertEquals("gps_latitude", d.field());
        assertEquals("GPS_LATITUDE", d.mnemonic());
        assertEquals("Latitude", d.label());
        assertEquals("°", d.unitMetric());
        assertEquals("°", d.unitImperial());
        assertEquals(6, d.decimals());
    }

    @Test
    public void publishedValuesAreReadByKey() {
        ValueStore store = new ValueStore(PidTable.standard(), new VirtualClock(0));
        store.register(SensorValues.define(GpsTelemetryManager.LATITUDE.pid(), "GPS_LATITUDE", "Latitude", "°", 6,
                -90, 90));
        store.publish(ValueStore.RESERVED_SERVICE, GpsTelemetryManager.LATITUDE.pid(),
                GpsTelemetryManager.LATITUDE.field(), 42.25, null);
        assertEquals(42.25, LiveValues.number(store, GpsTelemetryManager.LATITUDE), 0.0);
    }

    @Test
    public void sensorKeysUseTheirReservedPids() {
        assertEquals(0xF100, GpsTelemetryManager.LATITUDE.pid());
        assertEquals(0xF101, GpsTelemetryManager.LONGITUDE.pid());
        assertEquals(0xF120, SensorTelemetryManager.ACC_X.pid());
        assertEquals(0xF121, SensorTelemetryManager.ACC_Y.pid());
        assertTrue(GpsTelemetryManager.isGpsPid(0xF104));
        assertFalse(GpsTelemetryManager.isGpsPid(0xF105));
        assertTrue(SensorTelemetryManager.isMotionPid(0xF122));
        assertFalse(SensorTelemetryManager.isMotionPid(0xF123));
        assertFalse(SensorTelemetryManager.isMotionPid(0xF100));
    }
}
