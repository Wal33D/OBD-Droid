package com.obddroid.connection;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.FrameAssembler;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Custom values (custom PIDs) on the new engine, docs/protocol-spec.md C19 and 6.4: which
 * requests may go on the wire, how an answer becomes data bytes, and the reading itself against
 * a fake adapter. The link works on its own threads, so the tests wait for what they check; every
 * command the fake adapter receives wakes the wait, and nothing sleeps.
 */
public class CustomValuePollerTest {

    /** How long a test waits for an event: generous, so a loaded machine does not fail it. */
    private static final long WAIT_MS = 30_000;

    /** Short, so that a test sees several periods soon. */
    private static final long PERIOD_MS = 20;

    private static final int BOOST = 0xF180;
    private static final int OIL = 0xF181;
    private static final int OTHER = 0xF182;

    /** Notified whenever the fake adapter receives a command or the link reports a status. */
    private final Object events = new Object();
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final List<String> statuses = new CopyOnWriteArrayList<>();
    private LinkService service;
    private NewEngineLink link;

    @Before
    public void setUp() {
        service = new LinkService();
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
        link.addListener(new ObdLink.Listener() {
            @Override
            public void onStatus(String status) {
                record(statuses, status);
            }
        });
    }

    @After
    public void tearDown() {
        link.dispose();
    }

    // ---- which requests go on the wire ---------------------------------------------------------

    @Test
    public void aReadRequestIsSentAsHexWithoutSpaces() {
        assertEquals("221634", CustomValuePoller.wireRequest("221634"));
        assertEquals("221634", CustomValuePoller.wireRequest(" 22 16 34 "));
        assertEquals("2101", CustomValuePoller.wireRequest("2101"));
        assertEquals("015C", CustomValuePoller.wireRequest("015c"));
        assertEquals("020C00", CustomValuePoller.wireRequest("020C00"));
        assertEquals("0902", CustomValuePoller.wireRequest("0902"));
    }

    @Test
    public void aRequestThatIsNotHexBytesIsRefused() {
        for (String typed : new String[] {null, "", "22", "221", "22GG", "ATZ", "0x221634", "2216340102030405"}) {
            assertRefused(typed);
        }
    }

    @Test
    public void aRequestThatChangesTheVehicleIsRefused() {
        // 04 and 14 clear fault codes; 2E writes, 2F and 31 actuate, 11 resets, 10 and 27 open sessions
        for (String typed : new String[] {"0400", "14FFFF", "2E1234AA", "2F123403", "310101", "1101", "1003",
                "2701", "0800"}) {
            assertRefused(typed);
        }
    }

    @Test
    public void aReservedPidNumberIsRefused() {
        assertRefused("01F100");
        assertRefused("01F180");
        assertRefused("01 F1 FF");
        // the same digits under another service are a real data identifier (the VIN is 22 F1 90)
        assertEquals("22F190", CustomValuePoller.wireRequest("22F190"));
    }

    private static void assertRefused(String typed) {
        try {
            String sent = CustomValuePoller.wireRequest(typed);
            fail("\"" + typed + "\" would be sent as " + sent);
        } catch (IllegalArgumentException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    // ---- from the answer to the data bytes -----------------------------------------------------

    @Test
    public void theDataBytesFollowTheEchoedRequest() {
        assertArrayEquals(new int[] {0x01, 0xF4}, data("221634", "62 16 34 01 F4"));
        assertArrayEquals(new int[] {0x5A}, data("2101", "61 01 5A"));
        assertArrayEquals(new int[] {0x1A, 0xF8}, data("010C", "41 0C 1A F8"));
    }

    @Test
    public void anAnswerOfSeveralFramesIsJoined() {
        assertArrayEquals(new int[] {1, 2, 3, 4, 5, 6, 7},
                data("221634", "00A", "0: 62 16 34 01 02 03", "1: 04 05 06 07 00 00 00"));
    }

    @Test
    public void theFirstEcuThatAnswersTheRequestCounts() {
        assertArrayEquals(new int[] {0x2A}, data("221634", "7F 22 31", "62 16 34 2A", "62 16 34 2B"));
    }

    @Test
    public void whatIsNotAnAnswerToTheRequestGivesNoData() {
        assertNull("negative response", data("221634", "7F 22 31"));
        assertNull("another identifier", data("221634", "62 16 35 01 F4"));
        assertNull("another service", data("221634", "41 16 34 01"));
        assertNull("no data byte", data("221634", "62 16 34"));
        assertNull("not hex", data("221634", "62 16 3"));
        assertNull("nothing", data("221634"));
    }

    private static int[] data(String request, String... lines) {
        List<EcuMessage> messages = FrameAssembler.assemble(Arrays.asList(lines), false, null);
        return CustomValuePoller.dataBytes(com.obddroid.link.elm.Hex.parseBytes(request), messages);
    }

    // ---- the reading, against a fake adapter ---------------------------------------------------

    @Test
    public void aCustomValueIsRequestedAtItsPeriodAndItsFormulaResultIsStored() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> command.equals("221634") ? "62 16 34 01 F4" : null);
            ValueStore store = link.values();
            setCustomValues(custom(BOOST, "(A*256+B)/10", "22 16 34"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            assertEquals("nothing is read before live data starts", 0, count("221634"));

            link.startLiveData();
            ValueKey key = ValueKey.of(ValueStore.RESERVED_SERVICE, BOOST, "value");
            await("the custom value", () -> store.get(key) != null);
            DecodedValue value = store.get(key);
            assertEquals(50.0, value.value(), 1e-9);
            assertEquals("kPa", value.unit());
            await("more requests, one per period", () -> count("221634") >= 4);
            await("the standard PIDs keep their turns", () -> count("010C") >= 4);

            link.stopActivity();
            awaitStatus("STOPPED");
            int sent = count("221634");
            keepTheLinkBusyFor(5 * PERIOD_MS);
            assertEquals("read after live data stopped", sent, count("221634"));

            statuses.clear();
            link.startLiveData();
            await("reading again after live data restarts", () -> count("221634") > sent);
            link.disconnect();
        }
    }

    @Test
    public void refusedRequestsAndReservedPidNumbersNeverGoOnTheBus() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> command.equals("2101") ? "61 01 5A" : null);
            // the refused ones come first: they would be sent first
            setCustomValues(custom(BOOST, "A", "0400"), custom(OTHER, "A", "01F182"), custom(OIL, "A-48", "2101"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("the good value, several times", () -> count("2101") >= 4);

            assertEquals(42.0, link.values().get(ValueKey.of(0x01, OIL, "value")).value(), 1e-9);
            for (String command : received) {
                assertFalse("sent: " + command, command.startsWith("04") || command.startsWith("01F1"));
            }
            assertNull(link.values().get(ValueKey.of(0x01, BOOST, "value")));
            link.disconnect();
        }
    }

    @Test
    public void aValueTheVehicleDoesNotAnswerIsLeftAloneAfterThreeTries() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            // 221634 gets NO DATA, 2105 a negative response
            startVehicle(server, command -> command.equals("2101") ? "61 01 5A"
                    : command.equals("2105") ? "7F 21 12" : null);
            setCustomValues(custom(BOOST, "A", "221634"), custom(OTHER, "A", "2105"), custom(OIL, "A-48", "2101"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("the unanswered values marked unavailable", () -> link.values().isUnavailable(0x01, BOOST)
                    && link.values().isUnavailable(0x01, OTHER));
            int good = count("2101");
            await("the good value read on", () -> count("2101") >= good + 5);

            assertEquals(3, count("221634"));
            assertEquals(3, count("2105"));
            assertFalse(link.values().isUnavailable(0x01, OIL));
            assertEquals("the vehicle itself still answers", "VEHICLE_CONNECTED", statuses.get(statuses.size() - 1));

            // Opening live data again is a user action: the values get a new chance (spec 5.2)
            link.stopActivity();
            awaitStatus("STOPPED");
            link.startLiveData();
            await("another try", () -> count("221634") > 3);
            link.disconnect();
        }
    }

    /** obd-c542: A/B while B is 0 has no value for that reading, and the value is read on. */
    @Test
    public void aFormulaWithoutAResultForAnAnswerGivesNoValueUntilTheNextOne() throws Exception {
        AtomicBoolean divisorIsZero = new AtomicBoolean(true);
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> !command.equals("221634") ? null
                    : divisorIsZero.get() ? "62 16 34 0A 00" : "62 16 34 0A 14");
            ValueKey key = ValueKey.of(0x01, BOOST, "value");
            setCustomValues(custom(BOOST, "A/B", "221634"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("read on, far more often than failures are allowed", () -> count("221634") >= 10);
            assertNull(link.values().get(key));
            assertTrue("no value now", link.values().isUnavailable(0x01, BOOST));

            divisorIsZero.set(false);
            await("a later reading", () -> link.values().get(key) != null);
            assertEquals(0.5, link.values().get(key).value(), 1e-9);
            assertFalse(link.values().isUnavailable(0x01, BOOST));

            divisorIsZero.set(true);
            await("the last number does not stay", () -> link.values().isUnavailable(0x01, BOOST));
            link.disconnect();
        }
    }

    @Test
    public void valuesSetWhileLiveDataRunsAreReadAndReplacedOnesAreNot() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> command.equals("2101") ? "61 01 5A"
                    : command.equals("221634") ? "62 16 34 01 F4" : null);
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("a polled request", () -> count("010C") >= 1);

            setCustomValues(custom(OIL, "A-48", "2101"));
            await("the new value", () -> link.values().get(ValueKey.of(0x01, OIL, "value")) != null);

            setCustomValues(custom(BOOST, "(A*256+B)/10", "221634"));
            await("the replacement", () -> link.values().get(ValueKey.of(0x01, BOOST, "value")) != null);
            int before = count("2101");
            int boost = count("221634");
            await("the replacement read on", () -> count("221634") >= boost + 5);
            assertTrue("the replaced value is still requested", count("2101") <= before + 1);

            setCustomValues();
            link.disconnect();
        }
    }

    /** obd-9af: "Values to read" limits the custom values as it limits the standard PIDs. */
    @Test
    public void onlyTheCustomValuesTheUserChoseAreRead() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> command.equals("221634") ? "62 16 34 01 F4"
                    : command.equals("2101") ? "61 01 5A" : null);
            CustomValue boost = custom(BOOST, "(A*256+B)/10", "22 16 34");
            CustomValue oil = custom(OIL, "A-48", "2101");
            setCustomValues(boost, oil);
            // Only the oil value is chosen: no standard PID, and not the other custom value
            link.setLiveSelection(() -> LiveSelection.of(
                    Collections.singleton(oil.definition().key().toString()), link.values()));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");

            link.startLiveData();
            await("the chosen custom value, several times", () -> count("2101") >= 4);
            assertEquals(42.0, link.values().get(ValueKey.of(0x01, OIL, "value")).value(), 1e-9);
            assertTrue("no standard PID is chosen", link.vehicleLink().pollPlan().periods().isEmpty());
            assertTrue(link.isActive());

            // Custom values set again while live data runs (the user edited one) keep the choice
            setCustomValues(boost, oil);
            int sent = count("2101");
            await("the chosen custom value read on", () -> count("2101") >= sent + 4);
            assertEquals("a custom value that was not chosen was read", 0, count("221634"));
            assertEquals("a PID that was not chosen was polled", 0, count("010C"));
            assertNull(link.values().get(ValueKey.of(0x01, BOOST, "value")));

            // The choice is read at each start
            link.setLiveSelection(null);
            link.startLiveData();
            await("every value once all are chosen", () -> count("221634") >= 2 && count("010C") >= 2);
            link.disconnect();
        }
    }

    /**
     * obd-ev9: only a custom value is chosen, so nothing but its own request can show that the
     * ignition is off. The value is read again once the ignition is back on.
     */
    @Test
    public void aCustomValueReadAloneComesBackWithTheIgnition() throws Exception {
        AtomicBoolean ignition = new AtomicBoolean(true);
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> !ignition.get() && !command.startsWith("AT") ? "NO DATA"
                    : command.equals("2101") ? "61 01 5A" : null);
            readOnly(custom(OIL, "A-48", "2101"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("the custom value", () -> link.values().get(ValueKey.of(0x01, OIL, "value")) != null);
            assertTrue("no standard PID is chosen", link.vehicleLink().pollPlan().periods().isEmpty());

            statuses.clear();
            ignition.set(false);
            awaitStatus("NO_VEHICLE_DATA");
            assertTrue(link.values().isUnavailable(0x01, OIL));

            int sent = count("2101");
            ignition.set(true);
            awaitStatus("VEHICLE_CONNECTED");
            await("the custom value read on", () -> count("2101") >= sent + 4);
            assertFalse(link.values().isUnavailable(0x01, OIL));
            link.disconnect();
        }
    }

    /**
     * obd-pog2: the same with the replies of an adapter that cannot reach the bus. They say nothing
     * about the value, so it is not marked unavailable, but the vehicle is asked.
     */
    @Test
    public void aCustomValueReadAloneNoticesThatTheBusIsNotReached() throws Exception {
        for (String reply : new String[] {"UNABLE TO CONNECT", "BUS INIT: ...ERROR", "CAN ERROR"}) {
            tearDown();
            setUp();
            received.clear();
            statuses.clear();
            AtomicBoolean ignition = new AtomicBoolean(true);
            try (ServerSocket server = loopbackServer()) {
                startVehicle(server, command -> !ignition.get() && !command.startsWith("AT") ? reply
                        : command.equals("2101") ? "61 01 5A" : null);
                readOnly(custom(OIL, "A-48", "2101"));
                link.connectNetwork("127.0.0.1", server.getLocalPort());
                awaitStatus("VEHICLE_CONNECTED");
                link.startLiveData();
                await("the custom value", () -> link.values().get(ValueKey.of(0x01, OIL, "value")) != null);

                statuses.clear();
                ignition.set(false);
                awaitStatus("NO_VEHICLE_DATA");
                assertFalse(reply, link.values().isUnavailable(0x01, OIL));

                int sent = count("2101");
                ignition.set(true);
                awaitStatus("VEHICLE_CONNECTED");
                await("the custom value read on after " + reply, () -> count("2101") >= sent + 4);
                assertFalse(reply, link.values().isUnavailable(0x01, OIL));
                link.disconnect();
            }
        }
    }

    /** obd-pog2: a reply now and then that the bus is not reached is no reason to ask the vehicle. */
    @Test
    public void aBusThatIsReachedAgainStartsTheCountAgain() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            // two in a row, then an answer, over and over
            startVehicle(server, command -> !command.equals("2101") ? null
                    : count("2101") % 3 == 0 ? "61 01 5A" : "UNABLE TO CONNECT");
            readOnly(custom(OIL, "A-48", "2101"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("several rounds", () -> count("2101") >= 12);

            assertEquals("the vehicle was asked", 0, vehicleChecksSince("2101"));
            assertFalse(link.values().isUnavailable(0x01, OIL));
            assertEquals(42.0, link.values().get(ValueKey.of(0x01, OIL, "value")).value(), 1e-9);
            assertEquals("VEHICLE_CONNECTED", statuses.get(statuses.size() - 1));
            link.disconnect();
        }
    }

    /** obd-ev9: the vehicle is there and just does not know the value. It is asked once, not in a loop. */
    @Test
    public void anUnsupportedCustomValueReadAloneStaysLeftAlone() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> null);
            readOnly(custom(BOOST, "A", "221634"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("the question to the vehicle", () -> vehicleChecksSince("221634") > 0);

            keepTheLinkBusyFor(10 * PERIOD_MS);
            assertEquals(3, count("221634"));
            assertEquals("the vehicle was asked again", 1, vehicleChecksSince("221634"));
            assertTrue(link.values().isUnavailable(0x01, BOOST));
            assertEquals("VEHICLE_CONNECTED", statuses.get(statuses.size() - 1));
            link.disconnect();
        }
    }

    /** obd-ev9: with a standard PID polled the engine notices a silent vehicle itself. */
    @Test
    public void theVehicleIsNotAskedWhileAStandardPidIsPolled() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> null);
            setCustomValues(custom(BOOST, "A", "221634"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("the value left alone", () -> link.values().isUnavailable(0x01, BOOST));

            keepTheLinkBusyFor(10 * PERIOD_MS);
            assertEquals(3, count("221634"));
            assertEquals(0, vehicleChecksSince("221634"));
            link.disconnect();
        }
    }

    /** obd-hn3: Live Data sets its custom values at every resume, mostly the same ones. */
    @Test
    public void theSameValuesSetAgainDoNotDisturbTheReading() throws Exception {
        try (ServerSocket server = loopbackServer()) {
            startVehicle(server, command -> command.equals("2101") ? "61 01 5A" : null);
            setCustomValues(custom(BOOST, "A", "221634"), custom(OIL, "A-48", "2101"));
            link.connectNetwork("127.0.0.1", server.getLocalPort());
            awaitStatus("VEHICLE_CONNECTED");
            link.startLiveData();
            await("one value read and the other left alone", () -> link.values().isUnavailable(0x01, BOOST)
                    && link.values().get(ValueKey.of(0x01, OIL, "value")) != null);

            setCustomValues(custom(BOOST, "A", "221634"), custom(OIL, "A-48", "2101"));
            assertTrue(link.values().isUnavailable(0x01, BOOST));
            assertEquals(42.0, link.values().get(ValueKey.of(0x01, OIL, "value")).value(), 1e-9);
            int sent = count("2101");
            await("the good value read on", () -> count("2101") >= sent + 5);
            assertEquals("the value left alone was asked again", 3, count("221634"));
            link.disconnect();
        }
    }

    /**
     * obd-hn3: the store has the new definitions a moment before the link has the new requests. An
     * answer to an old request that arrives in between is not a reading of the new definition.
     */
    @Test
    public void anAnswerToAReplacedRequestIsNotPublishedUnderItsSuccessor() throws Exception {
        for (String answer : new String[] {"62 16 34 01 F4", "NO DATA"}) {
            tearDown();
            setUp();
            received.clear();
            statuses.clear();
            // Usable answers count at once; the third NO DATA would mark the value unavailable
            int last = answer.equals("NO DATA") ? 3 : 1;
            CountDownLatch replaced = new CountDownLatch(1);
            try (ServerSocket server = loopbackServer()) {
                startVehicle(server, command -> {
                    if (command.equals("221634") && count("221634") == last) {
                        awaitLatch(replaced);
                    }
                    return command.equals("221634") ? answer : command.equals("2101") ? "61 01 5A" : null;
                });
                setCustomValues(custom(BOOST, "A", "221634"), custom(OIL, "A-48", "2101"));
                link.connectNetwork("127.0.0.1", server.getLocalPort());
                awaitStatus("VEHICLE_CONNECTED");
                link.startLiveData();
                await("the request under way", () -> count("221634") == last);

                link.values().register(custom(BOOST, "A*2", "221634").definition());
                int oil = count("2101");
                replaced.countDown();
                // The next custom request is sent after the held answer was dealt with
                await("the other value read on", () -> count("2101") > oil);
                assertNull(answer, link.values().get(ValueKey.of(0x01, BOOST, "value")));
                assertFalse(answer, link.values().isUnavailable(0x01, BOOST));
                link.disconnect();
            }
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    /** Sets this custom value and chooses it alone under "Values to read": no standard PID. */
    private void readOnly(CustomValue value) {
        setCustomValues(value);
        link.setLiveSelection(() -> LiveSelection.of(
                Collections.singleton(value.definition().key().toString()), link.values()));
    }

    private static CustomValue custom(int reservedPid, String formula, String request) {
        ValueDefinition definition = ValueDefinition.builder(ValueDefinition.Source.CUSTOM,
                        ValueStore.RESERVED_SERVICE, reservedPid, "value")
                .label("Custom " + Integer.toHexString(reservedPid)).unitMetric("kPa").decimals(1)
                .formula(formula).mnemonic("custom_" + Integer.toHexString(reservedPid))
                .pollPeriodMillis(PERIOD_MS).build();
        return new CustomValue(definition, request);
    }

    private void setCustomValues(CustomValue... values) {
        service.setCustomValues(Arrays.asList(values));
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertTrue(latch.await(WAIT_MS, TimeUnit.MILLISECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** How often the vehicle was asked 0100 after the first {@code command}; 0 before that one. */
    private int vehicleChecksSince(String command) {
        // A copy: the vehicle's thread is still adding, and a sub-list of the live list then throws.
        List<String> soFar = new ArrayList<>(received);
        int first = soFar.indexOf(command);
        return first < 0 ? 0 : Collections.frequency(soFar.subList(first, soFar.size()), "0100");
    }

    private int count(String command) {
        int n = 0;
        for (String c : received) {
            if (c.equals(command)) {
                n++;
            }
        }
        return n;
    }

    /** One-shot reads, one after the other, until the time has passed: the link is never idle. */
    private void keepTheLinkBusyFor(long millis) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < end) {
            CountDownLatch done = new CountDownLatch(1);
            link.readCurrent(new int[] {0x0C}, (ObdResult<List<DecodedValue>> r) -> done.countDown());
            assertTrue(done.await(WAIT_MS, TimeUnit.MILLISECONDS));
        }
    }

    /**
     * A listening socket on 127.0.0.1 only. One bound to every address can be given a port that
     * another process already holds on 127.0.0.1, and that process then gets the connection.
     */
    private static ServerSocket loopbackServer() throws IOException {
        return new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"));
    }

    /**
     * A minimal ELM327 on the first connection, on an ISO 15765-4 vehicle whose engine ECU supports
     * PID 0C: what {@code vehicle} answers, else a banner for ATZ, OK for other AT commands, NO DATA
     * for requests. Records every command it receives.
     */
    private void startVehicle(ServerSocket server, Function<String, String> vehicle) {
        Thread adapter = new Thread(() -> {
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
                    // before the answer: the link cannot have moved on when the command is counted
                    record(received, command);
                    String answer = vehicle.apply(command);
                    if (answer == null) {
                        if (command.equals("ATZ") || command.equals("ATWS")) {
                            answer = "\r\rELM327 v1.5";
                        } else if (command.equals("ATDPN")) {
                            answer = "A6";
                        } else if (command.startsWith("AT")) {
                            answer = "OK";
                        } else if (command.startsWith("0100")) {
                            answer = "41 00 00 10 00 00";
                        } else if (command.startsWith("010C")) {
                            answer = "41 0C 1A F8";
                        } else {
                            answer = "NO DATA";
                        }
                    }
                    out.write((answer + "\r\r>").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
            } catch (IOException e) {
                // the link closed the connection
            }
        }, "fake-elm");
        adapter.setDaemon(true);
        adapter.start();
    }

    private void awaitStatus(String status) throws InterruptedException {
        await(status, () -> statuses.contains(status));
    }

    /** Adds {@code item} to {@code list} and wakes {@link #await}. */
    private <T> void record(List<T> list, T item) {
        list.add(item);
        synchronized (events) {
            events.notifyAll();
        }
    }

    /**
     * Waits until {@code done} holds, re-checking it on every recorded event (polling goes on, so
     * events keep coming). Fails after {@link #WAIT_MS}, showing what was received and reported.
     */
    private void await(String what, BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        synchronized (events) {
            while (!done.getAsBoolean()) {
                long left = deadline - System.nanoTime();
                assertTrue("timed out waiting for " + what + ", received: " + received + ", statuses: "
                        + statuses, left > 0);
                TimeUnit.NANOSECONDS.timedWait(events, left);
            }
        }
    }
}
