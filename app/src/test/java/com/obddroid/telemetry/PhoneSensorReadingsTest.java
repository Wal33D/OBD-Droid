package com.obddroid.telemetry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.location.Location;
import android.location.LocationManager;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * What the GPS and motion managers put in the store (obd-2g1m): only what the latest fix says, and
 * the acceleration as the phone measures it. All readings are invented.
 */
public class PhoneSensorReadingsTest {

    private static final FakePhone PHONE = FakePhone.PHONE;
    private static final ValueKey ALTITUDE = ValueKey.of(0x01, 0xF102, "gps_altitude");
    private static final ValueKey BEARING = ValueKey.of(0x01, 0xF103, "gps_bearing");
    private static final ValueKey SPEED = ValueKey.of(0x01, 0xF104, "gps_speed");
    private static final ValueKey ACC_Z = ValueKey.of(0x01, 0xF122, "acc_z");

    private final ValueStore store = LinkService.get().values();
    private final GpsTelemetryManager gps = GpsTelemetryManager.get(PHONE);
    private final SensorTelemetryManager motion = SensorTelemetryManager.get(PHONE);
    private final Object screen = new Object();

    @Before
    @After
    public void switchOff() {
        gps.stop();
        motion.stop();
        PHONE.location.missingProviders.clear();
    }

    private Double number(ValueKey key) {
        return LiveValues.number(store, key);
    }

    private void assertMoving(double latitude) {
        assertEquals(latitude, number(GpsTelemetryManager.LATITUDE), 0.0);
        assertEquals(200.0, number(ALTITUDE), 0.0);
        assertEquals(90.0, number(BEARING), 0.0);
        assertEquals(72.0, number(SPEED), 1e-6);
    }

    // ---- GPS ---------------------------------------------------------------------------------

    @Test
    public void aFixWithoutSpeedBearingAndAltitudeTakesThoseOfTheEarlierFixAway() {
        gps.start(screen);
        PHONE.location.deliver(Fix.moving(1, 42.25));
        assertMoving(42.25);

        PHONE.location.deliver(Fix.positionOnly(LocationManager.GPS_PROVIDER, 2, 42.5));

        assertEquals(42.5, number(GpsTelemetryManager.LATITUDE), 0.0);
        assertNull(number(ALTITUDE));
        assertNull(number(BEARING));
        assertNull(number(SPEED));
        // Settings still lists them, and the next full fix shows them again
        assertNotNull(store.definition(SPEED.service(), SPEED.pid(), SPEED.field()));
        PHONE.location.deliver(Fix.moving(3, 42.75));
        assertMoving(42.75);
    }

    @Test
    public void switchingGpsOffInThePhoneTakesItsReadingsAway() {
        gps.start(screen);
        PHONE.location.deliver(Fix.moving(1, 42.25));

        PHONE.location.switchOff(LocationManager.NETWORK_PROVIDER);
        assertMoving(42.25);
        PHONE.location.switchOff(LocationManager.GPS_PROVIDER);

        for (ValueKey key : GpsTelemetryManager.valueKeys()) {
            assertNull(key.toString(), number(key));
        }
        // The network's position is then taken at once
        PHONE.location.deliver(Fix.positionOnly(LocationManager.NETWORK_PROVIDER, 2, 42.5));
        assertEquals(42.5, number(GpsTelemetryManager.LATITUDE), 0.0);
        assertNull(number(SPEED));
    }

    @Test
    public void aNetworkFixReplacesAGpsFixOnlyWhenGpsHasGoneQuiet() {
        gps.start(screen);
        PHONE.location.deliver(Fix.moving(10, 42.25));

        PHONE.location.deliver(Fix.positionOnly(LocationManager.NETWORK_PROVIDER, 11, 42.5));
        assertMoving(42.25);

        PHONE.location.deliver(Fix.positionOnly(LocationManager.NETWORK_PROVIDER, 15, 42.5));
        assertEquals(42.5, number(GpsTelemetryManager.LATITUDE), 0.0);
        assertNull(number(SPEED));
    }

    @Test
    public void aPhoneWithoutGpsUsesTheNetworksPosition() {
        PHONE.location.missingProviders.add(LocationManager.GPS_PROVIDER);

        gps.start(screen);

        assertTrue(gps.isActive());
        assertEquals(1, PHONE.location.listeners.size());
        PHONE.location.deliver(Fix.positionOnly(LocationManager.NETWORK_PROVIDER, 1, 42.25));
        assertEquals(42.25, number(GpsTelemetryManager.LATITUDE), 0.0);
    }

    // ---- motion ------------------------------------------------------------------------------

    @Test
    public void anAccelerationAboveGravityIsNotCutOff() throws Exception {
        motion.start(screen);

        PHONE.sensors.deliverAcceleration(12.5f, -14.25f, 25f);

        assertEquals(12.5, number(SensorTelemetryManager.ACC_X), 0.0);
        assertEquals(-14.25, number(SensorTelemetryManager.ACC_Y), 0.0);
        assertEquals(25.0, number(ACC_Z), 0.0);
    }

    @Test
    public void aGaugesScaleGoesToTwiceGravity() {
        motion.start(screen);

        for (ValueKey key : SensorTelemetryManager.valueKeys()) {
            ValueDefinition definition = store.definition(key.service(), key.pid(), key.field());
            assertEquals(-19.62, definition.min(), 0.0);
            assertEquals(19.62, definition.max(), 0.0);
        }
    }

    /** An invented fix; the Location of a JVM test keeps nothing. */
    private static final class Fix extends Location {
        private final String provider;
        private final long seconds;
        private final double latitude;
        private final boolean moving;

        private Fix(String provider, long seconds, double latitude, boolean moving) {
            super(provider);
            this.provider = provider;
            this.seconds = seconds;
            this.latitude = latitude;
            this.moving = moving;
        }

        /** A GPS fix at 20 m/s to the east, 200 m up. */
        static Fix moving(long seconds, double latitude) {
            return new Fix(LocationManager.GPS_PROVIDER, seconds, latitude, true);
        }

        static Fix positionOnly(String provider, long seconds, double latitude) {
            return new Fix(provider, seconds, latitude, false);
        }

        @Override
        public String getProvider() {
            return provider;
        }

        @Override
        public long getElapsedRealtimeNanos() {
            return seconds * 1_000_000_000L;
        }

        @Override
        public double getLatitude() {
            return latitude;
        }

        @Override
        public boolean hasAltitude() {
            return moving;
        }

        @Override
        public double getAltitude() {
            return 200;
        }

        @Override
        public boolean hasBearing() {
            return moving;
        }

        @Override
        public float getBearing() {
            return 90;
        }

        @Override
        public boolean hasSpeed() {
            return moving;
        }

        @Override
        public float getSpeed() {
            return 20;
        }
    }
}
