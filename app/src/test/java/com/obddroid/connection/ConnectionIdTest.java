package com.obddroid.connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** obd-dw35: every adapter connection has a name of its own, for as long as it lasts. */
public class ConnectionIdTest {

    private final LinkService service = new LinkService();
    private NewEngineLink link;

    @Before
    public void setUp() {
        link = new NewEngineLink(null, Runnable::run, service.values(), new NewEngineLink.Messages() {
            @Override
            public String unableToConnect() {
                return "unable to connect";
            }

            @Override
            public String connectionLost() {
                return "connection lost";
            }

            @Override
            public String adapterNotResponding() {
                return "adapter not responding";
            }
        });
        service.adopt(link);
    }

    @After
    public void tearDown() {
        link.dispose();
    }

    @Test
    public void aConnectionKeepsItsNameUntilItEnds() {
        assertNull(service.connectionId());

        link.setState(ConnectionState.CONNECTING);
        String name = service.connectionId();
        assertNotNull(name);
        link.setState(ConnectionState.CONNECTED);
        assertEquals(name, service.connectionId());

        link.setState(ConnectionState.OFFLINE);
        assertNull(service.connectionId());
    }

    @Test
    public void theNextConnectionHasAnotherName() {
        link.setState(ConnectionState.CONNECTING);
        link.setState(ConnectionState.CONNECTED);
        String first = service.connectionId();

        // Another adapter picked while this one is connected: there is no OFFLINE between them
        link.setState(ConnectionState.CONNECTING);
        String second = service.connectionId();
        assertNotEquals(first, second);

        link.setState(ConnectionState.OFFLINE);
        link.setState(ConnectionState.CONNECTING);
        assertNotEquals(first, service.connectionId());
        assertNotEquals(second, service.connectionId());
    }

    @Test
    public void aConnectionReportedOnlyWhenOpenHasAName() {
        link.setState(ConnectionState.CONNECTED);

        assertNotNull(service.connectionId());
    }

    @Test
    public void listenersAlreadySeeTheNewName() {
        List<String> seen = new ArrayList<>();
        service.addListener(new ObdLink.Listener() {
            @Override
            public void onConnectionState(ConnectionState state) {
                seen.add(service.connectionId());
            }
        });

        link.setState(ConnectionState.CONNECTING);
        assertNotNull(seen.get(0));
        assertEquals(service.connectionId(), seen.get(0));

        link.setState(ConnectionState.OFFLINE);
        assertNull(seen.get(1));
    }

    /** It tells a recording whether the same adapter came back (obd-9nms). */
    @Test
    public void anAdapterKeepsItsIdOverConnections() {
        assertNull(link.adapterId());
        link.connectNetwork("127.0.0.1", 1);
        String first = link.adapterId();
        assertNotNull(first);

        link.connectNetwork("127.0.0.1", 2);
        assertNotEquals(first, link.adapterId());

        link.connectNetwork("127.0.0.1", 1);
        assertEquals(first, link.adapterId());
    }
}
