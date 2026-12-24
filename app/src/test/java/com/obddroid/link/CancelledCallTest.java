package com.obddroid.link;

import static com.obddroid.link.TestSupport.expectAdapterInit;
import static com.obddroid.link.TestSupport.expectCanVehicle;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.ElmSession;
import com.obddroid.link.elm.ElmStatus;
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
        return new Transport() {
            private boolean armed;

            @Override
            public void write(byte[] data) throws IOException {
                if (new String(data, StandardCharsets.US_ASCII).trim().equals(command)) {
                    armed = true;
                }
                t.write(data);
            }

            @Override
            public int read(byte[] buffer, long timeoutMillis) throws IOException {
                if (armed && timeoutMillis > 0) {
                    armed = false;
                    Thread.currentThread().interrupt();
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
        ObdClient client = connected(cancelledDuring("ATH1"));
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
                if (new String(data, StandardCharsets.US_ASCII).trim().equals(command)) {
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
}
