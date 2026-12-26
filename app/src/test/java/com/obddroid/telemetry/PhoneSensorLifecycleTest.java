package com.obddroid.telemetry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.pm.PackageManager;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.After;
import org.junit.Test;

/**
 * GPS and the motion sensor over several visits to Live Data (obd-hojh): the phone has one
 * listener however often the screen opens, none once it is closed or the sensor is switched off,
 * and a fix after that does no harm. A screen gets the manager and starts it when it opens, and
 * releases it when it closes, as LiveDataActivity does.
 */
public class PhoneSensorLifecycleTest {

    private static final FakePhone PHONE = FakePhone.PHONE;

    private final ValueStore store = LinkService.get().values();
    private final Object firstScreen = new Object();
    private final Object secondScreen = new Object();

    @After
    public void switchOff() {
        PHONE.locationPermission = PackageManager.PERMISSION_GRANTED;
        gps().stop();
        motion().stop();
    }

    private static GpsTelemetryManager gps() {
        return GpsTelemetryManager.get(PHONE);
    }

    private static SensorTelemetryManager motion() {
        return SensorTelemetryManager.get(PHONE);
    }

    private boolean isRegistered(ValueKey key) {
        return store.definition(key.service(), key.pid(), key.field()) != null;
    }

    // ---- GPS ---------------------------------------------------------------------------------

    @Test
    public void gpsSwitchedOffAfterTheScreenWasOpenedTwiceLeavesNoListenerAndAFixDoesNotThrow() {
        gps().start(firstScreen);
        gps().start(secondScreen);
        PHONE.location.deliverFix(42.25);
        assertEquals(42.25, LiveValues.number(store, GpsTelemetryManager.LATITUDE), 0.0);

        gps().stop();

        PHONE.location.deliverFix(42.5);
        assertEquals(0, PHONE.location.listeners.size());
        assertFalse(gps().isActive());
        assertFalse(isRegistered(GpsTelemetryManager.LATITUDE));
    }

    @Test
    public void gpsHasOneListenerHoweverOftenTheScreenOpens() {
        for (int visit = 0; visit < 3; visit++) {
            Object screen = new Object();
            gps().start(screen);
            gps().start(screen); // it comes to the front again
            assertEquals(1, PHONE.location.listeners.size());
            gps().release(screen);
            assertEquals(0, PHONE.location.listeners.size());
        }
    }

    @Test
    public void gpsGoesOffWithTheLastScreenAndItsReadingIsDropped() {
        gps().start(firstScreen);
        PHONE.location.deliverFix(42.25);

        gps().release(firstScreen);

        assertEquals(0, PHONE.location.listeners.size());
        assertFalse(gps().isActive());
        assertNull(store.get(GpsTelemetryManager.LATITUDE));
        // Settings > Values to read lists what is registered
        assertTrue(isRegistered(GpsTelemetryManager.LATITUDE));
    }

    @Test
    public void gpsStaysOnForAScreenThatOpenedBeforeTheOtherClosed() {
        gps().start(firstScreen);
        gps().start(secondScreen);

        gps().release(firstScreen);
        gps().release(firstScreen); // onPause and then onDestroy

        PHONE.location.deliverFix(42.25);
        assertEquals(42.25, LiveValues.number(store, GpsTelemetryManager.LATITUDE), 0.0);
        gps().release(secondScreen);
        assertEquals(0, PHONE.location.listeners.size());
    }

    @Test
    public void gpsStartsOnceThePermissionIsGranted() {
        PHONE.locationPermission = PackageManager.PERMISSION_DENIED;
        gps().start(firstScreen);
        assertFalse(gps().isActive());
        assertEquals(0, PHONE.location.listeners.size());

        PHONE.locationPermission = PackageManager.PERMISSION_GRANTED;
        gps().start(firstScreen);

        assertTrue(gps().isActive());
        assertEquals(1, PHONE.location.listeners.size());
    }

    // ---- a recording or Remote Telemetry ------------------------------------------------------

    @Test
    public void aRecordingKeepsTheSensorsOnAfterTheScreenClosesUntilItEnds() {
        Object recording = new Object();
        gps().start(firstScreen);
        motion().start(firstScreen);
        gps().keepOn(recording);
        motion().keepOn(recording);

        gps().release(firstScreen);
        motion().release(firstScreen);
        PHONE.location.deliverFix(42.25);
        assertEquals(42.25, LiveValues.number(store, GpsTelemetryManager.LATITUDE), 0.0);
        assertEquals(1, PHONE.sensors.listeners.size());

        gps().release(recording);
        motion().release(recording);
        assertEquals(0, PHONE.location.listeners.size());
        assertEquals(0, PHONE.sensors.listeners.size());
    }

    @Test
    public void aRecordingSwitchesNothingOnAndTheUserCanSwitchOffDuringIt() {
        Object recording = new Object();
        gps().keepOn(recording);
        assertEquals(0, PHONE.location.listeners.size());

        gps().start(firstScreen);
        gps().stop();
        gps().release(firstScreen);
        assertEquals(0, PHONE.location.listeners.size());
        PHONE.location.deliverFix(42.25);
        assertNull(store.get(GpsTelemetryManager.LATITUDE));

        // Switched on again while the recording still runs
        gps().start(secondScreen);
        gps().release(secondScreen);
        assertEquals(1, PHONE.location.listeners.size());
        gps().release(recording);
        assertEquals(0, PHONE.location.listeners.size());
    }

    // ---- motion ------------------------------------------------------------------------------

    @Test
    public void motionSwitchedOffAfterTheScreenWasOpenedTwiceLeavesNoListenerAndAReadingDoesNotThrow()
            throws Exception {
        motion().start(firstScreen);
        motion().start(secondScreen);
        PHONE.sensors.deliverAcceleration(1.5f, 0f, 0f);
        assertEquals(1.5, LiveValues.number(store, SensorTelemetryManager.ACC_X), 0.0);

        motion().stop();

        PHONE.sensors.deliverAcceleration(2.5f, 0f, 0f);
        assertEquals(0, PHONE.sensors.listeners.size());
        assertFalse(motion().isActive());
        assertFalse(isRegistered(SensorTelemetryManager.ACC_X));
    }

    @Test
    public void motionHasOneListenerHoweverOftenTheScreenOpens() {
        for (int visit = 0; visit < 3; visit++) {
            Object screen = new Object();
            motion().start(screen);
            motion().start(screen); // it comes to the front again
            assertEquals(1, PHONE.sensors.listeners.size());
            motion().release(screen);
            assertEquals(0, PHONE.sensors.listeners.size());
        }
    }

    @Test
    public void motionGoesOffWithTheLastScreenAndItsReadingIsDropped() throws Exception {
        motion().start(firstScreen);
        motion().start(secondScreen);
        PHONE.sensors.deliverAcceleration(1.5f, 0f, 0f);

        motion().release(firstScreen);
        assertTrue(motion().isActive());
        assertNotNull(store.get(SensorTelemetryManager.ACC_X));
        motion().release(secondScreen);

        assertEquals(0, PHONE.sensors.listeners.size());
        assertFalse(motion().isActive());
        assertNull(store.get(SensorTelemetryManager.ACC_X));
        assertTrue(isRegistered(SensorTelemetryManager.ACC_X));
    }
}
