package com.obddroid.connection;

import static org.junit.Assert.assertEquals;

import com.obddroid.connection.LiveDataUsers.User;

import org.junit.Test;

import java.lang.reflect.Proxy;

/** Leaving a screen does not end the polling under a CSV recording (obd-85fd). */
public class LiveDataUsersTest {

    private int stops;
    private final ObdLink link = (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(),
            new Class<?>[]{ObdLink.class}, (proxy, method, args) -> {
                if (!method.getName().equals("stopActivity")) {
                    throw new UnsupportedOperationException(method.getName());
                }
                stops++;
                return null;
            });
    private final LiveDataUsers users = new LiveDataUsers(() -> link);

    @Test
    public void aClosedScreenStopsThePolling() {
        users.begin(User.LIVE_DATA);
        users.end(User.LIVE_DATA);
        assertEquals(1, stops);
    }

    @Test
    public void aRecordingKeepsThePollingWhenLiveDataClosesAndStopsItAtItsEnd() {
        users.begin(User.LIVE_DATA);
        users.begin(User.RECORDING);
        users.end(User.LIVE_DATA);
        assertEquals(0, stops);

        users.end(User.RECORDING);
        assertEquals(1, stops);
    }

    @Test
    public void aRecordingKeepsThePollingWhenAnotherScreenClosesToo() {
        users.begin(User.RECORDING);
        for (User screen : new User[]{User.FUEL_ECONOMY, User.TRACK_MODE}) {
            users.begin(screen);
            users.end(screen);
        }
        assertEquals(0, stops);
    }

    @Test
    public void theEndOfARecordingLeavesThePollingToAnOpenScreen() {
        users.begin(User.LIVE_DATA);
        users.begin(User.RECORDING);
        users.end(User.RECORDING);
        assertEquals(0, stops);
    }

    @Test
    public void withoutALinkThereIsNothingToStop() {
        LiveDataUsers unlinked = new LiveDataUsers(() -> null);
        unlinked.begin(User.RECORDING);
        unlinked.end(User.RECORDING);
        assertEquals(0, stops);
    }
}
