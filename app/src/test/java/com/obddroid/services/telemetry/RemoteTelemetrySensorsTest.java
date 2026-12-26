package com.obddroid.services.telemetry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;

import org.junit.After;
import org.junit.Test;

/**
 * Remote Telemetry goes on after Live Data closes, and so do GPS and the motion sensor if they
 * are on; they go off when it is stopped (obd-hojh). Nothing is sent: it stops long before the
 * first publication, and the server's name cannot exist.
 */
public class RemoteTelemetrySensorsTest {

    private static final FakePhone PHONE = FakePhone.PHONE;

    private final GpsTelemetryManager gps = GpsTelemetryManager.get(PHONE);
    private final SensorTelemetryManager motion = SensorTelemetryManager.get(PHONE);
    private final RemoteTelemetryManager remote = new RemoteTelemetryManager(PHONE);

    @After
    public void switchOff() {
        remote.stop();
        gps.stop();
        motion.stop();
    }

    @Test
    public void theSensorsStayOnFromTheScreensEndUntilSharingStops() {
        PHONE.getSharedPreferences(null, 0).edit()
                .putString(RemoteTelemetryManager.PREF_HOST, "telemetry.invalid")
                .putString(RemoteTelemetryManager.PREF_UPDATE_PERIOD, "3600")
                .apply();
        Object screen = new Object();
        gps.start(screen);
        motion.start(screen);
        assertTrue(remote.start());

        gps.release(screen);
        motion.release(screen);
        assertEquals(1, PHONE.location.listeners.size());
        assertEquals(1, PHONE.sensors.listeners.size());

        remote.stop();
        assertEquals(0, PHONE.location.listeners.size());
        assertEquals(0, PHONE.sensors.listeners.size());
    }
}
