package com.obddroid.link;

import static com.obddroid.link.TestSupport.expectAdapterInit;
import static com.obddroid.link.TestSupport.expectCanVehicle;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.ElmStatus;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.transport.ScriptedTransport.Reply;
import com.obddroid.link.transport.Transport;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The vehicle link (spec 2.2, 5.2, 10, C20): one I/O thread, futures, polling between one-shot
 * requests, cancellation. The I/O thread is real; time is virtual, and the link's idle waits move
 * the virtual clock instead of sleeping. Tests wait on futures and latches only.
 */
public class VehicleLinkTest {

    private static final long WAIT = 5;

    private final ScriptedTransport t = TestSupport.transport();
    private final VirtualClock clock = t.clock();
    private final ValueStore store = new ValueStore(TestSupport.table(), clock);
    private final List<String> states = new CopyOnWriteArrayList<>();
    private final List<String> listenerThreads = new CopyOnWriteArrayList<>();
    private VehicleLink link;

    private VehicleLink link(SupportedPidCache cache) {
        link = new VehicleLink(store, cache, clock, TestSupport.table(), null, (lock, ms) -> clock.advance(ms));
        link.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                states.add(current.name());
                listenerThreads.add(Thread.currentThread().getName());
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        return link;
    }

    @After
    public void shutDown() throws Exception {
        if (link != null) {
            link.shutdown().get(WAIT, TimeUnit.SECONDS);
        }
    }

    private static LinkOptions noVin() {
        return LinkOptions.builder().readVinAtInit(false).build();
    }

    /** Connects on CAN; {@code after} are strict command/reply pairs queued after initialisation. */
    private VehicleLink connected(String... after) throws Exception {
        expectAdapterInit(t);
        expectCanVehicle(t);
        for (int i = 0; i + 1 < after.length; i += 2) {
            t.expect(after[i], after[i + 1]);
        }
        VehicleLink l = link(null);
        InitResult r = l.connect(t, noVin(), null).get(WAIT, TimeUnit.SECONDS);
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        assertEquals(after.length / 2, t.remainingExpectations());
        return l;
    }

    /** Counts values of one PID arriving in the store. */
    private CountDownLatch valuesOf(int pid, int count) {
        final CountDownLatch latch = new CountDownLatch(count);
        store.observe(0x01, pid, new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                latch.countDown();
            }
        });
        return latch;
    }

    @Test
    public void connectRunsInitialisationOnTheIoThread() throws Exception {
        VehicleLink l = connected();
        assertEquals(LinkState.VEHICLE_CONNECTED, l.state());
        assertEquals(Arrays.asList("CONNECTING", "ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED"),
                states);
        for (String name : listenerThreads) {
            assertEquals("obd-link-io", name);
        }
        assertNotNull(l.adapterInfo());
        assertEquals('6', l.protocol().code());
        assertTrue(l.supportedPids().isSupported(0x0C));
    }

    /** The adapter restarts while nothing is polled (spec 9): polling starts on a set-up adapter. */
    @Test
    public void adapterRestartWhileNothingIsPolled() throws Exception {
        VehicleLink l = connected();
        states.clear();
        t.unsolicited("\r\rELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        TestSupport.expectCanVehicleAgain(t);
        t.on("010C", "41 0C 1A F8\r\r>");
        CountDownLatch values = valuesOf(0x0C, 3);
        l.poll(PollPlan.builder().add(0x0C, 100).build()).get(WAIT, TimeUnit.SECONDS);
        assertTrue(values.await(WAIT, TimeUnit.SECONDS));
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
        assertEquals(0, t.remainingExpectations());
        assertEquals(Arrays.asList("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED", "STOPPED"),
                states);
    }

    @Test
    public void failedOpenEndsDisconnected() throws Exception {
        VehicleLink l = link(null);
        InitResult r = l.connect(() -> {
            throw new IOException("no socket");
        }, noVin(), null).get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.DISCONNECTED, r.state());
        assertEquals(ObdError.LINK_LOST, r.error());
        assertEquals(Arrays.asList("CONNECTING", "DISCONNECTED"), states);
    }

    @Test
    public void requestsWithoutAConnectionFailTyped() throws Exception {
        VehicleLink l = link(null);
        assertEquals(ObdError.NOT_SUPPORTED, l.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS).error());
        assertEquals(ElmStatus.LINK_LOST, l.raw("ATRV", 1_000).get(WAIT, TimeUnit.SECONDS).status());
        assertEquals(ClearResult.Outcome.FAILED,
                l.clearDtcs(null).get(WAIT, TimeUnit.SECONDS).outcome());
        try {
            l.submit("x", c -> c.state()).get(WAIT, TimeUnit.SECONDS);
            fail("submit without a connection succeeded");
        } catch (ExecutionException expected) {
            assertTrue(expected.getCause() instanceof IllegalStateException);
        }
        try {
            l.readCurrent(0xF101);
            fail("custom PID accepted for the wire");
        } catch (IllegalArgumentException expected) {
            // spec 6.4
        }
    }

    @Test
    public void oneShotReadGoesToTheStore() throws Exception {
        VehicleLink l = connected("010C", "41 0C 1A F8\r\r>");
        ObdResult<List<DecodedValue>> r = l.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS);
        assertTrue(r.isOk());
        TestSupport.assertNumber("1726.00", store.latest(0x01, 0x0C, "value"));
    }

    @Test
    public void pollingFillsTheStoreAndStopKeepsTheLinkOpen() throws Exception {
        t.on("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        VehicleLink l = connected();
        CountDownLatch rpm = valuesOf(0x0C, 5);
        PollPlan plan = PollPlan.builder().add(0x0C).add(0x0D).build();
        l.poll(plan);
        assertTrue("no polled values", rpm.await(WAIT, TimeUnit.SECONDS));
        assertNotNull(store.latest(0x01, 0x0D, "value"));
        assertEquals(plan, l.pollPlan());

        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.STOPPED, l.state());
        assertFalse(t.isClosed());

        l.poll(plan).get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.VEHICLE_CONNECTED, l.state());
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
    }

    @Test
    public void requestsStillReachTheVehicleAfterPollingStops() throws Exception {
        t.on("010C", "41 0C 1A F8\r\r>");
        VehicleLink l = connected();
        CountDownLatch rpm = valuesOf(0x0C, 1);
        l.poll(PollPlan.builder().add(0x0C).build());
        assertTrue("no polled values", rpm.await(WAIT, TimeUnit.SECONDS));
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.STOPPED, l.state());

        assertTrue(l.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS).isOk());
        assertEquals("a request does not restart polling", LinkState.STOPPED, l.state());
        assertFalse(t.isClosed());
    }

    @Test
    public void reconnectingAfterPollingStoppedStartsClean() throws Exception {
        VehicleLink l = connected();
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
        l.disconnect().get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.DISCONNECTED, l.state());
        states.clear();

        ScriptedTransport t2 = new ScriptedTransport(clock);
        expectAdapterInit(t2);
        expectCanVehicle(t2);
        assertTrue(l.connect(t2, noVin(), null).get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        assertEquals(LinkState.VEHICLE_CONNECTED, l.state());
        assertEquals(Arrays.asList("CONNECTING", "ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED"),
                states);
    }

    /** obd-r5j: car A's readings and poll plan end with its connection. */
    @Test
    public void aDisconnectTakesTheVehiclesValuesAndThePlanWithIt() throws Exception {
        t.on("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        VehicleLink l = connected();
        CountDownLatch rpm = valuesOf(0x0C, 1);
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).build());
        assertTrue("no polled values", rpm.await(WAIT, TimeUnit.SECONDS));
        store.register(ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF101, "value")
                .label("GPS speed").unitMetric("km/h").decimals(1).build());
        store.publish(0x01, 0xF101, "value", 12.0, null);
        List<String> storeAtDisconnected = new CopyOnWriteArrayList<>();
        l.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                if (current == LinkState.DISCONNECTED) {
                    storeAtDisconnected.add(String.valueOf(store.latest(0x01, 0x0C, "value")));
                }
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });

        l.disconnect().get(WAIT, TimeUnit.SECONDS);

        assertNull(store.latest(0x01, 0x0C, "value"));
        assertNull(store.latest(0x01, 0x0D, "value"));
        assertNull(l.pollPlan());
        assertEquals("cleared before the listeners hear of the disconnect", Arrays.asList("null"),
                storeAtDisconnected);
        TestSupport.assertNumber("12.00", store.latest(0x01, 0xF101, "value"));
        assertNotNull("definitions stay", store.definition(0x01, 0xF101, "value"));
    }

    /** obd-r5j: car B is not asked for the PIDs planned for car A, nor shown car A's values. */
    @Test
    public void theNextConnectionHasNeitherTheLastVehiclesValuesNorItsPlan() throws Exception {
        t.on("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        VehicleLink l = connected();
        CountDownLatch rpm = valuesOf(0x0C, 1);
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).build());
        assertTrue("no polled values", rpm.await(WAIT, TimeUnit.SECONDS));

        // No disconnect in between: the new connection replaces the open one.
        ScriptedTransport t2 = new ScriptedTransport(clock);
        expectAdapterInit(t2);
        expectCanVehicle(t2).on("ATI", "ELM327 v1.5\r\r>");
        assertTrue(l.connect(t2, noVin(), null).get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        l.raw("ATI", 1_000).get(WAIT, TimeUnit.SECONDS); // anything polled would have gone out by now

        assertNull(l.pollPlan());
        assertNull(store.latest(0x01, 0x0C, "value"));
        assertNull(store.latest(0x01, 0x0D, "value"));
        for (String sent : t2.sent()) {
            assertFalse("polled on the next vehicle: " + t2.sent(), sent.startsWith("010C"));
        }
    }

    /** obd-r5j: after a drop the last numbers are not current either. */
    @Test
    public void aLostLinkTakesTheVehiclesValuesAndThePlanWithIt() throws Exception {
        expectAdapterInit(t);
        expectCanVehicle(t)
                .expect("010C", "41 0C 1A F8\r\r>")
                .expect("010C", Reply.text("41 0C").thenEndOfStream());
        VehicleLink l = link(null);
        assertTrue(l.connect(t, noVin(), null).get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        CountDownLatch lost = new CountDownLatch(1);
        List<String> storeWhenLost = new CopyOnWriteArrayList<>();
        l.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                if (current == LinkState.LINK_LOST) {
                    storeWhenLost.add(String.valueOf(store.latest(0x01, 0x0C, "value")));
                    lost.countDown();
                }
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        CountDownLatch rpm = valuesOf(0x0C, 1);
        l.poll(PollPlan.builder().add(0x0C).build());
        assertTrue("no polled values", rpm.await(WAIT, TimeUnit.SECONDS));
        assertTrue("the link was not lost", lost.await(WAIT, TimeUnit.SECONDS));
        l.clearFocus().get(WAIT, TimeUnit.SECONDS); // the poll that found the link lost is over

        assertEquals(LinkState.LINK_LOST, l.state());
        assertEquals(Arrays.asList("null"), storeWhenLost);
        assertNull(store.latest(0x01, 0x0C, "value"));
        assertNull(l.pollPlan());
        assertFalse(store.isUnavailable(0x01, 0x0C));
    }

    @Test
    public void oneShotRequestsRunBetweenPolls() throws Exception {
        t.on("010C", "41 0C 1A F8\r\r>").on("ATRV", "12.6V\r\r>");
        VehicleLink l = connected();
        int initCommands = t.sent().size();
        CountDownLatch before = valuesOf(0x0C, 3);
        l.poll(PollPlan.builder().add(0x0C, 100).build());
        assertTrue(before.await(WAIT, TimeUnit.SECONDS));

        ElmReply reply = l.raw("ATRV", 1_000).get(WAIT, TimeUnit.SECONDS);
        assertTrue(reply.isOk());
        assertEquals("12.6V", reply.firstLine());
        CountDownLatch after = valuesOf(0x0C, 3);
        assertTrue("polling did not resume", after.await(WAIT, TimeUnit.SECONDS));
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);

        List<String> sent = t.sent().subList(initCommands, t.sent().size());
        int atrv = sent.indexOf("ATRV");
        assertTrue(atrv > 0);
        assertEquals("010C", sent.get(atrv - 1));
        assertEquals("010C", sent.get(atrv + 1));
    }

    @Test
    public void focusPollsOnlyThatPid() throws Exception {
        t.on("010D", "41 0D 3C\r\r>");
        VehicleLink l = connected();
        int initCommands = t.sent().size();
        CountDownLatch speed = valuesOf(0x0D, 4);
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).add(0x05).build().withFocus(0x0D));
        assertTrue(speed.await(WAIT, TimeUnit.SECONDS));
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
        List<String> sent = new ArrayList<>(t.sent().subList(initCommands, t.sent().size()));
        assertFalse(sent.isEmpty());
        for (String s : sent) {
            assertEquals("010D", s);
        }
    }

    @Test
    public void cancellingAQueuedCallMeansItNeverRuns() throws Exception {
        VehicleLink l = connected();
        int initCommands = t.sent().size();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        LinkCall<String> blocker = l.submit("block", c -> {
            started.countDown();
            try {
                release.await(WAIT, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "done";
        });
        final CountDownLatch cancelledCallback = new CountDownLatch(1);
        LinkCall<ElmReply> queued = l.raw("ATRV", 1_000).whenDone(new LinkCall.Callback<ElmReply>() {
            @Override
            public void onResult(ElmReply value) {
            }

            @Override
            public void onCancelled() {
                cancelledCallback.countDown();
            }
        });
        assertTrue(started.await(WAIT, TimeUnit.SECONDS));
        assertTrue(queued.cancel(false));
        release.countDown();
        assertEquals("done", blocker.get(WAIT, TimeUnit.SECONDS));
        assertTrue(cancelledCallback.await(WAIT, TimeUnit.SECONDS));
        assertTrue(queued.isCancelled());
        assertTrue(queued.isDone());
        try {
            queued.get(WAIT, TimeUnit.SECONDS);
            fail("cancelled call returned a value");
        } catch (CancellationException expected) {
            // ok
        }
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertEquals("nothing sent after init", initCommands, t.sent().size());
        assertFalse(queued.cancel(true));
    }

    @Test
    public void cancellingACallInFlightInterruptsItOnly() throws Exception {
        VehicleLink l = connected();
        final CountDownLatch started = new CountDownLatch(1);
        final List<String> seen = new CopyOnWriteArrayList<>();
        LinkCall<String> inFlight = l.submit("wait", c -> {
            started.countDown();
            try {
                new CountDownLatch(1).await(WAIT, TimeUnit.SECONDS);
                seen.add("not interrupted");
            } catch (InterruptedException e) {
                seen.add("interrupted");
            }
            return "late";
        });
        assertTrue(started.await(WAIT, TimeUnit.SECONDS));
        assertTrue(inFlight.cancel(true));
        try {
            inFlight.get(WAIT, TimeUnit.SECONDS);
            fail("cancelled call returned a value");
        } catch (CancellationException expected) {
            // ok
        }
        Boolean interruptedLater = l.submit("next", c -> Thread.currentThread().isInterrupted())
                .get(WAIT, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("interrupted"), seen);
        assertFalse("interrupt leaked into the next call", interruptedLater);
        assertTrue(inFlight.isCancelled());
    }

    @Test
    public void callbacksReceiveTheResult() throws Exception {
        VehicleLink l = connected("ATRV", "12.6V\r\r>");
        final CountDownLatch release = new CountDownLatch(1);
        l.submit("hold", c -> {
            try {
                release.await(WAIT, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        final CountDownLatch done = new CountDownLatch(1);
        final List<String> got = new CopyOnWriteArrayList<>();
        LinkCall<ElmReply> call = l.raw("ATRV", 1_000).whenDone(value -> {
            got.add(value.firstLine() + " on " + Thread.currentThread().getName());
            done.countDown();
        });
        release.countDown();
        assertTrue(done.await(WAIT, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("12.6V on obd-link-io"), got);

        // Registered after the call is over: runs at once on the registering thread.
        final List<String> late = new CopyOnWriteArrayList<>();
        call.whenDone(value -> late.add(Thread.currentThread().getName()));
        assertEquals(Arrays.asList(Thread.currentThread().getName()), late);
    }

    @Test
    public void disconnectClosesTheTransport() throws Exception {
        VehicleLink l = connected();
        l.disconnect().get(WAIT, TimeUnit.SECONDS);
        assertTrue(t.isClosed());
        assertEquals(LinkState.DISCONNECTED, l.state());
        assertEquals(ObdError.NOT_SUPPORTED, l.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS).error());
    }

    /** The scripted adapter, except that it never answers {@code silentOn}: only an interrupt ends that wait. */
    private Transport silentOn(String silentOn, CountDownLatch waiting) {
        return new Transport() {
            private boolean silent;

            @Override
            public void write(byte[] data) throws IOException {
                silent = new String(data, StandardCharsets.US_ASCII).trim().equals(silentOn);
                t.write(data);
            }

            @Override
            public int read(byte[] buffer, long timeoutMillis) throws IOException {
                if (!silent || timeoutMillis == 0) {
                    return t.read(buffer, timeoutMillis);
                }
                waiting.countDown();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return 0;
            }

            @Override
            public void close() throws IOException {
                t.close();
            }
        };
    }

    /** Collects the states one connection's own listener hears. */
    private static LinkListener recordingTo(List<String> heard) {
        return new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                heard.add(current.name());
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        };
    }

    @Test
    public void disconnectEndsAnInitialisationInProgress() throws Exception {
        expectAdapterInit(t);
        t.expect("0100", "");
        CountDownLatch waiting = new CountDownLatch(1);
        VehicleLink l = link(null);
        LinkCall<InitResult> connect = l.connect(silentOn("0100", waiting), noVin(), null);
        assertTrue(waiting.await(WAIT, TimeUnit.SECONDS));
        int sent = t.sent().size();

        l.disconnect().get(WAIT, TimeUnit.SECONDS);
        InitResult r = connect.get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.DISCONNECTED, r.state());
        assertEquals(ObdError.CANCELLED, r.error());
        assertTrue(t.isClosed());
        assertEquals("nothing sent after the disconnect", sent, t.sent().size());
        assertEquals(Arrays.asList("CONNECTING", "ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "DISCONNECTED"), states);
    }

    @Test
    public void disconnectEndsARequestInFlightOfAnOpenConnection() throws Exception {
        expectAdapterInit(t);
        expectCanVehicle(t);
        t.expect("010C", "");
        CountDownLatch waiting = new CountDownLatch(1);
        VehicleLink l = link(null);
        assertTrue(l.connect(silentOn("010C", waiting), noVin(), null).get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        LinkCall<ObdResult<List<DecodedValue>>> read = l.readCurrent(0x0C);
        assertTrue(waiting.await(WAIT, TimeUnit.SECONDS));
        int sent = t.sent().size();

        l.disconnect().get(WAIT, TimeUnit.SECONDS);
        assertFalse(read.get(WAIT, TimeUnit.SECONDS).isOk());
        assertTrue(t.isClosed());
        assertEquals("nothing sent after the disconnect", sent, t.sent().size());
        assertFalse("not a lost link: " + states, states.contains("LINK_LOST"));
        assertEquals(LinkState.DISCONNECTED, l.state());
    }

    /** An opener that blocks, ignoring interrupts, until it is cancelled; then it hands out {@code late}. */
    private static final class BlockedOpener implements VehicleLink.TransportOpener {
        final CountDownLatch opening = new CountDownLatch(1);
        final CountDownLatch cancelled = new CountDownLatch(1);
        final Transport late;

        BlockedOpener(Transport late) {
            this.late = late;
        }

        @Override
        public Transport open() throws IOException {
            opening.countDown();
            while (cancelled.getCount() > 0) {
                try {
                    cancelled.await();
                } catch (InterruptedException e) {
                    // like a socket connect
                }
            }
            if (late == null) {
                throw new IOException("cancelled");
            }
            return late;
        }

        @Override
        public void cancel() {
            cancelled.countDown();
        }
    }

    @Test
    public void disconnectCancelsATransportBeingOpened() throws Exception {
        BlockedOpener opener = new BlockedOpener(null);
        VehicleLink l = link(null);
        LinkCall<InitResult> connect = l.connect(opener, noVin(), null);
        assertTrue(opener.opening.await(WAIT, TimeUnit.SECONDS));
        l.disconnect().get(WAIT, TimeUnit.SECONDS);
        assertEquals(ObdError.CANCELLED, connect.get(WAIT, TimeUnit.SECONDS).error());
        assertEquals(Arrays.asList("CONNECTING", "DISCONNECTED"), states);
    }

    @Test
    public void aTransportThatOpensAfterTheDisconnectIsClosedUnused() throws Exception {
        BlockedOpener opener = new BlockedOpener(t);
        VehicleLink l = link(null);
        l.connect(opener, noVin(), null);
        assertTrue(opener.opening.await(WAIT, TimeUnit.SECONDS));
        l.disconnect().get(WAIT, TimeUnit.SECONDS);
        assertTrue(t.isClosed());
        assertTrue("sent: " + t.sent(), t.sent().isEmpty());
        assertEquals(Arrays.asList("CONNECTING", "DISCONNECTED"), states);
    }

    @Test
    public void connectingAgainEndsTheFirstAndEachHearsOnlyItsOwn() throws Exception {
        BlockedOpener first = new BlockedOpener(null);
        BlockedOpener neverOpened = new BlockedOpener(null);
        List<String> firstHeard = new CopyOnWriteArrayList<>();
        List<String> secondHeard = new CopyOnWriteArrayList<>();
        expectAdapterInit(t);
        expectCanVehicle(t);
        VehicleLink l = link(null);
        l.connect(first, noVin(), null, recordingTo(firstHeard));
        assertTrue(first.opening.await(WAIT, TimeUnit.SECONDS));
        // The one in between is ended while still queued or opening; the last one wins either way.
        l.connect(neverOpened, noVin(), null);
        assertTrue(l.connect(() -> t, noVin(), null, recordingTo(secondHeard))
                .get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        assertEquals(Arrays.asList("CONNECTING"), firstHeard);
        assertEquals(Arrays.asList("CONNECTING", "ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED"),
                secondHeard);
        assertFalse("interrupt leaked into the new connection",
                l.submit("next", c -> Thread.currentThread().isInterrupted()).get(WAIT, TimeUnit.SECONDS));
    }

    @Test
    public void suspendedPidIsResumedByTheUser() throws Exception {
        t.on("010A", "41 0A 64\r\r>"); // after the strict steps run out
        VehicleLink l = connected("010A", "NO DATA\r\r>", "010A", "NO DATA\r\r>", "010A", "NO DATA\r\r>",
                "0100", "41 00 BE 3E B8 10\r\r>", "010A", "41 0A 64\r\r>");
        final CountDownLatch unavailable = new CountDownLatch(1);
        store.observe(0x01, 0x0A, new ValueStore.Observer() {
            @Override
            public void onUnavailable(int service, int pid) {
                unavailable.countDown();
            }
        });
        l.poll(PollPlan.builder().add(0x0A, 50).build());
        assertTrue(unavailable.await(WAIT, TimeUnit.SECONDS));
        // Nothing is left to poll: the link idles until the user re-enables the PID.
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertEquals(1, t.remainingExpectations());
        assertEquals("other PIDs answer: only this one is unavailable", LinkState.VEHICLE_CONNECTED, l.state());

        CountDownLatch value = valuesOf(0x0A, 1);
        l.resume(0x0A);
        assertTrue(value.await(WAIT, TimeUnit.SECONDS));
        assertFalse(store.isUnavailable(0x01, 0x0A));
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
    }

    /** Answers {@code reply} to every listed command from now on. */
    private void answer(String reply, String... commands) {
        for (String command : commands) {
            t.on(command, reply + "\r\r>");
        }
    }

    /** Released when the link enters {@code state}. */
    private CountDownLatch reaches(LinkState state) {
        final CountDownLatch latch = new CountDownLatch(1);
        link.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                if (current == state) {
                    latch.countDown();
                }
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        return latch;
    }

    /** The vehicle answers again, on the I/O thread so that no request is in flight. */
    private LinkCall<Void> ignitionOn(VehicleLink l) {
        return l.submit("ignition on", c -> {
            answer("41 00 BE 3E B8 10", "0100");
            answer("41 0C 1A F8", "010C");
            answer("41 0D 3C", "010D");
            return null;
        });
    }

    /** Polls 0C and 0D with the ignition off until the link has noticed; the link is then asleep. */
    private VehicleLink silentVehicle() throws Exception {
        VehicleLink l = connected();
        answer("NO DATA", "0100", "010C0D", "010C", "010D");
        CountDownLatch silent = new CountDownLatch(1);
        // Asleep from the moment it notices, or the virtual clock would run through the re-checks.
        l.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                if (current == LinkState.NO_VEHICLE_DATA && silent.getCount() > 0) {
                    l.sleep();
                    silent.countDown();
                }
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).build());
        assertTrue(silent.await(WAIT, TimeUnit.SECONDS));
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertEquals("stopping does not make it look connected", LinkState.NO_VEHICLE_DATA, l.state());
        assertTrue(store.isUnavailable(0x01, 0x0C));
        assertTrue(store.isUnavailable(0x01, 0x0D));
        return l;
    }

    @Test
    public void pollingAgainResumesEveryPidOfASilentVehicle() throws Exception {
        VehicleLink l = silentVehicle();
        ignitionOn(l).get(WAIT, TimeUnit.SECONDS);
        CountDownLatch rpm = valuesOf(0x0C, 2);
        CountDownLatch speed = valuesOf(0x0D, 2);
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).build()).get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.VEHICLE_CONNECTED, l.state());
        assertTrue(rpm.await(WAIT, TimeUnit.SECONDS));
        assertTrue(speed.await(WAIT, TimeUnit.SECONDS));
        assertFalse(store.isUnavailable(0x01, 0x0C));
        assertFalse(store.isUnavailable(0x01, 0x0D));
    }

    @Test
    public void pollingAgainWithTheIgnitionStillOffStaysNoVehicleData() throws Exception {
        VehicleLink l = silentVehicle();
        states.clear();
        l.poll(PollPlan.builder().add(0x0C).build()).get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.NO_VEHICLE_DATA, l.state());
        assertTrue("states: " + states, states.isEmpty());
    }

    @Test
    public void pollingAgainResumesAPidOfAVehicleThatAnswers() throws Exception {
        VehicleLink l = connected("010A", "NO DATA\r\r>", "010A", "NO DATA\r\r>", "010A", "NO DATA\r\r>",
                "0100", "41 00 BE 3E B8 10\r\r>");
        answer("41 0A 64", "010A");
        CountDownLatch unavailable = new CountDownLatch(1);
        store.observe(0x01, 0x0A, new ValueStore.Observer() {
            @Override
            public void onUnavailable(int service, int pid) {
                unavailable.countDown();
            }
        });
        PollPlan plan = PollPlan.builder().add(0x0A).build();
        l.poll(plan);
        assertTrue(unavailable.await(WAIT, TimeUnit.SECONDS));
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
        CountDownLatch value = valuesOf(0x0A, 1);
        l.poll(plan);
        assertTrue(value.await(WAIT, TimeUnit.SECONDS));
    }

    @Test
    public void aSilentVehicleIsAskedAgainAndPollingRecovers() throws Exception {
        VehicleLink l = connected();
        answer("NO DATA", "0100", "010C0D", "010C", "010D");
        CountDownLatch silent = reaches(LinkState.NO_VEHICLE_DATA);
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).build());
        assertTrue(silent.await(WAIT, TimeUnit.SECONDS));
        CountDownLatch back = reaches(LinkState.VEHICLE_CONNECTED);
        CountDownLatch rpm = valuesOf(0x0C, 1);
        CountDownLatch speed = valuesOf(0x0D, 1);
        ignitionOn(l);
        assertTrue(back.await(WAIT, TimeUnit.SECONDS));
        assertTrue(rpm.await(WAIT, TimeUnit.SECONDS));
        assertTrue(speed.await(WAIT, TimeUnit.SECONDS));
    }

    /** obd-9ni8: the supply dips while the engine is cranked, so the check of the vehicle ends in a reset. */
    @Test
    public void anAdapterResetDuringTheCheckOfTheVehicleResumesThePids() throws Exception {
        VehicleLink l = connected("010C", "NO DATA\r\r>", "010C", "NO DATA\r\r>", "010C", "NO DATA\r\r>",
                "0100", "\r\rELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        TestSupport.expectCanVehicleAgain(t);
        answer("41 0C 1A F8", "010C");
        states.clear();
        CountDownLatch rpm = valuesOf(0x0C, 3);
        l.poll(PollPlan.builder().add(0x0C, 100).build());
        assertTrue("no polled values", rpm.await(WAIT, TimeUnit.SECONDS));
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertFalse(store.isUnavailable(0x01, 0x0C));
        assertEquals(0, t.remainingExpectations());
        assertEquals(Arrays.asList("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED"), states);
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
    }

    /** Waits until nothing is left to poll: PID 0A was marked unavailable and the check after it is over. */
    private void awaitUnavailable(VehicleLink l, CountDownLatch unavailable) throws Exception {
        assertTrue(unavailable.await(WAIT, TimeUnit.SECONDS));
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertTrue(store.isUnavailable(0x01, 0x0A));
        assertEquals(LinkState.VEHICLE_CONNECTED, l.state());
    }

    /** Released when PID 0A has become unavailable {@code times} times. */
    private CountDownLatch unavailable(int times) {
        CountDownLatch latch = new CountDownLatch(times);
        store.observe(0x01, 0x0A, new ValueStore.Observer() {
            @Override
            public void onUnavailable(int service, int pid) {
                latch.countDown();
            }
        });
        return latch;
    }

    /** A PID the vehicle does not have is tried again after a reset, and only once. */
    @Test
    public void anAdapterResetResumesAPidOnlyOnce() throws Exception {
        VehicleLink l = connected("010A", "NO DATA\r\r>", "010A", "NO DATA\r\r>", "010A", "NO DATA\r\r>",
                "0100", "\r\rELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        TestSupport.expectCanVehicleAgain(t);
        answer("NO DATA", "010A");
        answer("41 00 BE 3E B8 10", "0100");
        CountDownLatch twice = unavailable(2);
        l.poll(PollPlan.builder().add(0x0A).build());
        awaitUnavailable(l, twice);
        assertEquals(0, t.remainingExpectations());
        assertEquals(6, Collections.frequency(t.sent(), "010A"));
    }

    /** The setting's own new initialisation, caused by a refused PID, must not start that PID again. */
    @Test
    public void aResetOnErrorsDoesNotResumeThePids() throws Exception {
        expectAdapterInit(t);
        expectCanVehicle(t);
        VehicleLink l = link(null);
        LinkOptions options = LinkOptions.builder().readVinAtInit(false).dataDisableMax(2).resetOnErrorCount(3).build();
        assertTrue(l.connect(t, options, null).get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        answer("7F 01 12", "010A");
        answer("41 00 BE 3E B8 10", "0100");
        CountDownLatch once = unavailable(1);
        states.clear();
        // 0A is refused twice and suspended; the third refusal, of 0C, initialises the adapter again.
        l.poll(PollPlan.builder().focus(0x0A).build());
        awaitUnavailable(l, once);
        l.submit("script", c -> {
            t.expect("010C", "7F 01 12\r\r>");
            expectAdapterInit(t, "ATAT1", "AT@1", null);
            return TestSupport.expectCanVehicleAgain(t);
        }).get(WAIT, TimeUnit.SECONDS);
        assertEquals(ObdError.NEGATIVE_RESPONSE, l.readCurrent(0x0C).get(WAIT, TimeUnit.SECONDS).error());
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertEquals(0, t.remainingExpectations());
        assertEquals(Arrays.asList("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED"), states);
        assertTrue(store.isUnavailable(0x01, 0x0A));
        assertEquals(2, Collections.frequency(t.sent(), "010A"));
    }

    @Test
    public void aSilentVehicleIsAskedLessAndLessOften() throws Exception {
        final List<Long> waits = new CopyOnWriteArrayList<>();
        final CountDownLatch enough = new CountDownLatch(7);
        final AtomicBoolean silent = new AtomicBoolean();
        link = new VehicleLink(store, null, clock, TestSupport.table(), null, (lock, ms) -> {
            if (silent.get() && enough.getCount() > 0) {
                waits.add(ms);
                enough.countDown();
            }
            clock.advance(ms);
        });
        link.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                silent.set(current == LinkState.NO_VEHICLE_DATA);
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        expectAdapterInit(t);
        expectCanVehicle(t);
        assertTrue(link.connect(t, noVin(), null).get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        answer("NO DATA", "0100", "010C");
        link.poll(PollPlan.builder().add(0x0C).build());
        assertTrue(enough.await(WAIT, TimeUnit.SECONDS));
        assertEquals(Arrays.asList(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 60_000L), waits);
    }

    /** Connects with the ignition off: the adapter answers, no vehicle does. */
    private VehicleLink connectedWithTheIgnitionOff() throws Exception {
        expectAdapterInit(t);
        answer("SEARCHING...\rUNABLE TO CONNECT", "0100");
        VehicleLink l = link == null ? link(null) : link;
        InitResult r = l.connect(t, noVin(), null).get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.NO_VEHICLE_DATA, r.state());
        assertNull(l.protocol());
        assertNull(l.supportedPids());
        return l;
    }

    /** As above, and asleep before the first recheck, so that only the test's own calls send anything. */
    private VehicleLink asleepWithTheIgnitionOff() throws Exception {
        VehicleLink l = link(null);
        l.addListener(new LinkListener() {
            private boolean slept;

            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                if (current == LinkState.NO_VEHICLE_DATA && !slept) {
                    slept = true;
                    l.sleep(); // queued, so it runs before the I/O thread looks for a recheck
                }
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        connectedWithTheIgnitionOff();
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        return l;
    }

    /** The ignition goes on for a vehicle never reached: a full detection, then PIDs 0C and 0D. */
    private void firstIgnitionOn(VehicleLink l) throws Exception {
        l.submit("ignition on", c -> {
            expectCanVehicle(t);
            answer("41 0C 1A F8", "010C");
            answer("41 0D 3C", "010D");
            answer("41 0C 1A F8 0D 3C", "010C0D");
            return null;
        }).get(WAIT, TimeUnit.SECONDS);
    }

    private void assertFullyDetected(VehicleLink l) {
        assertEquals(LinkState.VEHICLE_CONNECTED, l.state());
        assertEquals("the whole detection ran", 0, t.remainingExpectations());
        assertEquals('6', l.protocol().code());
        assertTrue(l.supportedPids().isSupported(0x0C));
        assertTrue("ECUs: " + l.supportedPids().ecus(), l.supportedPids().ecus().contains(0x7E8));
    }

    @Test
    public void pollingDetectsAVehicleThatWasNeverReached() throws Exception {
        VehicleLink l = asleepWithTheIgnitionOff();
        firstIgnitionOn(l);
        CountDownLatch rpm = valuesOf(0x0C, 1);
        l.poll(PollPlan.builder().add(0x0C).build()).get(WAIT, TimeUnit.SECONDS);
        assertFullyDetected(l);
        assertTrue(rpm.await(WAIT, TimeUnit.SECONDS));
    }

    /** obd-77w: live data starts with a discovery, which used to stand in for the detection. */
    @Test
    public void aDiscoveryDetectsAVehicleThatWasNeverReached() throws Exception {
        VehicleLink l = asleepWithTheIgnitionOff();
        firstIgnitionOn(l);
        assertTrue(l.discoverSupported(0x01).get(WAIT, TimeUnit.SECONDS).value().isSupported(0x0C));
        assertFullyDetected(l);

        CountDownLatch speed = valuesOf(0x0D, 1);
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).build());
        assertTrue(speed.await(WAIT, TimeUnit.SECONDS));
        l.stopPolling().get(WAIT, TimeUnit.SECONDS);
        assertTrue("PIDs share requests on CAN: " + t.sent(), t.sent().contains("010C0D"));
        t.on("ATSH7E0", "OK\r\r>").on("ATCRA7E8", "OK\r\r>");
        assertTrue(l.selectEcu(0x7E8).get(WAIT, TimeUnit.SECONDS).isOk());
    }

    @Test
    public void aDiscoveryOfAnotherServiceDetectsTheVehicleFirst() throws Exception {
        VehicleLink l = asleepWithTheIgnitionOff();
        firstIgnitionOn(l);
        l.submit("script", c -> t.expect("0900", "49 00 54 00 00 00\r\r>")).get(WAIT, TimeUnit.SECONDS);
        assertTrue(l.discoverSupported(0x09).get(WAIT, TimeUnit.SECONDS).value().isSupported(0x02));
        assertFullyDetected(l);
    }

    @Test
    public void aDiscoveryWithTheIgnitionStillOffSaysWhy() throws Exception {
        VehicleLink l = asleepWithTheIgnitionOff();
        assertEquals(ObdError.NO_VEHICLE_BUS, l.discoverSupported(0x01).get(WAIT, TimeUnit.SECONDS).error());
        assertEquals(LinkState.NO_VEHICLE_DATA, l.state());
        assertNull(l.supportedPids());
    }

    /** obd-77w: nothing was sent again until the user did something. */
    @Test
    public void aVehicleThatWasNeverReachedIsDetectedWhenTheIgnitionGoesOn() throws Exception {
        VehicleLink l = connectedWithTheIgnitionOff();
        CountDownLatch back = reaches(LinkState.VEHICLE_CONNECTED);
        firstIgnitionOn(l);
        assertTrue(back.await(WAIT, TimeUnit.SECONDS));
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertFullyDetected(l);
        assertEquals("the rechecks do not show as searches", Arrays.asList("CONNECTING", "ADAPTER_INIT",
                "ADAPTER_READY", "SEARCHING", "NO_VEHICLE_DATA", "VEHICLE_CONNECTED"), states);
    }

    @Test
    public void aPlanSetWithTheIgnitionOffIsPolledOnceItGoesOn() throws Exception {
        VehicleLink l = connectedWithTheIgnitionOff();
        l.discoverSupported(0x01).get(WAIT, TimeUnit.SECONDS);
        l.poll(PollPlan.builder().add(0x0C).add(0x0D).build()).get(WAIT, TimeUnit.SECONDS);
        assertEquals(LinkState.NO_VEHICLE_DATA, l.state());
        CountDownLatch rpm = valuesOf(0x0C, 1);
        CountDownLatch speed = valuesOf(0x0D, 1);
        firstIgnitionOn(l);
        assertTrue(rpm.await(WAIT, TimeUnit.SECONDS));
        assertTrue(speed.await(WAIT, TimeUnit.SECONDS));
        assertFullyDetected(l);
    }

    @Test
    public void aSleepingLinkDoesNotLookForAVehicleItNeverReached() throws Exception {
        VehicleLink l = asleepWithTheIgnitionOff();
        int sent = t.sent().size();
        clock.advance(10 * VehicleLink.RECHECK_MAX_MILLIS);
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        l.submit("sync", c -> null).get(WAIT, TimeUnit.SECONDS);
        assertEquals(sent, t.sent().size());
    }

    /** One {@code 0100} per recheck, at the interval of a vehicle that fell silent, each search 6 s long. */
    @Test
    public void aVehicleThatWasNeverReachedIsAskedLessAndLessOften() throws Exception {
        final List<Long> waits = new CopyOnWriteArrayList<>();
        final CountDownLatch enough = new CountDownLatch(7);
        final List<Integer> asked = new CopyOnWriteArrayList<>();
        link = new VehicleLink(store, null, clock, TestSupport.table(), null, (lock, ms) -> {
            if (enough.getCount() > 0) {
                waits.add(ms);
                asked.add(Collections.frequency(t.sent(), "0100"));
                enough.countDown();
            }
            clock.advance(ms);
        });
        expectAdapterInit(t);
        for (int i = 0; i < 7; i++) {
            t.expect("0100", Reply.text("SEARCHING...\r").then(6_000, "UNABLE TO CONNECT\r\r>"));
        }
        answer("UNABLE TO CONNECT", "0100");
        link.connect(t, noVin(), null).get(WAIT, TimeUnit.SECONDS);
        assertTrue(enough.await(WAIT, TimeUnit.SECONDS));
        assertEquals(Arrays.asList(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 60_000L), waits);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7), asked);
    }

    @Test
    public void reconnectingUsesTheSupportedPidCache() throws Exception {
        SupportedPidCache cache = new SupportedPidCache(SupportedPidCache.memoryStorage(), new VirtualClock());
        VehicleLink l = link(cache);
        expectAdapterInit(t)
                .expect("0100", "SEARCHING...\r41 00 BE 3E B8 11\r\r>")
                .expect("ATDPN", "A6\r\r>")
                .expect("0120", "41 20 80 01 A0 01\r\r>")
                .expect("0140", "41 40 00 00 00 00\r\r>")
                .expect("ATH1", "OK\r\r>").expect("0100", "7E8 06 41 00 BE 3E B8 11\r\r>").expect("ATH0", "OK\r\r>");
        assertTrue(l.connect(t, noVin(), "tcp:192.168.0.10:35000").get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        int[] first = l.supportedPids().all();

        ScriptedTransport t2 = new ScriptedTransport(clock);
        expectAdapterInit(t2)
                .expect("0100", "41 00 BE 3E B8 11\r\r>")
                .expect("ATDPN", "A6\r\r>")
                .expect("ATH1", "OK\r\r>").expect("0100", "7E8 06 41 00 BE 3E B8 11\r\r>").expect("ATH0", "OK\r\r>");
        assertTrue(l.connect(t2, noVin(), "tcp:192.168.0.10:35000").get(WAIT, TimeUnit.SECONDS).vehicleConnected());
        assertTrue("the first connection is closed", t.isClosed());
        assertEquals(0, t2.remainingExpectations());
        assertArrayEquals(first, l.supportedPids().all());
    }

    @Test
    public void shutdownEndsTheLink() throws Exception {
        VehicleLink l = connected();
        l.shutdown().get(WAIT, TimeUnit.SECONDS);
        link = null;
        assertTrue(t.isClosed());
        try {
            l.raw("ATRV", 1_000);
            fail("call accepted after shutdown");
        } catch (IllegalStateException expected) {
            // ok
        }
    }
}
