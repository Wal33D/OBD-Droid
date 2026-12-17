package com.obddroid.connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.PidTable;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** The new engine behind the app's link interface, on the demo source and a refused socket. */
public class NewEngineLinkTest {

    private final List<ConnectionState> states = new CopyOnWriteArrayList<>();
    private final List<String> statuses = new CopyOnWriteArrayList<>();
    private final List<String> messages = new CopyOnWriteArrayList<>();
    private NewEngineLink link;

    @Before
    public void setUp() throws IOException {
        link = new NewEngineLink(null, Runnable::run, new NewEngineLink.Messages() {
            @Override
            public String unableToConnect() {
                return "unable to connect";
            }

            @Override
            public String connectionLost() {
                return "connection lost";
            }
        }, table());
        link.addListener(new ObdLink.Listener() {
            @Override
            public void onConnectionState(ConnectionState state) {
                states.add(state);
            }

            @Override
            public void onStatus(String status) {
                statuses.add(status);
            }

            @Override
            public void onMessage(String text) {
                messages.add(text);
            }
        });
    }

    @After
    public void tearDown() {
        link.dispose();
    }

    @Test
    public void demoReachesTheVehicleWithoutAnAdapterConnection() throws Exception {
        link.startDemo();
        assertTrue(link.isDemoRunning());
        awaitStatus("VEHICLE_CONNECTED");
        assertTrue("states: " + states, states.isEmpty());
        assertEquals(ConnectionState.NONE, link.state());

        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ObdResult<List<Dtc>>> codes = new AtomicReference<>();
        link.readDtcs(Dtc.Kind.STORED, r -> {
            codes.set(r);
            done.countDown();
        });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(codes.get().toString(), codes.get().isOk());
        List<String> stored = new ArrayList<>();
        for (Dtc d : codes.get().value()) {
            stored.add(d.code());
        }
        assertTrue("stored: " + stored, stored.contains("P0301") && stored.contains("P0420"));

        link.stopDemo();
        assertFalse(link.isDemoRunning());
        assertTrue("no message for a demo stop: " + messages, messages.isEmpty());
    }

    @Test
    public void refusedSocketIsAFailedConnect() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        link.connectNetwork("127.0.0.1", port);
        long end = System.currentTimeMillis() + 10_000;
        while (link.state() != ConnectionState.OFFLINE && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        assertEquals(ConnectionState.OFFLINE, link.state());
        assertEquals(ConnectionMedium.NETWORK, link.medium());
        assertEquals(ConnectionState.CONNECTING, states.get(0));
        assertTrue("message: " + messages, messages.contains("unable to connect"));
    }

    private void awaitStatus(String status) throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (!statuses.contains(status) && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        assertTrue("statuses: " + statuses, statuses.contains(status));
    }

    /** The shipped PID table, from the class path or the source tree. */
    private static PidTable table() throws IOException {
        try {
            return PidTable.standard();
        } catch (IllegalStateException e) {
            File dir = new File("src/resources/com/obddroid/link");
            if (!dir.exists()) {
                dir = new File("app/src/resources/com/obddroid/link");
            }
            try (InputStreamReader pids = new InputStreamReader(
                            new FileInputStream(new File(dir, "j1979-pids.tsv")), StandardCharsets.UTF_8);
                    InputStreamReader enums = new InputStreamReader(
                            new FileInputStream(new File(dir, "j1979-enums.tsv")), StandardCharsets.UTF_8)) {
                return PidTable.parse(pids, enums);
            }
        }
    }
}
