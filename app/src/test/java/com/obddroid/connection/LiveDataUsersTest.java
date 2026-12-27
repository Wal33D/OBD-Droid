package com.obddroid.connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Proxy;

/** The live data polling goes on until its last user is gone (obd-85fd, obd-zfce). */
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

    private final Object liveData = new Object();
    private final Object recording = new Object();

    @Test
    public void aClosedScreenStopsThePolling() {
        users.begin(liveData);
        users.end(liveData);
        assertEquals(1, stops);
    }

    @Test
    public void aRecordingKeepsThePollingWhenLiveDataClosesAndStopsItAtItsEnd() {
        users.begin(liveData);
        users.begin(recording);
        users.end(liveData);
        assertEquals(0, stops);

        users.end(recording);
        assertEquals(1, stops);
    }

    @Test
    public void aRecordingKeepsThePollingWhenAnotherScreenClosesToo() {
        users.begin(recording);
        for (Object screen : new Object[]{new Object(), new Object()}) {
            users.begin(screen);
            users.end(screen);
        }
        assertEquals(0, stops);
    }

    @Test
    public void theEndOfARecordingLeavesThePollingToAnOpenScreen() {
        users.begin(liveData);
        users.begin(recording);
        users.end(recording);
        assertEquals(0, stops);
    }

    /** A new Live Data can be in front before Android destroys the old one (obd-zfce). */
    @Test
    public void theLateEndOfAnOldScreenDoesNotStopThePollingUnderANewOne() {
        Object newLiveData = new Object();
        users.begin(liveData);
        users.begin(newLiveData);
        users.end(liveData);
        assertEquals(0, stops);

        users.end(newLiveData);
        assertEquals(1, stops);
    }

    /** It ends when it finishes and again when it is destroyed. */
    @Test
    public void theSecondEndOfAScreenDoesNothing() {
        users.begin(liveData);
        users.begin(liveData);
        users.end(liveData);
        users.end(liveData);
        assertEquals(1, stops);
    }

    @Test
    public void whatIsNotAUserStopsThePollingOnlyWhileNobodyNeedsIt() {
        users.begin(recording);
        assertTrue(users.isNeeded());
        assertFalse(users.stopUnlessNeeded(link));
        assertEquals(0, stops);

        users.end(recording);
        assertFalse(users.isNeeded());
        assertTrue(users.stopUnlessNeeded(link));
        assertEquals(2, stops);
    }

    @Test
    public void withoutALinkThereIsNothingToStop() {
        LiveDataUsers unlinked = new LiveDataUsers(() -> null);
        unlinked.begin(recording);
        unlinked.end(recording);
        assertEquals(0, stops);
        assertFalse(unlinked.isNeeded());
    }
}
