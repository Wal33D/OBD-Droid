package com.obddroid.link;

import static com.obddroid.link.TestSupport.expectAdapterInit;
import static com.obddroid.link.TestSupport.expectCanVehicle;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.ElmSession;
import com.obddroid.link.elm.ElmStatus;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.transport.ScriptedTransport.Reply;
import com.obddroid.link.transport.Transport;
import com.obddroid.link.value.ValueStore;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A call cancelled while it runs (spec C20, 4.1, 4.5): the exchange in progress ends, nothing
 * more is sent for the call except the command that restores the adapter ({@code ATH0}), and
 * that command waits for the prompt of the exchange that was cut short and for its own reply.
 * Scripted adapter only: no device, no car.
 */
public class CancelledCallTest {

    private static final long WAIT = 5;
    private static final String MIDS_01_TO_05 = "46 00 F8 00 00 00\r\r>";
    private static final String MID_HEADERS_ON = "7E8 10 0A 46 %s 05 10 00 64\r7E8 21 00 00 00 96 00 00 00\r\r>";

    private final ScriptedTransport t = TestSupport.transport();
    private VehicleLink link;

    @After
    public void cleanUp() throws Exception {
        Thread.interrupted(); // a test thread that played the cancelled I/O thread
        if (link != null) {
            link.shutdown().get(WAIT, TimeUnit.SECONDS);
        }
    }

    /**
     * The scripted adapter behind a transport whose wait for the reply to {@code command} is
     * interrupted once, as {@code LinkCall.cancel(true)} does to the I/O thread: that read
     * returns nothing and leaves the thread interrupted. The adapter's reply is still on its
     * way and is read later.
     */
    private Transport cancelledDuring(final String command) {
        return cancelledDuring(t, command);
    }

    private static Transport cancelledDuring(ScriptedTransport adapter, String command) {
        return cancelledDuring(adapter, command, 1);
    }

    /** As above, from the {@code nth} time that {@code command} is sent. */
    private static Transport cancelledDuring(ScriptedTransport adapter, String command, int nth) {
        return cancelledDuring(adapter, command, nth, Integer.MAX_VALUE);
    }

    /** As above, up to and including the {@code last} time. */
    private static Transport cancelledDuring(final ScriptedTransport adapter, final String command, final int nth,
            final int last) {
        return new Transport() {
            private boolean armed;
            private int seen;

            @Override
            public void write(byte[] data) throws IOException {
                if (new String(data, StandardCharsets.US_ASCII).trim().equals(command)) {
                    seen++;
                    armed = seen >= nth && seen <= last;
                }
                adapter.write(data);
            }

            @Override
            public int read(byte[] buffer, long timeoutMillis) throws IOException {
                if (armed && timeoutMillis > 0) {
                    armed = false;
                    Thread.currentThread().interrupt();
                    return 0;
                }
                return adapter.read(buffer, timeoutMillis);
            }

            @Override
            public void close() {
                adapter.close();
            }
        };
    }

    private ObdClient connected(Transport transport) {
        expectAdapterInit(t);
        expectCanVehicle(t);
        ObdClient client = new ObdClient(transport, t.clock(), LinkOptions.builder().readVinAtInit(false).build(),
                TestSupport.table(), LinkLogger.NONE);
        assertTrue(client.initialize().vehicleConnected());
        assertEquals(0, t.remainingExpectations());
        return client;
    }

    private List<String> sentSince(int from) {
        List<String> all = t.sent();
        return new ArrayList<>(all.subList(from, all.size()));
    }

    /** What the old engine went on to send after the cancel; scripted so that it shows in {@code sent}. */
    private void answerTheRestOfTheMids() {
        for (String mid : new String[] {"03", "04", "05"}) {
            t.on("06" + mid, String.format(MID_HEADERS_ON, mid));
        }
        t.on("ATH1", "OK\r\r>").on("ATH0", "OK\r\r>");
    }

    @Test
    public void cancelDuringOneOfSeveralRequestsSendsOnlyTheHeaderRestore() {
        ObdClient client = connected(cancelledDuring("0602"));
        final List<String> restoreReply = new ArrayList<>();
        final List<String> discarded = new ArrayList<>();
        client.addRawListener((command, line) -> {
            if ("ATH0".equals(command)) {
                restoreReply.add(line);
            } else if (command == null) {
                discarded.add(line);
            }
        });
        int before = t.sent().size();
        t.expect("0600", MIDS_01_TO_05)
                .expect("ATH1", "OK\r\r>")
                .expect("0601", String.format(MID_HEADERS_ON, "01"))
                .expect("ATH0", "OK\r\r>")
                .expect("ATH1", "OK\r\r>")
                .expect("0602", Reply.silence().then(150, String.format(MID_HEADERS_ON, "02")))
                .expect("ATH0", "OK\r\r>");
        answerTheRestOfTheMids();

        ObdResult<List<MonitorTest>> r = client.readAllMonitorTests(true);

        assertEquals(Arrays.asList("0600", "ATH1", "0601", "ATH0", "ATH1", "0602", "ATH0"), sentSince(before));
        assertEquals(ObdError.CANCELLED, r.error());
        assertTrue("the cancel request is still on the thread for the caller", Thread.interrupted());
        // The answer to 0602 came after the cancel: discarded, and not taken for the answer to ATH0.
        assertEquals(Arrays.asList("OK", "OK"), restoreReply);
        assertEquals(Arrays.asList("7E8 10 0A 46 02 05 10 00 64", "7E8 21 00 00 00 96 00 00 00"), discarded);

        // The adapter is back to headers off and the client knows it: the next call starts with ATH1.
        t.expect("ATH1", "OK\r\r>").expect("0603", String.format(MID_HEADERS_ON, "03")).expect("ATH0", "OK\r\r>");
        assertTrue(client.readMonitorTests(0x03, true).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void cancelDuringTheSwitchToHeadersOnSwitchesThemOffAgain() {
        ObdClient client = connected(cancelledDuring(t, "ATH1", 2)); // the first one is in the connect
        int before = t.sent().size();
        t.expect("ATH1", Reply.silence().then(20, "OK\r\r>")).expect("ATH0", "OK\r\r>");
        t.on("03", "7E8 02 43 00\r\r>");

        ObdResult<List<Dtc>> r = client.readDtcs(Dtc.Kind.STORED, true);

        assertEquals(Arrays.asList("ATH1", "ATH0"), sentSince(before));
        assertEquals(ObdError.CANCELLED, r.error());
        assertTrue(Thread.interrupted());
        t.expect("03", "43 00\r\r>");
        assertTrue("headers are off again", client.readDtcs(Dtc.Kind.STORED, false).isOk());
    }

    @Test
    public void aCallCancelledBeforeItsFirstCommandSendsNothing() {
        ObdClient client = connected(t);
        int before = t.sent().size();
        t.on("ATH1", "OK\r\r>").on("ATH0", "OK\r\r>").on("03", "7E8 02 43 00\r\r>");

        Thread.currentThread().interrupt();
        ObdResult<List<Dtc>> r = client.readDtcs(Dtc.Kind.STORED, true);

        assertEquals(new ArrayList<String>(), sentSince(before));
        assertEquals(ObdError.CANCELLED, r.error());
    }

    @Test
    public void aCancelledFreezeFrameSnapshotStopsAndIsNotCached() {
        ObdClient client = connected(cancelledDuring("020C00"));
        int before = t.sent().size();
        t.expect("020200", "42 02 00 01 00\r\r>")
                .expect("020000", "42 00 00 40 18 00 00\r\r>")
                .expect("020C00", Reply.silence().then(150, "42 0C 00 1A F8\r\r>"));
        t.on("020D00", "42 0D 00 28\r\r>");

        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);

        assertEquals(Arrays.asList("020200", "020000", "020C00"), sentSince(before));
        assertEquals(ObdError.CANCELLED, r.error());
        assertNull(client.cachedFreezeFrame());
    }

    @Test
    public void aTimingChangeDueWhenTheCallIsCancelledIsSentWithTheNextRequest() {
        expectAdapterInit(t, "ATAT0");
        expectCanVehicle(t);
        ObdClient client = TestSupport.client(t, LinkOptions.builder()
                .adaptiveTiming(LinkOptions.AdaptiveTiming.APP).readVinAtInit(false).build());
        assertTrue(client.initialize().vehicleConnected());
        t.expect("010C", "41 0C 1A F8\r\r>").expect("010C", "NO DATA\r\r>"); // Q-10: ATST is due now
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(ObdError.NO_DATA, client.readCurrent(0x0C).error());
        int before = t.sent().size();

        Thread.currentThread().interrupt();
        assertEquals(ObdError.CANCELLED, client.readCurrent(0x0C).error());
        assertEquals(new ArrayList<String>(), sentSince(before));
        assertTrue(Thread.interrupted());

        t.expect("ATST64", "OK\r\r>").expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(Arrays.asList("ATST64", "010C"), sentSince(before));
    }

    // ---- the adapter session ------------------------------------------------------------------

    private static final long TIMEOUT = 1_200;

    private ElmSession session(Transport transport) {
        return new ElmSession(transport, t.clock(), LinkLogger.NONE);
    }

    @Test
    public void sessionSendsNothingWhileTheThreadIsInterrupted() {
        ElmSession session = session(t);
        t.on("010C", "41 0C 1A F8\r\r>");

        Thread.currentThread().interrupt();
        ElmReply r = session.execute("010C", TIMEOUT);

        assertEquals(ElmStatus.CANCELLED, r.status());
        assertEquals(new ArrayList<String>(), t.sent());
        assertFalse(session.isPromptOwed());
        assertTrue("execute() leaves the cancel request on the thread", Thread.interrupted());
    }

    @Test
    public void sessionWaitsForThePromptACancelledCommandOwesBeforeTheNextCommand() {
        ElmSession session = session(cancelledDuring("0105"));
        t.expect("0105", Reply.silence().then(300, "41 05 7B\r\r>")).expect("010C", "41 0C 1A F8\r\r>");

        assertEquals(ElmStatus.CANCELLED, session.execute("0105", TIMEOUT).status());
        assertTrue(session.isPromptOwed());
        assertTrue(Thread.interrupted()); // the next call starts with the interrupt cleared
        long before = t.clock().nowMillis();
        ElmReply r = session.execute("010C", TIMEOUT);

        assertEquals(ElmStatus.OK, r.status());
        assertEquals(TestSupport.lines("41 0C 1A F8"), r.lines());
        assertEquals("waited for the late reply, no longer", 300, t.clock().nowMillis() - before);
        assertFalse(session.isPromptOwed());
    }

    @Test
    public void anOwedPromptThatNeverComesHoldsTheNextCommandOnlyUntilTheCancelledWaitWouldHaveEnded() {
        ElmSession session = session(cancelledDuring("0105"));
        t.expect("0105", Reply.silence()).expect("010C", "41 0C 1A F8\r\r>");

        assertEquals(ElmStatus.CANCELLED, session.execute("0105", TIMEOUT).status());
        assertTrue(Thread.interrupted());
        long before = t.clock().nowMillis();
        ElmReply r = session.execute("010C", TIMEOUT);

        assertEquals(ElmStatus.OK, r.status());
        assertEquals(TIMEOUT, t.clock().nowMillis() - before);
        assertEquals(Arrays.asList("0105", "010C"), t.sent());
    }

    @Test
    public void afterATimeoutTheNextCommandIsNotHeldBack() {
        ElmSession session = session(t);
        t.expect("0105", Reply.silence()).expect("010C", "41 0C 1A F8\r\r>");

        assertEquals(ElmStatus.TIMEOUT, session.execute("0105", TIMEOUT).status());
        long before = t.clock().nowMillis();
        assertEquals(ElmStatus.OK, session.execute("010C", TIMEOUT).status());
        assertEquals(0, t.clock().nowMillis() - before);
    }

    @Test
    public void anUninterruptedCommandIsSentAndAnsweredAndKeepsTheInterruptForTheCaller() {
        ElmSession session = session(t);
        t.expect("ATH1", "OK\r\r>").expect("ATH0", Reply.silence().then(50, "OK\r\r>"));
        assertTrue(session.execute("ATH1", TIMEOUT).isOk());

        Thread.currentThread().interrupt();
        ElmReply r = session.executeUninterrupted("ATH0", TIMEOUT);

        assertEquals(ElmStatus.OK, r.status());
        assertEquals(TestSupport.lines("OK"), r.rawLines());
        assertFalse(session.headersOn());
        assertTrue(Thread.interrupted());
    }

    @Test
    public void anInterruptDuringAnUninterruptedCommandDoesNotEndItsWait() {
        ElmSession session = session(cancelledDuring("ATH0"));
        t.expect("ATH0", Reply.silence().then(50, "OK\r\r>"));

        ElmReply r = session.executeUninterrupted("ATH0", TIMEOUT);

        assertEquals(ElmStatus.OK, r.status());
        assertFalse(session.isPromptOwed());
        assertTrue(Thread.interrupted());
    }

    @Test
    public void theLateReplyToACancelledQuietCommandIsNotShown() {
        ElmSession session = session(cancelledDuring("ATXX1"));
        final List<String> shown = new ArrayList<>();
        session.addRawListener((command, line) -> shown.add(command + ": " + line));
        t.expect("ATXX1", Reply.silence().then(50, "SECRET\r\r>")).expect("ATI", "ELM327 v1.5\r\r>");

        assertEquals(ElmStatus.CANCELLED, session.execute("ATXX1", TIMEOUT, true).status());
        assertTrue(Thread.interrupted());
        assertTrue(session.execute("ATI", TIMEOUT).isOk());

        assertEquals(Arrays.asList("ATI: ELM327 v1.5"), shown);
    }

    @Test
    public void heldInterruptsComeBackWhenTheyAreReleased() {
        ElmSession session = session(cancelledDuring("ATE0"));
        t.expect("ATE0", Reply.silence().then(50, "OK\r\r>")).expect("ATH0", "OK\r\r>").expect("ATL0", "OK\r\r>");

        session.holdInterrupts();
        assertEquals(ElmStatus.OK, session.execute("ATE0", TIMEOUT).status());
        assertEquals(ElmStatus.OK, session.executeUninterrupted("ATH0", TIMEOUT).status());
        assertFalse("still held after an uninterrupted command", Thread.currentThread().isInterrupted());
        assertEquals(ElmStatus.OK, session.execute("ATL0", TIMEOUT).status());
        session.releaseInterrupts();

        assertEquals(ElmStatus.CANCELLED, session.execute("ATS0", TIMEOUT).status());
        assertTrue(Thread.interrupted());
        assertEquals(Arrays.asList("ATE0", "ATH0", "ATL0"), t.sent());
    }

    @Test
    public void aHeldInterruptIsNoSilenceToTheDrain() {
        final int[] reads = {0};
        ElmSession session = session(new Transport() {
            @Override
            public void write(byte[] data) throws IOException {
                t.write(data);
            }

            @Override
            public int read(byte[] buffer, long timeoutMillis) throws IOException {
                if (reads[0]++ == 0) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
                return t.read(buffer, timeoutMillis);
            }

            @Override
            public void close() {
                t.close();
            }
        });
        t.unsolicited("junk");

        session.holdInterrupts();
        assertEquals(4, session.drain(200, 2_000));
        session.releaseInterrupts();

        assertTrue(Thread.interrupted());
    }

    // ---- a re-initialisation inside a request ---------------------------------------------------

    /** What a re-initialisation of a connected CAN vehicle sends, without the VIN read. */
    private static final List<String> REINIT_COMMANDS = Arrays.asList("ATZ", "ATE0", "ATL0", "ATS1", "ATH0",
            "ATAT1", "ATSP0", "ATI", "ATRV", "0100", "ATDPN");

    /** Steps 2-10 once more on the same connection: AT@1 got ? the first time and is not sent again. */
    private static ScriptedTransport expectAdapterInitAgain(ScriptedTransport adapter) {
        return expectAdapterInit(adapter, "ATAT1", "AT@1", null);
    }

    /** The client after a connect, with a cancel to come during {@code command} of the next init run. */
    private static ObdClient cancelledInTheNextInit(ScriptedTransport adapter, String command,
            LinkOptions.Builder options) {
        // The connect sends 0100 and ATH0 once more, to learn the ECU addresses.
        int nth = command.equals("0100") || command.equals("ATH0") ? 3 : 2;
        expectAdapterInit(adapter);
        expectCanVehicle(adapter);
        ObdClient client = new ObdClient(cancelledDuring(adapter, command, nth, nth), adapter.clock(),
                options.readVinAtInit(false).build(), TestSupport.table(), LinkLogger.NONE);
        assertTrue(command, client.initialize().vehicleConnected());
        return client;
    }

    private static void assertSetUpAgain(String at, ScriptedTransport adapter, ObdClient client) {
        assertTrue(at + ": the cancel request is still on the thread", Thread.interrupted());
        assertEquals(at, 0, adapter.remainingExpectations());
        assertFalse(at + ": the link stays open", adapter.isClosed());
        assertEquals(at, LinkState.VEHICLE_CONNECTED, client.state());
        assertTrue(at, client.supportedPids().isSupported(0x0C));
        int before = adapter.sent().size();
        adapter.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(at, client.readCurrent(0x0C).isOk());
        assertEquals(at + ": no second init", Arrays.asList("010C"),
                adapter.sent().subList(before, adapter.sent().size()));
    }

    @Test
    public void aReinitAfterAResetIsFinishedWhicheverStepTheCancelLandsIn() {
        for (String command : REINIT_COMMANDS) {
            ScriptedTransport adapter = TestSupport.transport();
            ObdClient client = cancelledInTheNextInit(adapter, command, LinkOptions.builder());
            List<String> events = eventsOf(client);
            int before = adapter.sent().size();
            adapter.expect("010C", "LV RESET\r\r>");
            TestSupport.expectCanVehicleAgain(expectAdapterInitAgain(adapter));

            ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C);

            assertEquals(command, ObdError.CANCELLED, r.error());
            List<String> all = adapter.sent();
            assertEquals(command, "010C", all.get(before));
            assertEquals(command, REINIT_COMMANDS, all.subList(before + 1, all.size()));
            assertFalse(command + ": " + events, events.contains("LINK_LOST"));
            assertFalse(command + ": " + events, events.contains("NO_VEHICLE_DATA"));
            assertSetUpAgain(command, adapter, client);
        }
    }

    @Test
    public void aReinitBeforeARequestIsFinishedAndTheCancelledRequestIsNotSent() {
        for (String command : new String[] {"ATZ", "ATE0", "ATDPN"}) {
            for (String request : new String[] {"read", "select", "raw"}) {
                String at = command + " " + request;
                ScriptedTransport adapter = TestSupport.transport();
                ObdClient client = cancelledInTheNextInit(adapter, command, LinkOptions.builder());
                adapter.unsolicited("ELM327 v1.5\r\r>");
                int before = adapter.sent().size();
                TestSupport.expectCanVehicleAgain(expectAdapterInitAgain(adapter));

                if (request.equals("read")) {
                    assertEquals(at, ObdError.CANCELLED, client.readCurrent(0x0C).error());
                } else if (request.equals("select")) {
                    assertEquals(at, ObdError.CANCELLED, client.selectEcu(0x7E8).error());
                } else {
                    assertEquals(at, ElmStatus.CANCELLED, client.raw("010C", 1_000).status());
                }

                assertEquals(at, REINIT_COMMANDS, adapter.sent().subList(before, adapter.sent().size()));
                assertSetUpAgain(at, adapter, client);
            }
        }
    }

    @Test
    public void aReinitAfterErrorsInARowIsFinishedAndTheRequestIsCancelled() {
        ObdClient client = cancelledInTheNextInit(t, "ATE0", LinkOptions.builder().resetOnErrorCount(1));
        t.expect("010C", "7F 01 22\r\r>");
        TestSupport.expectCanVehicleAgain(expectAdapterInitAgain(t));

        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C);

        assertEquals(ObdError.CANCELLED, r.error());
        assertSetUpAgain("ATE0", t, client);
    }

    /** Nobody is left to use the link: here the cancel ends the re-init too, with the connection. */
    @Test
    public void aConnectCancelledDuringAReinitInsideItSendsNothingMoreAndEndsDisconnected() {
        for (String command : new String[] {"ATZ", "ATE0", "ATRV"}) {
            ScriptedTransport adapter = TestSupport.transport();
            expectAdapterInit(adapter).expect("0100", "LV RESET\r\r>");
            expectAdapterInitAgain(adapter);
            ObdClient client = new ObdClient(cancelledDuring(adapter, command, 2), adapter.clock(),
                    LinkOptions.defaults(), TestSupport.table(), LinkLogger.NONE);
            List<String> events = eventsOf(client);

            InitResult r = client.initialize();

            assertTrue(command, Thread.interrupted());
            assertEquals(command, ObdError.CANCELLED, r.error());
            assertEquals(command, LinkState.DISCONNECTED, client.state());
            assertEquals(command, command, adapter.sent().get(adapter.sent().size() - 1));
            assertTrue(command, adapter.isClosed());
            assertTrue(command + ": " + events, events.contains("DISCONNECTED"));
            assertFalse(command + ": " + events, events.contains("LINK_LOST"));
            assertFalse(command + ": " + events, events.contains("NO_VEHICLE_DATA"));
        }
    }

    @Test
    public void aFirstDetectionCancelledDuringAReinitKeepsTheVehicleThatRunFound() {
        expectAdapterInit(t).expect("0100", "UNABLE TO CONNECT\r\r>");
        ObdClient client = new ObdClient(cancelledDuring(t, "ATE0", 2, 2), t.clock(),
                LinkOptions.builder().readVinAtInit(false).build(), TestSupport.table(), LinkLogger.NONE);
        assertEquals(LinkState.NO_VEHICLE_DATA, client.initialize().state());
        t.expect("0100", "LV RESET\r\r>");
        expectCanVehicle(expectAdapterInitAgain(t));

        assertEquals(ObdError.CANCELLED, client.discoverSupported(0x01).error());

        assertTrue(client.isVehicleReached());
        assertSetUpAgain("ATE0", t, client);
    }

    // ---- discovery on a vehicle that was reached ------------------------------------------------

    private static final String WALKING_0100 = "41 00 BE 3E B8 11\r\r>";

    @Test
    public void aCancelledDiscoveryKeepsTheSupportedPidsKnownBefore() {
        ObdClient client = connected(cancelledDuring("0120"));
        SupportedPids known = client.supportedPids();
        t.expect("0100", WALKING_0100).expect("0120", Reply.silence().then(50, "41 20 80 01 A0 00\r\r>"));

        assertEquals(ObdError.CANCELLED, client.discoverSupported(0x01).error());

        assertTrue(Thread.interrupted());
        assertSame(known, client.supportedPids());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    @Test
    public void aCancelledLaterDetectionIsNotReportedAsConnected() {
        ObdClient client = connected(cancelledDuring("0120"));
        SupportedPids known = client.supportedPids();
        t.expect("0100", WALKING_0100).expect("ATDPN", "A6\r\r>")
                .expect("0120", Reply.silence().then(50, "41 20 80 01 A0 00\r\r>"));

        InitResult r = client.connectVehicle();

        assertTrue(Thread.interrupted());
        assertEquals(LinkState.NO_VEHICLE_DATA, r.state());
        assertEquals(ObdError.CANCELLED, r.error());
        assertNull(r.supportedPids());
        assertSame(known, client.supportedPids());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
    }

    // ---- the link, with its real I/O thread ---------------------------------------------------

    /**
     * The scripted adapter behind a transport that waits for the reply to {@code command} until
     * the I/O thread is interrupted, once; the reply itself arrives after that.
     */
    private Transport waitingForACancelDuring(final String command, final CountDownLatch waiting) {
        return new Transport() {
            private boolean armed;

            @Override
            public void write(byte[] data) throws IOException {
                if (waiting.getCount() > 0 && new String(data, StandardCharsets.US_ASCII).trim().equals(command)) {
                    armed = true;
                }
                t.write(data);
            }

            @Override
            public int read(byte[] buffer, long timeoutMillis) throws IOException {
                if (armed && timeoutMillis > 0) {
                    armed = false;
                    waiting.countDown();
                    try {
                        new CountDownLatch(1).await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return 0;
                }
                return t.read(buffer, timeoutMillis);
            }

            @Override
            public void close() {
                t.close();
            }
        };
    }

    @Test
    public void cancellingACallInFlightOnTheLinkSendsOnlyTheHeaderRestore() throws Exception {
        expectAdapterInit(t);
        expectCanVehicle(t);
        t.expect("0600", MIDS_01_TO_05)
                .expect("ATH1", "OK\r\r>")
                .expect("0601", String.format(MID_HEADERS_ON, "01"))
                .expect("ATH0", "OK\r\r>")
                .expect("ATH1", "OK\r\r>")
                .expect("0602", Reply.silence().then(150, String.format(MID_HEADERS_ON, "02")))
                .expect("ATH0", "OK\r\r>");
        answerTheRestOfTheMids();
        t.on("010C", "41 0C 1A F8\r\r>");
        final VirtualClock clock = t.clock();
        final List<String> states = new CopyOnWriteArrayList<>();
        link = new VehicleLink(new ValueStore(TestSupport.table(), clock), null, clock, TestSupport.table(), null,
                (lock, ms) -> clock.advance(ms));
        link.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                states.add(current.name());
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        CountDownLatch waiting = new CountDownLatch(1);
        assertTrue(link.connect(waitingForACancelDuring("0602", waiting),
                LinkOptions.builder().readVinAtInit(false).build(), null).get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        int before = t.sent().size();

        LinkCall<ObdResult<List<MonitorTest>>> call = link.allMonitorTests(true);
        assertTrue(waiting.await(WAIT, TimeUnit.SECONDS));
        assertTrue(call.cancel(true));
        try {
            call.get(WAIT, TimeUnit.SECONDS);
            fail("cancelled call returned a value");
        } catch (CancellationException expected) {
            // as it should
        }
        // The next call runs once the cancelled one has left the I/O thread.
        ObdResult<List<DecodedValue>> next = link.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS);

        assertEquals(Arrays.asList("0600", "ATH1", "0601", "ATH0", "ATH1", "0602", "ATH0", "010C"), sentSince(before));
        assertTrue(next.toString(), next.isOk());
        assertTrue(call.isCancelled());
        assertFalse("not a lost link: " + states, states.contains("LINK_LOST"));
        assertEquals(LinkState.VEHICLE_CONNECTED, link.state());
    }

    // ---- the connect call itself --------------------------------------------------------------

    /** What a connection sends with the default options: spec 4.2 steps 2-13 on the scripted CAN vehicle. */
    private static final List<String> CONNECT_COMMANDS = Arrays.asList("ATZ", "ATE0", "ATL0", "ATS1", "ATH0",
            "ATAT1", "ATSP0", "ATI", "AT@1", "ATRV", "0100", "ATDPN", "ATH1", "0100", "ATH0", "0902");

    /** Scripts a whole connection; the reply to the VIN request is never read by these tests. */
    private static ScriptedTransport expectConnection(ScriptedTransport adapter) {
        expectAdapterInit(adapter);
        expectCanVehicle(adapter);
        return adapter.expect("0902", "NO DATA\r\r>");
    }

    /** Records the client's state changes and init steps in the order they were reported. */
    private static List<String> eventsOf(ObdClient client) {
        final List<String> events = new ArrayList<>();
        client.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                events.add(current.name());
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
                events.add(step + " " + command + " " + outcome);
            }
        });
        return events;
    }

    @Test
    public void aConnectCancelledDuringEchoOffSendsNothingMoreAndEndsDisconnected() {
        expectConnection(t);
        ObdClient client = new ObdClient(cancelledDuring("ATE0"), t.clock(), LinkOptions.builder().build(),
                TestSupport.table(), LinkLogger.NONE);
        List<String> events = eventsOf(client);

        InitResult r = client.initialize();

        assertEquals(Arrays.asList("ATZ", "ATE0"), t.sent());
        assertEquals(LinkState.DISCONNECTED, r.state());
        assertEquals(ObdError.CANCELLED, r.error());
        assertFalse(r.adapterReady());
        assertEquals(LinkState.DISCONNECTED, client.state());
        assertTrue("the transport is closed", t.isClosed());
        assertEquals(Arrays.asList("ADAPTER_INIT", "1 null ok", "2 ATZ ok", "3 ATE0 cancelled", "DISCONNECTED"),
                events);
        assertTrue("the cancel request is still on the thread for the caller", Thread.interrupted());
    }

    @Test
    public void aConnectCancelledDuringTheVoltageReadDoesNotGoOnToTheVehicle() {
        expectConnection(t);
        ObdClient client = new ObdClient(cancelledDuring("ATRV"), t.clock(), LinkOptions.builder().build(),
                TestSupport.table(), LinkLogger.NONE);
        List<String> events = eventsOf(client);

        InitResult r = client.initialize();

        assertEquals(CONNECT_COMMANDS.subList(0, CONNECT_COMMANDS.indexOf("ATRV") + 1), t.sent());
        assertEquals(LinkState.DISCONNECTED, r.state());
        assertEquals(ObdError.CANCELLED, r.error());
        assertEquals(LinkState.DISCONNECTED, client.state());
        assertTrue("the transport is closed", t.isClosed());
        assertEquals("10 ATRV cancelled", events.get(events.size() - 2));
        assertEquals("DISCONNECTED", events.get(events.size() - 1));
        assertFalse(events.toString(), events.contains("ADAPTER_READY"));
        assertTrue(Thread.interrupted());
    }

    @Test
    public void aConnectCancelledDuringAnyStepSendsNothingMoreAndEndsDisconnected() {
        for (int i = 0; i < CONNECT_COMMANDS.size(); i++) {
            List<String> upToHere = CONNECT_COMMANDS.subList(0, i + 1);
            String command = CONNECT_COMMANDS.get(i);
            ScriptedTransport adapter = expectConnection(TestSupport.transport());
            ObdClient client = new ObdClient(
                    cancelledDuring(adapter, command, Collections.frequency(upToHere, command)), adapter.clock(),
                    LinkOptions.builder().build(), TestSupport.table(), LinkLogger.NONE);
            List<String> events = eventsOf(client);

            InitResult r = client.initialize();

            assertTrue(command, Thread.interrupted());
            assertEquals(command, upToHere, adapter.sent());
            assertEquals(command, LinkState.DISCONNECTED, r.state());
            assertEquals(command, ObdError.CANCELLED, r.error());
            assertNull(command, r.adapter());
            assertNull(command, r.supportedPids());
            assertEquals(command, LinkState.DISCONNECTED, client.state());
            assertTrue(command + ": the transport is closed", adapter.isClosed());
            assertEquals(command + ": " + events, "DISCONNECTED", events.get(events.size() - 1));
            for (String state : new String[] {"LINK_LOST", "NO_VEHICLE_DATA", "VEHICLE_CONNECTED"}) {
                assertFalse(command + ": " + events, events.contains(state));
            }
        }
    }

    @Test
    public void aConnectCancelledDuringACustomInitCommandDoesNotSendTheNextOne() {
        expectAdapterInit(t, "ATAT1", "ATI", null, "AT@1", null, "ATRV", null);
        t.expect("ATCAF1", "OK\r\r>");
        t.on("ATCFC1", "OK\r\r>").on("ATI", "ELM327 v1.5\r\r>").on("AT@1", "?\r\r>").on("ATRV", "12.6V\r\r>");
        ObdClient client = new ObdClient(cancelledDuring("ATCAF1"), t.clock(),
                LinkOptions.builder().customInitCommand("ATCAF1").customInitCommand("ATCFC1").build(),
                TestSupport.table(), LinkLogger.NONE);
        List<String> events = eventsOf(client);

        InitResult r = client.initialize();

        assertEquals(Arrays.asList("ATZ", "ATE0", "ATL0", "ATS1", "ATH0", "ATAT1", "ATSP0", "ATCAF1"), t.sent());
        assertEquals(LinkState.DISCONNECTED, r.state());
        assertEquals(ObdError.CANCELLED, r.error());
        assertTrue("the transport is closed", t.isClosed());
        assertEquals("9 custom 1 cancelled", events.get(events.size() - 2));
        assertEquals("DISCONNECTED", events.get(events.size() - 1));
        assertTrue(Thread.interrupted());
    }

    @Test
    public void aConnectCancelledBeforeItsFirstCommandSendsNothing() {
        expectConnection(t);
        ObdClient client = TestSupport.client(t, LinkOptions.builder().build());

        Thread.currentThread().interrupt();
        InitResult r = client.initialize();

        assertEquals(new ArrayList<String>(), t.sent());
        assertEquals(LinkState.DISCONNECTED, r.state());
        assertEquals(ObdError.CANCELLED, r.error());
        assertEquals(LinkState.DISCONNECTED, client.state());
        assertTrue("the transport is closed", t.isClosed());
        assertTrue(Thread.interrupted());
    }

    /** A link on the virtual clock whose state changes go to {@code states}. */
    private VehicleLink linkReporting(final List<String> states) {
        final VirtualClock clock = t.clock();
        link = new VehicleLink(new ValueStore(TestSupport.table(), clock), null, clock, TestSupport.table(), null,
                (lock, ms) -> clock.advance(ms));
        link.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                states.add(current.name());
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        return link;
    }

    private static void assertCancelled(LinkCall<?> call) throws Exception {
        try {
            call.get(WAIT, TimeUnit.SECONDS);
            fail("cancelled call returned a value");
        } catch (CancellationException expected) {
            // as it should
        }
    }

    /** A detection after the connection (poll, discovery) cancelled at each command: start over next time. */
    @Test
    public void aCancelledFirstDetectionLeavesTheVehicleNotReached() {
        String[][] cuts = {{"0100", "2"}, {"ATDPN", "1"}, {"0120", "1"}, {"ATH1", "1"}, {"0100", "3"}, {"0902", "1"}};
        for (String[] cut : cuts) {
            String at = cut[0] + " #" + cut[1];
            int nth = Integer.parseInt(cut[1]);
            ScriptedTransport adapter = TestSupport.transport();
            expectAdapterInit(adapter).expect("0100", "UNABLE TO CONNECT\r\r>");
            ObdClient client = new ObdClient(cancelledDuring(adapter, cut[0], nth, nth),
                    adapter.clock(), LinkOptions.defaults(), TestSupport.table(), LinkLogger.NONE);
            assertEquals(at, LinkState.NO_VEHICLE_DATA, client.initialize().state());
            adapter.on("0100", "41 00 BE 3E B8 11\r\r>").on("ATDPN", "A6\r\r>")
                    .on("0120", "41 20 80 01 A0 00\r\r>")
                    .on("ATH1", "OK\r\r>").on("ATH0", "OK\r\r>").on("0902", "NO DATA\r\r>");

            assertEquals(at, ObdError.CANCELLED, client.discoverSupported(0x01).error());
            assertTrue(at, Thread.interrupted());
            assertEquals(at, LinkState.NO_VEHICLE_DATA, client.state());
            assertFalse(at, client.isVehicleReached());
            assertNull(at, client.supportedPids());
            assertFalse(at + ": the link stays open", adapter.isClosed());

            int before = adapter.sent().size();
            ObdResult<SupportedPids> again = client.discoverSupported(0x01);
            assertTrue(at + ": " + again.error(), again.isOk());
            assertTrue(at, again.value().isSupported(0x21));
            assertEquals(at, LinkState.VEHICLE_CONNECTED, client.state());
            assertTrue(at, client.isVehicleReached());
            assertEquals(at, Arrays.asList("0100", "ATDPN", "0120", "ATH1", "0100", "ATH0", "0902"),
                    adapter.sent().subList(before, adapter.sent().size()));
        }
    }

    @Test
    public void aPollCancelledWhileItDetectsTheVehicleStartsOverWithTheNextPoll() throws Exception {
        expectAdapterInit(t).expect("0100", "UNABLE TO CONNECT\r\r>");
        final List<String> states = new CopyOnWriteArrayList<>();
        linkReporting(states);
        CountDownLatch waiting = new CountDownLatch(1);
        assertEquals(LinkState.NO_VEHICLE_DATA, link.connect(waitingForACancelDuring("0120", waiting),
                LinkOptions.builder().readVinAtInit(false).build(), null).get(WAIT, TimeUnit.SECONDS).state());
        link.sleep().get(WAIT, TimeUnit.SECONDS); // no recheck of its own in between
        t.on("0100", WALKING_0100).on("ATDPN", "A6\r\r>").on("0120", "41 20 80 01 A0 00\r\r>")
                .on("ATH1", "OK\r\r>").on("ATH0", "OK\r\r>");
        PollPlan nothing = PollPlan.builder().build();

        LinkCall<Void> call = link.poll(nothing);
        assertTrue(waiting.await(WAIT, TimeUnit.SECONDS));
        // Queued behind it, so that they run before any recheck.
        LinkCall<Void> asleep = link.sleep();
        assertTrue(call.cancel(true));
        assertCancelled(call);
        asleep.get(WAIT, TimeUnit.SECONDS);

        assertEquals(LinkState.NO_VEHICLE_DATA, link.state());
        assertNull(link.supportedPids());
        assertFalse(states.toString(), states.contains("VEHICLE_CONNECTED"));

        int before = t.sent().size();
        link.poll(nothing).get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.VEHICLE_CONNECTED, link.state());
        assertTrue(link.supportedPids().isSupported(0x21));
        assertEquals(Arrays.asList("0100", "ATDPN", "0120", "ATH1", "0100", "ATH0"), sentSince(before));
    }

    @Test
    public void cancellingTheConnectCallOnTheLinkEndsItLikeADisconnect() throws Exception {
        expectConnection(t);
        final List<String> states = new CopyOnWriteArrayList<>();
        final List<String> own = new CopyOnWriteArrayList<>();
        linkReporting(states);
        CountDownLatch waiting = new CountDownLatch(1);

        LinkCall<InitResult> call = link.connect(() -> waitingForACancelDuring("ATE0", waiting),
                LinkOptions.builder().build(), null, new LinkListener() {
                    @Override
                    public void onStateChanged(LinkState previous, LinkState current) {
                        own.add(current.name());
                    }

                    @Override
                    public void onInitStep(int step, String command, String outcome) {
                    }
                });
        assertTrue(waiting.await(WAIT, TimeUnit.SECONDS));
        assertTrue(call.cancel(true));
        assertCancelled(call);
        // The next call runs once the cancelled one has left the I/O thread.
        ObdResult<List<DecodedValue>> next = link.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS);

        assertEquals(Arrays.asList("ATZ", "ATE0"), t.sent());
        assertTrue("the transport is closed", t.isClosed());
        assertEquals(Arrays.asList("CONNECTING", "ADAPTER_INIT", "DISCONNECTED"), states);
        assertEquals("the connection's own listener hears the end too", states, own);
        assertEquals(LinkState.DISCONNECTED, link.state());
        assertNull(link.adapterInfo());
        assertEquals("as when not connected", ObdError.NOT_SUPPORTED, next.error());
        assertTrue(call.isCancelled());
    }

    @Test
    public void aConnectCallCancelledWhileSearchingLeavesNothingOfTheConnectionOnTheLink() throws Exception {
        expectConnection(t);
        final List<String> states = new CopyOnWriteArrayList<>();
        linkReporting(states);
        CountDownLatch waiting = new CountDownLatch(1);

        LinkCall<InitResult> call = link.connect(waitingForACancelDuring("ATDPN", waiting),
                LinkOptions.builder().build(), null);
        assertTrue(waiting.await(WAIT, TimeUnit.SECONDS));
        assertTrue(call.cancel(true));
        assertCancelled(call);
        link.poll(PollPlan.builder().add(0x0C, 100).build()).get(WAIT, TimeUnit.SECONDS);
        ObdResult<List<DecodedValue>> next = link.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS);

        assertEquals(CONNECT_COMMANDS.subList(0, CONNECT_COMMANDS.indexOf("ATDPN") + 1), t.sent());
        assertTrue("the transport is closed", t.isClosed());
        assertEquals(Arrays.asList("CONNECTING", "ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "DISCONNECTED"), states);
        assertEquals(LinkState.DISCONNECTED, link.state());
        assertNull(link.adapterInfo());
        assertNull(link.protocol());
        assertNull(link.supportedPids());
        assertEquals(ObdError.NOT_SUPPORTED, next.error());

        // The link is free for the next connection.
        ScriptedTransport second = new ScriptedTransport(t.clock());
        expectAdapterInit(second);
        expectCanVehicle(second);
        InitResult r = link.connect(second, LinkOptions.builder().readVinAtInit(false).build(), null)
                .get(WAIT, TimeUnit.SECONDS);
        assertTrue("connected again: " + r.error(), r.vehicleConnected());
        assertEquals(LinkState.VEHICLE_CONNECTED, link.state());
    }
}
