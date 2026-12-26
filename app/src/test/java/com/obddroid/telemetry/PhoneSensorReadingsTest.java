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

import java.util.LinkedHashMap;
import java.util.Map;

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
    private final FakeClock clock = new FakeClock();

    @Before
    public void setUp() {
        switchOff();
        gps.setClock(clock);
    }

    @After
    public void tearDown() {
        switchOff();
        gps.setClock(null);
    }

    private void switchOff() {
        gps.stop();
        motion.stop();
        PHONE.location.missingProviders.clear();
    }

    private void assertNoGpsReading() {
        for (ValueKey key : GpsTelemetryManager.valueKeys()) {
            assertNull(key.toString(), number(key));
        }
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

        assertNoGpsReading();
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

    @Test
    public void whenNoFixComesAnyMoreTheReadingsGoAfterTenSeconds() {
        gps.start(screen);
        PHONE.location.deliver(Fix.moving(1, 42.25));

        clock.pass(9_999);
        assertMoving(42.25);
        clock.pass(1);
        assertNoGpsReading();

        // GPS is still on, and out of the tunnel the next fix shows them again
        assertTrue(gps.isActive());
        assertNotNull(store.definition(SPEED.service(), SPEED.pid(), SPEED.field()));
        assertEquals(0, clock.tasks.size());
        PHONE.location.deliver(Fix.moving(60, 42.5));
        assertMoving(42.5);
        clock.pass(10_000);
        assertNoGpsReading();
    }

    @Test
    public void eachFixStartsTheTenSecondsAgain() {
        gps.start(screen);
        for (int second = 0; second < 60; second += 6) {
            PHONE.location.deliver(Fix.moving(second, 42.25));
            assertEquals(1, clock.tasks.size());
            clock.pass(6_000);
            assertMoving(42.25);
        }
        clock.pass(4_000);
        assertNoGpsReading();
    }

    @Test
    public void aNetworkFixThatIsNotUsedDoesNotKeepTheGpsReadings() {
        gps.start(screen);
        PHONE.location.deliver(Fix.moving(10, 42.25));
        clock.pass(4_000);
        PHONE.location.deliver(Fix.positionOnly(LocationManager.NETWORK_PROVIDER, 14, 42.5));
        assertMoving(42.25);

        clock.pass(6_000);

        assertNoGpsReading();
    }

    @Test
    public void afterThePhoneSleptTheOldReadingsGoWithinASecond() {
        gps.start(screen);
        PHONE.location.deliver(Fix.moving(1, 42.25));

        clock.sleep(600_000);
        clock.pass(1_000);

        assertNoGpsReading();
    }

    @Test
    public void nothingIsTimedOnceGpsIsOff() {
        gps.start(screen);
        PHONE.location.deliver(Fix.moving(1, 42.25));
        gps.release(screen);
        assertEquals(0, clock.tasks.size());

        gps.start(screen);
        PHONE.location.deliver(Fix.moving(2, 42.25));
        PHONE.location.switchOff(LocationManager.GPS_PROVIDER);
        assertEquals(0, clock.tasks.size());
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

    /** An invented clock; as on a phone, its tasks wait while the phone sleeps. */
    private static final class FakeClock implements GpsTelemetryManager.Clock {
        /** What is to run, and how many milliseconds awake from now. */
        final Map<Runnable, Long> tasks = new LinkedHashMap<>();
        private long nowMillis = 5_000;

        @Override
        public long elapsedNanos() {
            return nowMillis * 1_000_000L;
        }

        @Override
        public void postDelayed(Runnable task, long delayMillis) {
            tasks.put(task, delayMillis);
        }

        @Override
        public void remove(Runnable task) {
            tasks.remove(task);
        }

        /** The phone is awake for this long. */
        void pass(long millis) {
            for (long i = 0; i < millis; i++) {
                nowMillis++;
                tasks.replaceAll((task, left) -> left - 1);
                for (Runnable task : new LinkedHashMap<>(tasks).keySet()) {
                    if (tasks.get(task) <= 0) {
                        tasks.remove(task);
                        task.run();
                    }
                }
            }
        }

        void sleep(long millis) {
            nowMillis += millis;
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
