package com.obddroid.connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.LinkOptions;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.obd.ObdProt;
import com.obddroid.services.StateManager;
import com.obddroid.services.VehicleManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * The new engine behind the app's link interface: the demo source, a refused socket, a fake adapter.
 * The link reports from its own I/O thread, so tests wait for the event they check last; every
 * recorded event wakes the wait, and nothing sleeps.
 */
public class NewEngineLinkTest {

    /** How long a test waits for an event: generous, so a loaded machine does not fail it. */
    private static final long WAIT_MS = 30_000;

    /** What a fake vehicle returns to leave a command without any reply. */
    private static final String NO_REPLY = "(no reply)";
    /** What a fake vehicle returns to have the adapter close the connection instead of answering. */
    private static final String HANG_UP = "(hang up)";
    /** Recorded among the received commands when the link closes the connection. */
    private static final String CLOSED = "(closed)";

    /** Notified whenever a listener or the fake adapter records something. */
    private final Object events = new Object();

    private final List<ConnectionState> states = new CopyOnWriteArrayList<>();
    private final List<String> statuses = new CopyOnWriteArrayList<>();
    private final List<String> messages = new CopyOnWriteArrayList<>();
    /** What {@link ObdLink#connectionEnd()} says while the listener is told of each state. */
    private final List<ConnectionEnd> ends = new CopyOnWriteArrayList<>();
    private final List<Set<Integer>> ecuReports = new CopyOnWriteArrayList<>();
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

            @Override
            public String adapterNotResponding() {
                return "adapter not responding";
            }
        }, table());
        link.addListener(new ObdLink.Listener() {
            @Override
            public void onConnectionState(ConnectionState state) {
                ends.add(link.connectionEnd());
                record(states, state);
            }

            @Override
            public void onStatus(String status) {
                record(statuses, status);
            }

            @Override
            public void onMessage(String text) {
                record(messages, text);
            }

            @Override
            public void onEcuAddresses(Set<Integer> addresses) {
                record(ecuReports, addresses);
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
        assertTrue(done.await(WAIT_MS, TimeUnit.MILLISECONDS));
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

    /**
     * obd-w78: a vehicle whose PIDs were read with headers off has no known ECU address. Holds
     * whether or not the engine asks for the addresses as well.
     */
    @Test
    public void aConnectedVehicleNeverListsTheUnknownAddress() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = loopbackServer()) {
            connectVehicle(server, received, new HeldReply("0100"));
            assertTrue("the PIDs were read", link.vehicleLink().supportedPids().isSupported(0x0C));
            assertFalse("addresses: " + link.ecuAddresses(), link.ecuAddresses().contains(EcuMessage.UNKNOWN_ECU));
            for (Set<Integer> report : ecuReports) {
                assertFalse("an empty report", report.isEmpty());
                assertFalse("reported: " + report, report.contains(EcuMessage.UNKNOWN_ECU));
            }
            link.disconnect();
        }
    }

    /** obd-w78: the link as it is without addresses. The PIDs are a stand-in for the engine's. */
    @Test
    public void withoutAKnownAddressNothingIsListedOrReported() {
        assertEquals(Collections.emptySet(), NewEngineLink.knownEcus(null));
        assertEquals(Collections.emptySet(), NewEngineLink.knownEcus(new SupportedPids()));
        assertEquals(Collections.emptySet(), NewEngineLink.knownEcus(pidsOf(EcuMessage.UNKNOWN_ECU)));

        link.reportEcus(null);
        link.reportEcus(new SupportedPids());
        link.reportEcus(pidsOf(EcuMessage.UNKNOWN_ECU));
        assertTrue("reported: " + ecuReports, ecuReports.isEmpty());
    }

    /** obd-w78: the link once it has learned the addresses, with the same stand-in. */
    @Test
    public void knownAddressesAreListedAndReportedWithoutTheUnknownOne() {
        Set<Integer> both = new HashSet<>(Arrays.asList(0x7E8, 0x7E9));
        assertEquals(both, NewEngineLink.knownEcus(pidsOf(0x7E9, 0x7E8)));
        assertEquals(both, NewEngineLink.knownEcus(pidsOf(EcuMessage.UNKNOWN_ECU, 0x7E9, 0x7E8)));

        link.reportEcus(pidsOf(EcuMessage.UNKNOWN_ECU, 0x7E9, 0x7E8));
        assertEquals(Collections.singletonList(both), ecuReports);
    }

    /** What the engine holds after these ECUs answered 0100. */
    private static SupportedPids pidsOf(int... ecus) {
        SupportedPids pids = new SupportedPids();
        for (int ecu : ecus) {
            pids.add(ecu, 0x00, new int[] {0x00, 0x10, 0x00, 0x00});
        }
        return pids;
    }

    @Test
    public void refusedSocketIsAFailedConnect() throws Exception {
        int port;
        try (ServerSocket s = loopbackServer()) {
            port = s.getLocalPort();
        }
        link.connectNetwork("127.0.0.1", port);
        // The link goes OFFLINE first and reports the message after: wait for the message.
        await("the failure message", messages, () -> messages.contains("unable to connect"));
        assertEquals(ConnectionState.OFFLINE, link.state());
        assertEquals(ConnectionMedium.NETWORK, link.medium());
        assertEquals(ConnectionState.CONNECTING, states.get(0));
        assertTrue("message: " + messages, messages.contains("unable to connect"));
    }

    @Test
    public void adapterConnectionTakesTheAppsSettings() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = loopbackServer()) {
            Thread adapter = new Thread(() -> fakeElm(server, received), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();

            link.setOptions(() -> LinkOptions.builder()
                    .adaptiveTiming(LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE)
                    .customInitCommand("ATCAF1")
                    .disableCommand("ATI")
                    .preferredProtocol(ElmProtocol.ISO_15765_4_CAN_11_500)
                    .build());
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            // The custom command comes last in the initialisation (after ATAT and ATSP).
            await("ATCAF1", received, () -> received.contains("ATCAF1"));
            link.disconnect();
        }
        assertTrue("sent: " + received, received.contains("ATAT2"));
        assertTrue("sent: " + received, received.contains("ATSP6"));
        assertTrue("sent: " + received, received.contains("ATCAF1"));
        assertFalse("sent: " + received, received.contains("ATI"));
        assertFalse("sent: " + received, received.contains("ATSP0"));
    }

    /**
     * The cleanup after Test Control (StateManager, step 4) used to send ATZ, ATD and ATH0 past
     * the engine, which then never sent its settings again. The fake adapter here forgets its
     * settings on a reset, as a real one does.
     */
    @Test
    public void cleanupLeavesTheAdapterWithTheSettingsOfItsInitialisation() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        List<String> settings = new CopyOnWriteArrayList<>();
        try (ServerSocket server = loopbackServer()) {
            Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
                if (command.equals("ATZ") || command.equals("ATD")) {
                    settings.clear();
                } else if (command.startsWith("AT")) {
                    settings.add(command);
                }
                if (command.equals("ATDPN")) {
                    return "A6";
                }
                if (command.startsWith("0100")) {
                    return "41 00 00 10 00 00";
                }
                return command.startsWith("010C") ? "41 0C 1A F8" : null;
            }), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();

            link.setOptions(() -> LinkOptions.builder()
                    .adaptiveTiming(LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE)
                    .customInitCommand("ATSTFF")
                    .build());
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            awaitQueue();
            List<String> wanted = Arrays.asList("ATE0", "ATH0", "ATAT2", "ATSTFF");
            assertTrue("after connecting: " + settings, settings.containsAll(wanted));
            received.clear();

            StateManager.resetAdapter(link, StateManager.CleanupLevel.FULL);
            StateManager.resetAdapter(link, StateManager.CleanupLevel.HARD);
            awaitQueue();
            link.startLiveData();
            await("a polled request", received, () -> received.contains("010C"));

            assertTrue("after the cleanup: " + settings + ", sent: " + received, settings.containsAll(wanted));
            assertFalse("sent: " + received, received.contains("ATZ"));
            assertFalse("sent: " + received, received.contains("ATD"));
            link.disconnect();
        }
    }

    /** obd-0vh: the addresses are facts of the connection, so the cleanup keeps them and succeeds. */
    @Test
    public void cleanupSucceedsAndKeepsTheEcuAddresses() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicBoolean headers = new AtomicBoolean();
        try (ServerSocket server = loopbackServer()) {
            Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
                if (command.equals("ATH1") || command.equals("ATH0")) {
                    headers.set(command.equals("ATH1"));
                }
                if (command.equals("ATDPN")) {
                    return "A6";
                }
                if (command.startsWith("0100")) {
                    return headers.get() ? "7E8 06 41 00 00 10 00 00" : "41 00 00 10 00 00";
                }
                return command.startsWith("010C") ? "41 0C 1A F8" : null;
            }), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            awaitQueue();
            Set<Integer> engineEcu = Collections.singleton(0x7E8);
            assertEquals(engineEcu, link.ecuAddresses());

            assertTrue(StateManager.cleanupState(ObdProt.OBD_SVC_CTRL_MODE, link));
            awaitQueue();
            assertEquals(engineEcu, link.ecuAddresses());
            link.disconnect();
        }
    }

    @Test
    public void usbConnectionsAskForTheChosenSerialSpeed() {
        // obd-007: the picker's "Serial speed" reaches the USB transport, read at each connection.
        assertEquals("no source: only the usual speeds", 0, link.currentUsbSpeed());
        int[] saved = {500000};
        link.setUsbSpeed(() -> saved[0]);
        assertEquals(500000, link.currentUsbSpeed());
        saved[0] = 9600;
        assertEquals(9600, link.currentUsbSpeed());
        saved[0] = -5;
        assertEquals(0, link.currentUsbSpeed());
        link.setUsbSpeed(() -> {
            throw new IllegalStateException("no preferences");
        });
        assertEquals(0, link.currentUsbSpeed());
        link.setUsbSpeed(null);
        assertEquals(0, link.currentUsbSpeed());
    }

    @Test
    public void unreadableSettingsConnectOnTheDefaults() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = loopbackServer()) {
            Thread adapter = new Thread(() -> fakeElm(server, received), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();

            link.setOptions(() -> {
                throw new IllegalStateException("no preferences");
            });
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            await("ATSP0", received, () -> received.contains("ATSP0"));
            link.disconnect();
        }
        assertEquals(LinkOptions.AdaptiveTiming.ADAPTER, LinkOptions.defaults().adaptiveTiming());
        assertTrue("sent: " + received, received.contains("ATAT1"));
        assertTrue("sent: " + received, received.contains("ATSP0"));
    }

    @Test
    public void closingALiveDataScreenLeavesTheVehicleReachable() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, received);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");

            link.startLiveData();
            await("a polled request", received, () -> received.contains("010C"));
            link.stopActivity();
            awaitStatus("STOPPED");
            assertTrue(VehicleStatus.of(lastStatus()).isVehicleConnected());

            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<ObdResult<List<DecodedValue>>> rpm = new AtomicReference<>();
            link.readCurrent(new int[]{0x0C}, r -> {
                rpm.set(r);
                done.countDown();
            });
            assertTrue(done.await(WAIT_MS, TimeUnit.MILLISECONDS));
            assertTrue(rpm.get().toString(), rpm.get().isOk());
            assertEquals(ConnectionState.CONNECTED, link.state());
            link.disconnect();
        }
    }

    @Test
    public void reconnectingAfterALiveDataScreenStartsClean() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startVehicle(first, received);
            startVehicle(second, received);
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.stopActivity();
            awaitStatus("STOPPED");
            link.disconnect();
            awaitStatus("DISCONNECTED");
            statuses.clear();

            link.connectNetwork("127.0.0.1", second.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            assertFalse("statuses: " + statuses, statuses.contains("STOPPED"));
            link.disconnect();
        }
    }

    /**
     * obd-r5j: live data is on, the car is changed. Car B (PID 0D only) is asked for its own PIDs,
     * never for car A's 0C, and car A's reading is gone from the store.
     */
    @Test
    public void theNextVehicleIsPolledForItsOwnPidsAndShowsNothingOfTheLast() throws Exception {
        List<String> toCarA = new CopyOnWriteArrayList<>();
        List<String> toCarB = new CopyOnWriteArrayList<>();
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startVehicle(first, toCarA);
            Thread carB = new Thread(() -> fakeElm(second, toCarB, command -> {
                if (command.equals("ATDPN")) {
                    return "A6";
                }
                if (command.startsWith("0100")) {
                    return "41 00 00 08 00 00";
                }
                return command.startsWith("010D") ? "41 0D 3C" : null;
            }), "fake-elm");
            carB.setDaemon(true);
            carB.start();

            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("car A's engine speed", toCarA, () -> link.values().latest(0x01, 0x0C, "value") != null);

            link.disconnect();
            await("the disconnect", toCarA, () -> toCarA.contains(CLOSED));
            awaitStatus("DISCONNECTED");
            assertNull("car A's value outlived its connection", link.values().latest(0x01, 0x0C, "value"));
            assertNull(link.vehicleLink().pollPlan());
            assertFalse(link.isActive());

            link.connectNetwork("127.0.0.1", second.getLocalPort());
            await("car B's speed", toCarB, () -> link.values().latest(0x01, 0x0D, "value") != null);
            assertEquals(Collections.singleton(0x0D), link.vehicleLink().pollPlan().periods().keySet());
            assertNull(link.values().latest(0x01, 0x0C, "value"));
            link.stopActivity();
            awaitQueue();
            for (String command : toCarB) {
                assertFalse("car B was asked for car A's PID: " + toCarB, command.startsWith("010C"));
            }
            link.disconnect();
        }
    }

    /** obd-9af: "Values to read" decides which supported PIDs are polled; no saved choice means all. */
    @Test
    public void onlyTheValuesTheUserChoseToReadArePolled() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicReference<Set<String>> saved = new AtomicReference<>(Collections.singleton("01/0C/value"));
        link.setLiveSelection(() -> LiveSelection.of(saved.get(), link.values()));
        try (ServerSocket server = loopbackServer()) {
            startVehicleWithSpeed(server, received);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");

            link.startLiveData();
            await("engine speed, several times", received, () -> Collections.frequency(received, "010C") >= 2);
            assertEquals(Collections.singleton(0x0C), link.vehicleLink().pollPlan().periods().keySet());
            assertNull("a value that was not chosen was read", link.values().latest(0x01, 0x0D, "value"));
            for (String command : received) {
                assertFalse("the vehicle was asked for a PID that was not chosen: " + received,
                        command.startsWith("01") && !command.startsWith("0100") && command.contains("0D"));
            }

            // The setting is read at each start: the live data screen starts again when it comes back
            saved.set(null);
            link.startLiveData();
            await("vehicle speed once every value is chosen", received,
                    () -> link.values().latest(0x01, 0x0D, "value") != null);
            assertEquals(new HashSet<>(Arrays.asList(0x0C, 0x0D)),
                    link.vehicleLink().pollPlan().periods().keySet());

            saved.set(Collections.singleton("01/0D/value"));
            link.startLiveData();
            await("the plan for vehicle speed alone", received,
                    () -> Collections.singleton(0x0D).equals(plannedPids()));
            link.disconnect();
        }
    }

    /**
     * obd-v1he: the vehicle announces the PIDs after 20 and the request for them fails. The log says
     * so once per connection, however often live data starts, and the PIDs that are known are polled.
     */
    @Test
    public void aFailedRangeOfSupportedPidsIsLoggedOncePerConnection() throws Exception {
        List<String> warnings = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getMessage().contains("partly read")) {
                    warnings.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger logger = Logger.getLogger("NewEngineLink");
        logger.addHandler(handler);
        try {
            for (int connection = 1; connection <= 2; connection++) {
                List<String> received = new CopyOnWriteArrayList<>();
                try (ServerSocket server = loopbackServer()) {
                    startVehicleWithoutItsSecondRange(server, received);
                    statuses.clear();
                    link.connectNetwork("127.0.0.1", server.getLocalPort());
                    awaitStatus("VEHICLE_CONNECTED");
                    awaitQueue();
                    for (int start = 0; start < 2; start++) {
                        received.clear();
                        link.startLiveData();
                        await("the failed range, then engine speed", received,
                                () -> received.contains("0120") && received.contains("010C"));
                        assertEquals(Collections.singleton(0x0C), plannedPids());
                        assertEquals(warnings.toString(), connection, warnings.size());
                    }
                    link.disconnect();
                    awaitStatus("DISCONNECTED");
                }
            }
        } finally {
            logger.removeHandler(handler);
        }
        assertTrue(warnings.get(0), warnings.get(0).endsWith("01 20: BUS_ERROR"));
        assertEquals("no message on the screen", Collections.emptyList(), messages);
    }

    /** obd-9af: the next vehicle is polled for the chosen values too, not for all it supports. */
    @Test
    public void theNextVehicleIsPolledForTheChosenValuesOnly() throws Exception {
        List<String> toCarA = new CopyOnWriteArrayList<>();
        List<String> toCarB = new CopyOnWriteArrayList<>();
        link.setLiveSelection(() -> LiveSelection.of(Collections.singleton("01/0C/value"), link.values()));
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startVehicle(first, toCarA);
            startVehicleWithSpeed(second, toCarB);
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("car A's engine speed", toCarA, () -> link.values().latest(0x01, 0x0C, "value") != null);
            link.disconnect();
            awaitStatus("DISCONNECTED");

            link.connectNetwork("127.0.0.1", second.getLocalPort());
            await("car B's engine speed, several times", toCarB, () -> Collections.frequency(toCarB, "010C") >= 2);
            assertEquals(Collections.singleton(0x0C), plannedPids());
            assertNull(link.values().latest(0x01, 0x0D, "value"));
            link.disconnect();
        }
    }

    /**
     * obd-4c4: a feature screen names the PIDs it works with, and they are polled although the
     * user did not choose to read them. The live data list still shows the chosen values only,
     * and the next plain start polls the chosen values only.
     */
    @Test
    public void aScreenGetsThePidsItNeedsWhateverTheUserChoseToRead() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicReference<Set<String>> saved = new AtomicReference<>(Collections.singleton("01/0C/value"));
        link.setLiveSelection(() -> LiveSelection.of(saved.get(), link.values()));
        try (ServerSocket server = loopbackServer()) {
            startVehicleWithSpeed(server, received);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");

            // Vehicle speed is needed and supported; coolant temperature (05) is needed, but
            // this vehicle does not support it, so it is not asked for
            link.startLiveData(new HashSet<>(Arrays.asList(0x0D, 0x05)));
            await("the needed vehicle speed", received, () -> link.values().latest(0x01, 0x0D, "value") != null);
            assertEquals(new HashSet<>(Arrays.asList(0x0C, 0x0D)), plannedPids());

            List<Integer> shown = new ArrayList<>();
            for (DecodedValue v : LiveValues.shown(link.values(), LiveSelection.of(saved.get(), link.values()))) {
                shown.add(v.pid());
            }
            assertEquals("the live data list shows what was chosen", Collections.singletonList(0x0C), shown);

            // A needed PID that is chosen too is polled once, like any other
            link.startLiveData(Collections.singleton(0x0C));
            await("the plan for engine speed alone", received,
                    () -> Collections.singleton(0x0C).equals(plannedPids()));

            // A choice that names nothing this vehicle supports still gives the screen its PIDs
            saved.set(Collections.singleton("01/05/value"));
            link.startLiveData(Collections.singleton(0x0D));
            await("the plan for the needed vehicle speed alone", received,
                    () -> Collections.singleton(0x0D).equals(plannedPids()));

            // The live data screen starts without needs: the screen that had them is closed
            saved.set(Collections.singleton("01/0C/value"));
            link.startLiveData();
            await("the plan for the chosen engine speed alone", received,
                    () -> Collections.singleton(0x0C).equals(plannedPids()));

            // No needs is the plain start
            link.startLiveData(Collections.singleton(0x0D));
            await("vehicle speed again", received,
                    () -> new HashSet<>(Arrays.asList(0x0C, 0x0D)).equals(plannedPids()));
            link.startLiveData(null);
            await("engine speed alone again", received, () -> Collections.singleton(0x0C).equals(plannedPids()));
            link.disconnect();
        }
    }

    /** obd-4c4: with every value chosen (nothing saved), naming needed PIDs changes nothing. */
    @Test
    public void neededPidsAddNothingWhenEveryValueIsRead() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = loopbackServer()) {
            startVehicleWithSpeed(server, received);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");

            link.startLiveData(new HashSet<>(Arrays.asList(0x0D, 0x05)));
            await("vehicle speed", received, () -> link.values().latest(0x01, 0x0D, "value") != null);
            assertEquals(new HashSet<>(Arrays.asList(0x0C, 0x0D)), plannedPids());
            link.disconnect();
        }
    }

    /**
     * obd-4c4: the screen that needs PIDs is still open when the connection is lost, so the next
     * vehicle is polled for them too.
     */
    @Test
    public void theNextVehicleIsPolledForTheNeededPidsToo() throws Exception {
        List<String> toCarA = new CopyOnWriteArrayList<>();
        List<String> toCarB = new CopyOnWriteArrayList<>();
        link.setLiveSelection(() -> LiveSelection.of(Collections.singleton("01/0C/value"), link.values()));
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startVehicle(first, toCarA);
            startVehicleWithSpeed(second, toCarB);
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData(Collections.singleton(0x0D));
            await("car A's engine speed", toCarA, () -> link.values().latest(0x01, 0x0C, "value") != null);
            assertEquals("car A has no vehicle speed to give", Collections.singleton(0x0C), plannedPids());
            link.disconnect();
            awaitStatus("DISCONNECTED");

            link.connectNetwork("127.0.0.1", second.getLocalPort());
            await("car B's vehicle speed", toCarB, () -> link.values().latest(0x01, 0x0D, "value") != null);
            assertEquals(new HashSet<>(Arrays.asList(0x0C, 0x0D)), plannedPids());
            link.disconnect();
        }
    }

    /** obd-4c4: a stop ends the screen's needs; live data started again reads the chosen values. */
    @Test
    public void stoppingDropsTheNeededPids() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        link.setLiveSelection(() -> LiveSelection.of(Collections.singleton("01/0C/value"), link.values()));
        try (ServerSocket server = loopbackServer()) {
            startVehicleWithSpeed(server, received);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData(Collections.singleton(0x0D));
            await("the needed vehicle speed", received, () -> link.values().latest(0x01, 0x0D, "value") != null);

            link.stopActivity();
            int before = Collections.frequency(received, "010C");
            link.startLiveData();
            await("engine speed, several times more", received,
                    () -> Collections.frequency(received, "010C") >= before + 2);
            assertEquals(Collections.singleton(0x0C), plannedPids());
            link.disconnect();
        }
    }

    private Set<Integer> plannedPids() {
        PollPlan plan = link.vehicleLink().pollPlan();
        return plan == null ? null : plan.periods().keySet();
    }

    /** obd-r5j: live data that was stopped does not start by itself on the next connection. */
    @Test
    public void stoppedLiveDataStaysStoppedOnTheNextConnection() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startVehicle(first, received);
            startVehicle(second, received);
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("a polled request", received, () -> received.contains("010C"));
            link.stopActivity();
            awaitStatus("STOPPED");
            link.disconnect();
            await("the disconnect", received, () -> received.contains(CLOSED));
            awaitStatus("DISCONNECTED");
            statuses.clear();
            received.clear();

            link.connectNetwork("127.0.0.1", second.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            awaitQueue();
            assertNull(link.vehicleLink().pollPlan());
            assertFalse("sent: " + received, received.contains("010C"));
            link.disconnect();
        }
    }

    @Test
    public void openingLiveDataAgainAfterIgnitionOffPollsAgain() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicBoolean ignition = new AtomicBoolean(true);
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, received, ignition);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("a polled request", received, () -> received.contains("010C"));

            ignition.set(false);
            awaitStatus("NO_VEHICLE_DATA");
            assertFalse(VehicleStatus.of(lastStatus()).isVehicleConnected());
            assertEquals("the adapter is still there", ConnectionState.CONNECTED, link.state());
            link.stopActivity();

            ignition.set(true);
            statuses.clear();
            received.clear();
            link.startLiveData();
            awaitStatus("VEHICLE_CONNECTED");
            await("a polled request", received, () -> received.contains("010C"));
            link.disconnect();
        }
    }

    /**
     * obd-mzy: live data is opened while the vehicle is silent. It starts when the link's own
     * recheck finds the vehicle again, with the PIDs the screen needs.
     */
    @Test
    public void liveDataStartedWhileTheVehicleIsSilentStartsWhenItIsBack() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicBoolean ignition = new AtomicBoolean(true);
        link.setLiveSelection(() -> LiveSelection.of(Collections.singleton("01/0C/value"), link.values()));
        try (ServerSocket server = loopbackServer()) {
            startVehicleWithSpeed(server, received, ignition);
            openLiveDataOnASilentVehicle(server, received, ignition);

            ignition.set(true);
            await("the needed vehicle speed", received, () -> link.values().latest(0x01, 0x0D, "value") != null);
            assertEquals(new HashSet<>(Arrays.asList(0x0C, 0x0D)), plannedPids());
            assertEquals("VEHICLE_CONNECTED", lastStatus());
            link.disconnect();
        }
    }

    /**
     * obd-gym: the adapter is connected and live data started with the ignition off, so the vehicle
     * was never reached. Values arrive once the ignition is on, without a second start.
     */
    @Test
    public void liveDataStartedBeforeTheFirstIgnitionOnStartsWithIt() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicBoolean ignition = new AtomicBoolean(false);
        try (ServerSocket server = loopbackServer()) {
            Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
                if (command.equals("ATDPN")) {
                    return ignition.get() ? "A6" : "A0";
                }
                if (command.startsWith("0100")) {
                    return ignition.get() ? "41 00 00 10 00 00" : "SEARCHING...\rUNABLE TO CONNECT";
                }
                return ignition.get() && command.startsWith("010C") ? "41 0C 1A F8" : null;
            }), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("NO_VEHICLE_DATA");

            link.startLiveData();
            awaitQueue();
            assertNull("nothing to poll yet", link.vehicleLink().pollPlan());
            assertTrue("the start waits for the vehicle", link.isActive());
            assertFalse("seen: " + statuses, statuses.contains("VEHICLE_CONNECTED"));

            ignition.set(true);
            await("engine speed", received, () -> link.values().latest(0x01, 0x0C, "value") != null);
            assertEquals(Collections.singleton(0x0C), plannedPids());
            assertEquals("VEHICLE_CONNECTED", lastStatus());
            link.disconnect();
        }
    }

    /** obd-mzy: the screen is left while the vehicle is still silent. */
    @Test
    public void liveDataStoppedWhileTheVehicleIsSilentStaysStopped() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicBoolean ignition = new AtomicBoolean(true);
        try (ServerSocket server = loopbackServer()) {
            startVehicleWithSpeed(server, received, ignition);
            openLiveDataOnASilentVehicle(server, received, ignition);
            assertTrue("a start that waits for the vehicle counts as active", link.isActive());
            link.stopActivity();
            assertFalse(link.isActive());
            awaitQueue();

            ignition.set(true);
            awaitStatus("VEHICLE_CONNECTED");
            awaitQueue();
            assertNull(link.vehicleLink().pollPlan());
            assertEquals("only the recheck: " + received, 1, Collections.frequency(received, "0100"));
            for (String command : received) {
                assertFalse("sent: " + received, command.startsWith("010C") || command.startsWith("010D"));
            }
            link.disconnect();
        }
    }

    /** obd-mzy: the vehicle is back but names no PID to poll. It is asked once, not in a loop. */
    @Test
    public void aVehicleThatComesBackWithoutPidsIsAskedForThemOnce() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicBoolean ignition = new AtomicBoolean(true);
        AtomicBoolean namesPids = new AtomicBoolean(true);
        try (ServerSocket server = loopbackServer()) {
            Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
                if (command.equals("ATDPN")) {
                    return "A6";
                }
                if (!ignition.get()) {
                    return null;
                }
                if (command.startsWith("0100")) {
                    return namesPids.get() ? "41 00 00 10 00 00" : "41 00 00 00 00 01";
                }
                if (command.startsWith("0120")) {
                    return "41 20 00 00 00 00";
                }
                return command.startsWith("010C") ? "41 0C 1A F8" : null;
            }), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();
            openLiveDataOnASilentVehicle(server, received, ignition);

            namesPids.set(false);
            ignition.set(true);
            awaitStatus("VEHICLE_CONNECTED");
            for (int i = 0; i < 3; i++) {
                awaitQueue();
            }
            assertNull(link.vehicleLink().pollPlan());
            assertEquals("the recheck and one discovery: " + received, 2, Collections.frequency(received, "0100"));
            assertEquals("VEHICLE_CONNECTED", lastStatus());
            link.disconnect();
        }
    }

    /**
     * Polls the vehicle, switches the ignition off, leaves live data and opens it again (needing
     * PID 0D) while nothing answers. {@code received} and the statuses are empty afterwards.
     */
    private void openLiveDataOnASilentVehicle(ServerSocket server, List<String> received, AtomicBoolean ignition)
            throws Exception {
        link.connectNetwork("127.0.0.1", server.getLocalPort());
        awaitStatus("VEHICLE_CONNECTED");
        link.startLiveData();
        await("engine speed", received, () -> link.values().latest(0x01, 0x0C, "value") != null);
        ignition.set(false);
        awaitStatus("NO_VEHICLE_DATA");
        link.stopActivity();

        link.startLiveData(Collections.singleton(0x0D));
        awaitQueue();
        assertNull("nothing to poll yet", link.vehicleLink().pollPlan());
        statuses.clear();
        received.clear();
    }

    /** Live Data opened and left at once: the stop comes while discovery waits for its reply. */
    @Test
    public void stoppingDuringDiscoveryCancelsTheStart() throws Exception {
        leavingDuringDiscoveryPollsNothing(link::stopActivity);
    }

    @Test
    public void sleepingDuringDiscoveryCancelsTheStart() throws Exception {
        leavingDuringDiscoveryPollsNothing(link::sleep);
    }

    private void leavingDuringDiscoveryPollsNothing(Runnable leave) throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        HeldReply held = new HeldReply("0100");
        try (ServerSocket server = loopbackServer()) {
            connectVehicle(server, received, held);
            held.hold();
            link.startLiveData();
            await("discovery", received, () -> received.contains("0100"));
            assertTrue("a pending start counts as active", link.isActive());
            leave.run();
            assertFalse(link.isActive());
            held.release();
            awaitQueue();
            assertNull(link.vehicleLink().pollPlan());
            assertEquals("STOPPED", lastStatus());
            assertFalse("sent: " + received, received.contains("010C"));
            link.disconnect();
        } finally {
            held.release();
        }
    }

    /** The stop comes while discovery still waits for its turn: it is never sent. */
    @Test
    public void stoppingBeforeDiscoveryBeginsSendsNothing() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        HeldReply held = new HeldReply("ATRV");
        try (ServerSocket server = loopbackServer()) {
            connectVehicle(server, received, held);
            held.hold();
            link.sendRaw("ATRV");
            await("ATRV", received, () -> received.contains("ATRV"));
            link.startLiveData();
            link.stopActivity();
            held.release();
            awaitQueue();
            assertNull(link.vehicleLink().pollPlan());
            assertFalse("sent: " + received, received.contains("0100"));
            assertFalse("sent: " + received, received.contains("010C"));
            link.disconnect();
        } finally {
            held.release();
        }
    }

    /** Left and opened again before discovery is over: the stop cancels only the start before it. */
    @Test
    public void startingAgainAfterACancelledStartPolls() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        HeldReply held = new HeldReply("0100");
        try (ServerSocket server = loopbackServer()) {
            connectVehicle(server, received, held);
            held.hold();
            link.startLiveData();
            await("discovery", received, () -> received.contains("0100"));
            link.stopActivity();
            link.startLiveData();
            assertTrue(link.isActive());
            held.release();
            await("a polled request", received, () -> received.contains("010C"));
            assertTrue(link.isActive());
            link.disconnect();
        } finally {
            held.release();
        }
    }

    /** obd-tc3: the start's own 0100 is answered with the start banner. */
    @Test
    public void liveDataStartsWhenTheAdapterRestartsDuringItsDiscovery() throws Exception {
        aResetDuringDiscoveryStillStartsLiveData("ELM327 v1.5", false);
    }

    /** obd-tc3: the start's own 0100 is answered with LV RESET. */
    @Test
    public void liveDataStartsWhenTheSupplyDipsDuringItsDiscovery() throws Exception {
        aResetDuringDiscoveryStillStartsLiveData("LV RESET", false);
    }

    /** obd-tc3: the same after live data was stopped once, when the engine reports STOPPED. */
    @Test
    public void liveDataOpenedAgainStartsWhenTheAdapterResetsDuringItsDiscovery() throws Exception {
        aResetDuringDiscoveryStillStartsLiveData("LV RESET", true);
    }

    private void aResetDuringDiscoveryStillStartsLiveData(String resetSign, boolean stoppedBefore) throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicInteger resets = new AtomicInteger();
        try (ServerSocket server = loopbackServer()) {
            connectResettingVehicle(server, received, resetSign, resets, new HeldReply("ATZ"));
            if (stoppedBefore) {
                link.stopActivity();
                awaitQueue();
                assertEquals("STOPPED", lastStatus());
                received.clear();
            }
            resets.set(1);
            link.startLiveData();
            await("engine speed", received, () -> link.values().latest(0x01, 0x0C, "value") != null);
            assertEquals(Collections.singleton(0x0C), plannedPids());
            assertTrue(link.isActive());
            assertTrue("the adapter was initialised again: " + received, received.contains("ATZ"));
            assertEquals("the discovery, the initialisation, the discovery again: " + received,
                    3, Collections.frequency(received, "0100"));
            link.disconnect();
        }
    }

    /** obd-tc3: the screen is left while the adapter is initialised again. */
    @Test
    public void liveDataStoppedWhileTheAdapterResetsStaysStopped() throws Exception {
        for (String resetSign : Arrays.asList("ELM327 v1.5", "LV RESET")) {
            List<String> received = new CopyOnWriteArrayList<>();
            AtomicInteger resets = new AtomicInteger();
            HeldReply held = new HeldReply("ATZ");
            statuses.clear();
            try (ServerSocket server = loopbackServer()) {
                connectResettingVehicle(server, received, resetSign, resets, held);
                held.hold();
                resets.set(1);
                link.startLiveData();
                await("the new initialisation", received, () -> received.contains("ATZ"));
                assertTrue(link.isActive());
                link.stopActivity();
                assertFalse(link.isActive());
                held.release();
                awaitQueue();
                assertNull(link.vehicleLink().pollPlan());
                assertEquals("STOPPED", lastStatus());
                assertEquals("the discovery and the initialisation: " + received,
                        2, Collections.frequency(received, "0100"));
                assertFalse("sent: " + received, received.contains("010C"));
                link.disconnect();
            } finally {
                held.release();
            }
        }
    }

    /**
     * obd-tc3: the adapter resets during the second discovery too, after it completed another
     * request (so the engine keeps the link). There is no third.
     */
    @Test
    public void anAdapterThatResetsDuringBothDiscoveriesIsNotAskedAThirdTime() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        AtomicInteger resets = new AtomicInteger();
        HeldReply held = new HeldReply("ATRV");
        try (ServerSocket server = loopbackServer()) {
            connectResettingVehicle(server, received, "LV RESET", resets, held);
            held.hold();
            link.sendRaw("ATRV");
            await("ATRV", received, () -> received.contains("ATRV"));
            resets.set(2);
            link.startLiveData();
            link.sendRaw("ATI"); // runs between the two discoveries
            held.release();
            for (int i = 0; i < 3; i++) {
                awaitQueue();
            }
            assertEquals("both resets happened", 0, resets.get());
            assertEquals("two discoveries, each with an initialisation: " + received,
                    4, Collections.frequency(received, "0100"));
            assertNull(link.vehicleLink().pollPlan());
            assertFalse(link.isActive());
            assertEquals("VEHICLE_CONNECTED", lastStatus());
            link.disconnect();
        } finally {
            held.release();
        }
    }

    /**
     * Connects to a vehicle that supports PID 0C, waits until the engine is idle and clears
     * {@code received}. While {@code resets} is above 0 the adapter answers 0100 with
     * {@code resetSign} and counts down, but never the 0100 of the initialisation that follows.
     */
    private void connectResettingVehicle(ServerSocket server, List<String> received, String resetSign,
            AtomicInteger resets, HeldReply held) throws Exception {
        AtomicBoolean initialising = new AtomicBoolean();
        Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
            held.pass(command);
            if (command.equals("ATDPN")) {
                return "A6";
            }
            if (command.startsWith("0100")) {
                if (!initialising.getAndSet(false) && resets.get() > 0) {
                    resets.decrementAndGet();
                    initialising.set(true);
                    return resetSign;
                }
                return "41 00 00 10 00 00";
            }
            return command.startsWith("010C") ? "41 0C 1A F8" : null;
        }), "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
        link.connectNetwork("127.0.0.1", server.getLocalPort());
        awaitStatus("VEHICLE_CONNECTED");
        awaitQueue();
        received.clear();
    }

    @Test
    public void disconnectingDuringInitialisationEndsItAtOnce() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = loopbackServer()) {
            startSilentVehicle(server, received);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            await("0100", received, () -> received.contains("0100"));
            link.disconnect();
            assertEquals(ConnectionState.OFFLINE, link.state());
            await("the socket to close", received, () -> received.contains(CLOSED));
            awaitStatus("DISCONNECTED");
        }
        // No resend of 0100 after its timeout, and none of the commands that would follow.
        assertEquals("sent: " + received, received.indexOf("0100") + 1, received.indexOf(CLOSED));
        assertEquals(Arrays.asList(ConnectionState.CONNECTING, ConnectionState.CONNECTED, ConnectionState.OFFLINE),
                states);
        assertTrue("a wanted disconnect is not reported: " + messages, messages.isEmpty());
    }

    @Test
    public void anotherAdapterAfterADisconnectHearsNothingOfTheFirst() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startSilentVehicle(first, received);
            startVehicle(second, new CopyOnWriteArrayList<>());
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            await("0100", received, () -> received.contains("0100"));
            link.disconnect();
            link.connectNetwork("127.0.0.1", second.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            assertEquals(Arrays.asList(ConnectionState.CONNECTING, ConnectionState.CONNECTED, ConnectionState.OFFLINE,
                    ConnectionState.CONNECTING, ConnectionState.CONNECTED), states);
            assertTrue("messages: " + messages, messages.isEmpty());
        }
    }

    /**
     * obd-0sp: the engine sets the adapter up again after LV RESET and reports the same states as
     * for a new connection. The vehicle stays; connecting again forgets it.
     */
    @Test
    public void anAdapterResetKeepsTheVehicleAndAReconnectForgetsIt() throws Exception {
        String vin = "TESTTESTTESTTESTA"; // made up, not a real vehicle
        VehicleManager vehicles = VehicleManager.getInstance();
        LinkService service = new LinkService();
        vehicles.followAdapter(service);
        service.adopt(link);
        // As the screens do
        ObdLink.Listener screen = new ObdLink.Listener() {
            @Override
            public void onStatus(String status) {
                vehicles.setECUConnectionState(VehicleStatus.of(status));
            }
        };
        service.addListener(screen);
        AtomicBoolean supplyDips = new AtomicBoolean();
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            Thread adapter = new Thread(() -> fakeElm(first, new CopyOnWriteArrayList<>(), command -> {
                if (command.equals("ATDPN")) {
                    return "A6";
                }
                if (command.startsWith("0902") && supplyDips.getAndSet(false)) {
                    return "LV RESET";
                }
                return command.startsWith("0100") ? "41 00 00 10 00 00" : null;
            }), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();
            startVehicle(second, new CopyOnWriteArrayList<>());
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            awaitQueue();
            vehicles.setVIN(vin);
            statuses.clear();

            supplyDips.set(true);
            link.vehicleInfo(VehicleInfo.VIN, result -> { });
            awaitStatus("VEHICLE_CONNECTED");
            awaitQueue();

            assertEquals(Arrays.asList("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED"), statuses);
            assertEquals(Arrays.asList(ConnectionState.CONNECTING, ConnectionState.CONNECTED), states);
            assertEquals(vin, vehicles.getCurrentVIN());

            link.connectNetwork("127.0.0.1", second.getLocalPort());
            assertNull(vehicles.getCurrentVIN());
        } finally {
            service.removeListener(screen);
            vehicles.clearVehicle();
            vehicles.setECUConnectionState(VehicleStatus.NONE);
        }
    }

    /** Home takes an OFFLINE while it wants a connection as "connection lost". */
    @Test
    public void switchingAdaptersWithoutADisconnectNeverReportsOffline() throws Exception {
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startVehicle(first, new CopyOnWriteArrayList<>());
            startVehicle(second, new CopyOnWriteArrayList<>());
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            statuses.clear();
            link.connectNetwork("127.0.0.1", second.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            assertEquals(Arrays.asList(ConnectionState.CONNECTING, ConnectionState.CONNECTED,
                    ConnectionState.CONNECTING, ConnectionState.CONNECTED), states);
            assertTrue("messages: " + messages, messages.isEmpty());
        }
    }

    @Test
    public void anAdapterThatHangsUpIsStillReportedAsLost() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            Thread adapter = new Thread(() -> {
                try (Socket s = server.accept()) {
                    s.getInputStream().read();
                } catch (IOException e) {
                    // the link closed first
                }
            }, "fake-elm");
            adapter.setDaemon(true);
            adapter.start();
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            await("the message", messages, () -> messages.contains("connection lost"));
            assertEquals(ConnectionState.OFFLINE, link.state());
        }
    }

    /** The socket opens, but nothing ever answers: not a lost connection, and the socket is freed. */
    @Test
    public void anAdapterThatNeverAnswersIsReportedAsSuchAndClosed() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            Thread adapter = new Thread(() -> fakeElm(server, received, command -> NO_REPLY), "fake-elm");
            adapter.setDaemon(true);
            adapter.start();
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            await("the message", messages, () -> !messages.isEmpty());
            await("the socket to close", received, () -> received.contains(CLOSED));
        }
        assertEquals(Arrays.asList("adapter not responding"), messages);
        assertEquals(Arrays.asList("ATZ", "ATWS", CLOSED), received);
        assertEquals(Arrays.asList(ConnectionState.CONNECTING, ConnectionState.CONNECTED, ConnectionState.OFFLINE),
                states);
    }

    /** obd-rxb: the link keeps how its connection ended; a listener told of OFFLINE reads it at once. */
    @Test
    public void aConnectionThatNeverOpenedEndsAsSuch() throws Exception {
        assertEquals(ConnectionEnd.NONE, link.connectionEnd());
        link.connectNetwork("127.0.0.1", refusedPort());
        await("the message", messages, () -> !messages.isEmpty());
        assertEquals(Arrays.asList("unable to connect"), messages);
        assertEquals(ConnectionEnd.NEVER_OPENED, link.connectionEnd());
        assertEquals(Arrays.asList(ConnectionState.CONNECTING, ConnectionState.OFFLINE), states);
        assertEquals(Arrays.asList(ConnectionEnd.NONE, ConnectionEnd.NEVER_OPENED), ends);
    }

    @Test
    public void anAdapterThatNeverAnswersEndsAsSilent() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startAdapter(server, command -> NO_REPLY);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            await("the message", messages, () -> !messages.isEmpty());
        }
        assertEquals(Arrays.asList("adapter not responding"), messages);
        assertEquals(ConnectionEnd.ADAPTER_SILENT, link.connectionEnd());
        assertEquals(Arrays.asList(ConnectionEnd.NONE, ConnectionEnd.NONE, ConnectionEnd.ADAPTER_SILENT), ends);
    }

    /** The transport fails while the adapter is set up: lost, as the message says, not silent. */
    @Test
    public void aConnectionThatFailsDuringTheAdaptersSetupEndsAsLost() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startAdapter(server, command -> HANG_UP);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            await("the message", messages, () -> !messages.isEmpty());
        }
        assertFalse("statuses: " + statuses, statuses.contains("ADAPTER_READY"));
        assertEquals("LINK_LOST", lastStatus());
        assertEquals(Arrays.asList("connection lost"), messages);
        assertEquals(ConnectionEnd.LOST, link.connectionEnd());
        assertEquals(Arrays.asList(ConnectionEnd.NONE, ConnectionEnd.NONE, ConnectionEnd.LOST), ends);
    }

    @Test
    public void aVehicleConnectionThatDropsEndsAsLostUntilTheNextOneStarts() throws Exception {
        AtomicBoolean unplugged = new AtomicBoolean();
        try (ServerSocket first = loopbackServer(); ServerSocket second = loopbackServer()) {
            startAdapter(first, command -> unplugged.get() ? HANG_UP : vehicleReply(command));
            startVehicle(second, new CopyOnWriteArrayList<>());
            link.connectNetwork("127.0.0.1", first.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            awaitQueue();
            assertEquals(ConnectionEnd.NONE, link.connectionEnd());

            unplugged.set(true);
            link.vehicleInfo(VehicleInfo.VIN, result -> { });
            await("the message", messages, () -> !messages.isEmpty());
            assertEquals(Arrays.asList("connection lost"), messages);
            assertEquals(ConnectionEnd.LOST, link.connectionEnd());

            // Nothing is open, so this ends nothing: how the last connection ended still holds.
            link.disconnect();
            assertEquals(ConnectionEnd.LOST, link.connectionEnd());

            statuses.clear();
            link.connectNetwork("127.0.0.1", second.getLocalPort());
            assertEquals(ConnectionEnd.NONE, link.connectionEnd());
            awaitStatus("VEHICLE_CONNECTED");
            assertEquals(ConnectionEnd.NONE, link.connectionEnd());
            assertEquals(Arrays.asList(ConnectionEnd.NONE, ConnectionEnd.NONE, ConnectionEnd.LOST,
                    ConnectionEnd.NONE, ConnectionEnd.NONE), ends);
        }
    }

    @Test
    public void theUsersOwnDisconnectIsNoEnd() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket silent = loopbackServer(); ServerSocket second = loopbackServer()) {
            // While the adapter and the vehicle are being set up
            startSilentVehicle(silent, received);
            link.connectNetwork("127.0.0.1", silent.getLocalPort());
            await("0100", received, () -> received.contains("0100"));
            link.disconnect();
            assertEquals(ConnectionState.OFFLINE, link.state());
            await("the socket to close", received, () -> received.contains(CLOSED));
            awaitStatus("DISCONNECTED");
            assertEquals(ConnectionEnd.NONE, link.connectionEnd());

            // While a vehicle is connected
            startVehicle(second, new CopyOnWriteArrayList<>());
            link.connectNetwork("127.0.0.1", second.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            statuses.clear();
            link.disconnect();
            awaitStatus("DISCONNECTED");
            assertEquals(ConnectionEnd.NONE, link.connectionEnd());
        }
        assertTrue("messages: " + messages, messages.isEmpty());
    }

    /** No screen listens to the service, as in the background; one that comes back asks it. */
    @Test
    public void anEndNobodyListensToIsKeptByTheService() throws Exception {
        LinkService service = new LinkService();
        assertEquals(ConnectionEnd.NONE, service.connectionEnd());
        service.adopt(link);

        link.connectNetwork("127.0.0.1", refusedPort());
        await("the message", messages, () -> messages.size() == 1);
        assertEquals(ConnectionState.OFFLINE, service.state());
        assertEquals(ConnectionEnd.NEVER_OPENED, service.connectionEnd());

        try (ServerSocket server = loopbackServer()) {
            startAdapter(server, command -> NO_REPLY);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            assertEquals(ConnectionEnd.NONE, service.connectionEnd());
            await("the message", messages, () -> messages.size() == 2);
            assertEquals(ConnectionEnd.ADAPTER_SILENT, service.connectionEnd());
        }

        try (ServerSocket server = loopbackServer()) {
            startAdapter(server, command -> HANG_UP);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            await("the message", messages, () -> messages.size() == 3);
            assertEquals(ConnectionEnd.LOST, service.connectionEnd());
        }
    }

    /** A port on 127.0.0.1 that nothing listens on. */
    private static int refusedPort() throws IOException {
        try (ServerSocket s = loopbackServer()) {
            return s.getLocalPort();
        }
    }

    /** Runs {@link #fakeElm} for {@code server} on its own thread. */
    private void startAdapter(ServerSocket server, Function<String, String> vehicle) {
        Thread adapter = new Thread(() -> fakeElm(server, new CopyOnWriteArrayList<>(), vehicle), "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
    }

    /** What an engine ECU that supports PID 0C only answers; null for the adapter's own reply. */
    private static String vehicleReply(String command) {
        if (command.equals("ATDPN")) {
            return "A6";
        }
        if (command.startsWith("0100")) {
            return "41 00 00 10 00 00";
        }
        return command.startsWith("010C") ? "41 0C 1A F8" : null;
    }

    /** Connects to a vehicle that supports PID 0C and waits until the engine is idle; clears {@code received}. */
    private void connectVehicle(ServerSocket server, List<String> received, HeldReply held) throws Exception {
        Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
            held.pass(command);
            if (command.equals("ATDPN")) {
                return "A6";
            }
            if (command.startsWith("0100")) {
                return "41 00 00 10 00 00";
            }
            return command.startsWith("010C") ? "41 0C 1A F8" : null;
        }), "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
        link.connectNetwork("127.0.0.1", server.getLocalPort());
        awaitStatus("VEHICLE_CONNECTED");
        awaitQueue();
        received.clear();
    }

    /** Waits until the engine has run every call queued so far, and those that they queued. */
    private void awaitQueue() throws Exception {
        for (int i = 0; i < 2; i++) {
            link.vehicleLink().raw("ATI", WAIT_MS).get(WAIT_MS, TimeUnit.MILLISECONDS);
        }
    }

    /** Keeps the fake adapter from answering one command between {@link #hold} and {@link #release}. */
    private static final class HeldReply {
        private final String command;
        private volatile CountDownLatch latch = new CountDownLatch(0);

        HeldReply(String command) {
            this.command = command;
        }

        void hold() {
            latch = new CountDownLatch(1);
        }

        void release() {
            latch.countDown();
        }

        /** Called by the adapter with each command, before it answers. */
        void pass(String received) {
            if (received.startsWith(command)) {
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private String lastStatus() {
        return statuses.get(statuses.size() - 1);
    }

    /** An adapter that answers, on a vehicle whose 0100 never gets a reply. */
    private void startSilentVehicle(ServerSocket server, List<String> received) {
        Thread adapter = new Thread(() -> fakeElm(server, received,
                command -> command.startsWith("0100") ? NO_REPLY : null), "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
    }

    /** Starts {@link #fakeElm} with an engine ECU behind it that supports PID 0C only. */
    private void startVehicle(ServerSocket server, List<String> received) {
        startVehicle(server, received, new AtomicBoolean(true));
    }

    /** As above; the ECU answers only while {@code ignition} is on. */
    private void startVehicle(ServerSocket server, List<String> received, AtomicBoolean ignition) {
        Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
            if (command.equals("ATDPN")) {
                return "A6";
            }
            if (!ignition.get()) {
                return null;
            }
            if (command.startsWith("0100")) {
                return "41 00 00 10 00 00";
            }
            return command.startsWith("010C") ? "41 0C 1A F8" : null;
        }), "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
    }

    /** As {@link #startVehicle}; the ECU also announces the PIDs after 20, and that request fails. */
    private void startVehicleWithoutItsSecondRange(ServerSocket server, List<String> received) {
        Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
            if (command.equals("ATDPN")) {
                return "A6";
            }
            if (command.startsWith("0100")) {
                return "41 00 00 10 00 01";
            }
            if (command.startsWith("0120")) {
                return "BUS ERROR";
            }
            return command.startsWith("010C") ? "41 0C 1A F8" : null;
        }), "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
    }

    /**
     * Starts {@link #fakeElm} with an engine ECU behind it that supports PIDs 0C and 0D, and
     * answers a request for one of them or for both.
     */
    private void startVehicleWithSpeed(ServerSocket server, List<String> received) {
        startVehicleWithSpeed(server, received, new AtomicBoolean(true));
    }

    /** As above; the ECU answers only while {@code ignition} is on. */
    private void startVehicleWithSpeed(ServerSocket server, List<String> received, AtomicBoolean ignition) {
        Thread adapter = new Thread(() -> fakeElm(server, received, command -> {
            if (command.equals("ATDPN")) {
                return "A6";
            }
            if (!ignition.get()) {
                return null;
            }
            if (command.startsWith("0100")) {
                return "41 00 00 18 00 00";
            }
            if (!command.startsWith("01")) {
                return null;
            }
            StringBuilder reply = new StringBuilder("41");
            for (int i = 2; i + 2 <= command.length(); i += 2) {
                String pid = command.substring(i, i + 2);
                if (pid.equals("0C")) {
                    reply.append(" 0C 1A F8");
                } else if (pid.equals("0D")) {
                    reply.append(" 0D 3C");
                }
            }
            return reply.length() > 2 ? reply.toString() : null;
        }), "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
    }

    /**
     * A listening socket on 127.0.0.1 only. One bound to every address can be given a port that
     * another process already holds on 127.0.0.1, and that process then gets the connection.
     */
    private static ServerSocket loopbackServer() throws IOException {
        return new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"));
    }

    private void fakeElm(ServerSocket server, List<String> received) {
        fakeElm(server, received, command -> null);
    }

    /**
     * A minimal ELM327 on the first connection: what {@code vehicle} answers, else a banner for
     * ATZ, OK for other AT commands, NO DATA for requests. Records every command it receives, and
     * {@link #CLOSED} when the connection ends.
     */
    private void fakeElm(ServerSocket server, List<String> received, Function<String, String> vehicle) {
        try (Socket s = server.accept()) {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            StringBuilder line = new StringBuilder();
            int c;
            while ((c = in.read()) >= 0) {
                if (c != '\r') {
                    if (c != '\n') {
                        line.append((char) c);
                    }
                    continue;
                }
                String command = line.toString().trim().toUpperCase(Locale.ROOT);
                line.setLength(0);
                if (command.isEmpty()) {
                    continue;
                }
                record(received, command);
                String answer = vehicle.apply(command);
                String reply;
                if (NO_REPLY.equals(answer)) {
                    continue;
                }
                if (HANG_UP.equals(answer)) {
                    break;
                }
                if (answer != null) {
                    reply = answer + "\r\r>";
                } else if (command.equals("ATZ") || command.equals("ATWS")) {
                    reply = "\r\rELM327 v1.5\r\r>";
                } else if (command.startsWith("AT")) {
                    reply = "OK\r\r>";
                } else {
                    reply = "NO DATA\r\r>";
                }
                out.write(reply.getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
        } catch (IOException e) {
            // the link closed the connection
        }
        record(received, CLOSED);
    }

    private void awaitStatus(String status) throws InterruptedException {
        await(status, statuses, () -> statuses.contains(status));
    }

    /** Adds {@code item} to {@code list} and wakes {@link #await}. */
    private <T> void record(List<T> list, T item) {
        list.add(item);
        synchronized (events) {
            events.notifyAll();
        }
    }

    /**
     * Waits until {@code done} holds, re-checking it on every recorded event. Fails after
     * {@link #WAIT_MS}, showing {@code seen} (the list being waited on) as it is then. The check runs under the lock that {@link #record} notifies on, so no
     * event is missed between a check and the wait.
     */
    private void await(String what, List<?> seen, BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        synchronized (events) {
            while (!done.getAsBoolean()) {
                long left = deadline - System.nanoTime();
                assertTrue("timed out waiting for " + what + ", seen: " + seen, left > 0);
                TimeUnit.NANOSECONDS.timedWait(events, left);
            }
        }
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
