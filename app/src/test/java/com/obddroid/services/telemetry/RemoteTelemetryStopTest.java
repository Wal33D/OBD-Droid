package com.obddroid.services.telemetry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import com.obddroid.telemetry.FakePhone;
import com.obddroid.telemetry.GpsTelemetryManager;

import org.junit.After;
import org.junit.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Stopping Remote Telemetry in the middle of a publication leaves "stopped" as the status, not the
 * failure of the interrupted publication (obd-2g1m). The server is a socket of this test on this
 * computer that never answers; the position is invented.
 */
public class RemoteTelemetryStopTest {

    private static final FakePhone PHONE = FakePhone.PHONE;
    private static final int TIMEOUT_MS = 20_000;

    private final SharedPreferences preferences = PHONE.getSharedPreferences(null, 0);
    private final GpsTelemetryManager gps = GpsTelemetryManager.get(PHONE);
    private final RemoteTelemetryManager remote = new RemoteTelemetryManager(PHONE);

    @After
    public void switchOff() {
        remote.stop();
        gps.stop();
        preferences.edit().remove(RemoteTelemetryManager.PREF_PORT).apply();
    }

    @Test
    public void aPublicationInterruptedByStopIsNotRecordedAsAFailure() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(TIMEOUT_MS);
            preferences.edit()
                    .putString(RemoteTelemetryManager.PREF_HOST, "127.0.0.1")
                    .putString(RemoteTelemetryManager.PREF_PORT, String.valueOf(server.getLocalPort()))
                    .putString(RemoteTelemetryManager.PREF_UPDATE_PERIOD, "1")
                    .apply();
            gps.start(this);
            PHONE.location.deliverFix(42.25);
            assertTrue(remote.start());

            try (Socket publication = server.accept()) {
                Thread publisher = publisherThread();
                assertNotNull(publisher);

                remote.stop();

                publisher.join(TIMEOUT_MS);
                assertEquals(Thread.State.TERMINATED, publisher.getState());
            }
        }
        assertEquals(RemoteTelemetryManager.STATUS_STOPPED,
                preferences.getString(RemoteTelemetryManager.PREF_LAST_STATUS_CODE, null));
    }

    private static Thread publisherThread() {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if ("live-data-sharing-publisher".equals(thread.getName())) {
                return thread;
            }
        }
        return null;
    }
}
