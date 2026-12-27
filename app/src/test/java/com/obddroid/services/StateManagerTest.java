package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.connection.ObdLink;
import com.obddroid.connection.ProtocolEngine;
import com.obddroid.obd.ObdProt;
import com.obddroid.services.StateManager.CleanupLevel;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The state cleanup: which adapter commands it sends, and what it reports, on which engine. */
public class StateManagerTest {

    @Test
    public void theNewEngineIsNeverResetBehindItsBack() throws Exception {
        for (CleanupLevel level : CleanupLevel.values()) {
            assertFalse(level.toString(), StateManager.resetsAdapter(level, ProtocolEngine.NEW));
            List<String> sent = new ArrayList<>();
            StateManager.resetAdapter(link(ProtocolEngine.NEW, sent), level);
            assertEquals(level.toString(), Collections.emptyList(), sent);
        }
    }

    @Test
    public void theOldEngineIsResetAsBefore() throws Exception {
        assertFalse(StateManager.resetsAdapter(CleanupLevel.SOFT, ProtocolEngine.LEGACY));
        assertFalse(StateManager.resetsAdapter(CleanupLevel.NORMAL, ProtocolEngine.LEGACY));
        assertTrue(StateManager.resetsAdapter(CleanupLevel.HARD, ProtocolEngine.LEGACY));
        assertTrue(StateManager.resetsAdapter(CleanupLevel.FULL, ProtocolEngine.LEGACY));

        List<String> sent = new ArrayList<>();
        StateManager.resetAdapter(link(ProtocolEngine.LEGACY, sent), CleanupLevel.HARD);
        assertEquals(Arrays.asList("ATD", "ATH0"), sent);
    }

    /** obd-0vh: the new engine keeps the addresses for the connection, so they are no failure. */
    @Test
    public void knownEcuAddressesFailTheCleanupOnTheOldEngineOnly() {
        assertTrue(StateManager.cleanupState(ObdProt.OBD_SVC_CTRL_MODE, linkThatKnowsAnEcu(ProtocolEngine.NEW, false)));
        assertTrue(StateManager.cleanupState(ObdProt.OBD_SVC_NONE, linkThatKnowsAnEcu(ProtocolEngine.NEW, false)));
        assertFalse(StateManager.cleanupState(ObdProt.OBD_SVC_NONE, linkThatKnowsAnEcu(ProtocolEngine.LEGACY, false)));
    }

    @Test
    public void aServiceThatKeepsRunningStillFailsTheCleanup() {
        assertFalse(StateManager.cleanupState(ObdProt.OBD_SVC_CTRL_MODE, linkThatKnowsAnEcu(ProtocolEngine.NEW, true)));
    }

    /** Else the recording pauses a minute after a service was left on the home screen (obd-cl1l). */
    @Test
    public void aRecordingKeepsItsReadingsThroughTheCleanup() {
        LiveDataUsers users = LinkService.get().liveDataUsers();
        Object recording = new Object();
        for (int service : new int[]{ObdProt.OBD_SVC_DATA, ObdProt.OBD_SVC_READ_CODES, ObdProt.OBD_SVC_CTRL_MODE}) {
            Polling polling = new Polling(ProtocolEngine.NEW);
            users.begin(recording);
            try {
                assertTrue("reports success", StateManager.cleanupState(service, polling.link));
            } finally {
                users.end(recording);
            }
            assertTrue(polling.active);

            assertTrue(StateManager.cleanupState(service, polling.link));
            assertFalse("without a recording it stops", polling.active);
        }
    }

    /** What is active there is the service that was left, not the polling. */
    @Test
    public void theOldEnginesServiceIsStoppedDuringARecordingToo() {
        LiveDataUsers users = LinkService.get().liveDataUsers();
        Object recording = new Object();
        Polling service = new Polling(ProtocolEngine.LEGACY);
        users.begin(recording);
        try {
            assertTrue(StateManager.cleanupState(ObdProt.OBD_SVC_VEH_INFO, service.link));
        } finally {
            users.end(recording);
        }
        assertFalse(service.active);
    }

    @Test
    public void withoutALinkTheCleanupSucceeds() {
        assertTrue(StateManager.cleanupState(ObdProt.OBD_SVC_CTRL_MODE, null));
    }

    /** A link that is active until it is stopped. */
    private static final class Polling {
        boolean active = true;
        final ObdLink link;

        Polling(ProtocolEngine engine) {
            link = (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(), new Class<?>[]{ObdLink.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "engine":
                                return engine;
                            case "isActive":
                                return active;
                            case "stopActivity":
                                active = false;
                                return null;
                            case "ecuAddresses":
                                return Collections.emptySet();
                            case "clearEcuSelection":
                                return null;
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }
    }

    /** A link on {@code engine} that knows one ECU address and never forgets it. */
    private static ObdLink linkThatKnowsAnEcu(ProtocolEngine engine, boolean active) {
        return (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(), new Class<?>[]{ObdLink.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "engine":
                            return engine;
                        case "isActive":
                            return active;
                        case "ecuAddresses":
                            return Collections.singleton(0x7E8);
                        case "stopActivity":
                        case "clearEcuSelection":
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    /** A link on {@code engine} that records the raw commands it is given; nothing else is called. */
    private static ObdLink link(ProtocolEngine engine, List<String> sent) {
        return (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(), new Class<?>[]{ObdLink.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "engine":
                            return engine;
                        case "sendRaw":
                            sent.add((String) args[0]);
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }
}
