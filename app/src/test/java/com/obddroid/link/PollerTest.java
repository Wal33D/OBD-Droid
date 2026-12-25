package com.obddroid.link;

import static com.obddroid.link.TestSupport.client;
import static com.obddroid.link.TestSupport.connectedCan;
import static com.obddroid.link.TestSupport.expectAdapterInit;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.link.poll.Poller;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Polling order, batching, focus, suspension and slowing (spec 5.2), without threads. */
public class PollerTest {

    private final ScriptedTransport t = TestSupport.transport();
    private final VirtualClock clock = t.clock();
    private final ValueStore store = new ValueStore(TestSupport.table(), clock);

    /** A client on ISO 9141-2 (K-line): no multi-PID requests. */
    private ObdClient connectedKLine(LinkOptions options) {
        expectAdapterInit(t)
                .expect("0100", "SEARCHING...\r41 00 BE 3E B8 10\r\r>")
                .expect("ATDPN", "A3\r\r>")
                .expect("ATH1", "OK\r\r>").expect("0100", "48 6B 10 41 00 BE 3E B8 10 C8\r\r>").expect("ATH0", "OK\r\r>");
        ObdClient c = client(t, options);
        assertTrue(c.initialize().vehicleConnected());
        assertEquals(0, t.remainingExpectations());
        return c;
    }

    private List<String> sentAfterInit(int from) {
        List<String> all = t.sent();
        return new ArrayList<>(all.subList(from, all.size()));
    }

    @Test
    public void noPlanIsIdle() {
        Poller p = new Poller(connectedCan(t), store, clock, null);
        assertEquals(Poller.IDLE, p.runOnce());
    }

    @Test
    public void canBatchesDuePidsInPlanOrderAndStoresValues() {
        ObdClient c = connectedCan(t);
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x0C).add(0x0D).build());
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>");

        assertEquals(Poller.RAN, p.runOnce());

        assertEquals(0, t.remainingExpectations());
        TestSupport.assertNumber("1726.00", store.latest(0x01, 0x0C, "value"));
        TestSupport.assertNumber("60", store.latest(0x01, 0x0D, "value"));
        // Both fast PIDs are due again 200 ms later.
        assertEquals(PollPlan.FAST_PERIOD_MILLIS, p.runOnce());
    }

    @Test
    public void refusedMultiPidMeansSinglePidRequests() {
        ObdClient c = connectedCan(t);
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x0C).add(0x0D).build());
        t.expect("010C0D", "NO DATA\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>")
                .expect("010D", "41 0D 3C\r\r>");
        p.runOnce();
        assertEquals(Boolean.FALSE, c.multiPidAccepted());

        clock.advance(PollPlan.FAST_PERIOD_MILLIS);
        t.expect("010C", "41 0C 1A F8\r\r>");
        assertEquals(Poller.RAN, p.runOnce());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void pidOfUnknownLengthIsPolledAloneAndBatchingStaysOn() {
        // obd-cj3: the vehicle supports 0C, 0D, 64 and 66; the PID table lists neither 64 nor 66.
        ObdClient c = connectedCan(t);
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x0C).add(0x0D).add(0x64).add(0x66).build());
        int start = t.sent().size();
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>")
                .expect("0164", "41 64 7D 7E 7F 80 81\r\r>")
                .expect("0166", "41 66 01 0A 0B 0C 0D\r\r>");

        // One request per turn: the two known PIDs together, then each unknown PID alone.
        assertEquals(Poller.RAN, p.runOnce());
        assertEquals(java.util.Arrays.asList("010C0D"), sentAfterInit(start));
        assertEquals(Poller.RAN, p.runOnce());
        assertEquals(Poller.RAN, p.runOnce());
        assertEquals(java.util.Arrays.asList("010C0D", "0164", "0166"), sentAfterInit(start));

        assertEquals(Boolean.TRUE, c.multiPidAccepted());
        TestSupport.assertNumber("1726.00", store.latest(0x01, 0x0C, "value"));
        TestSupport.assertNumber("60", store.latest(0x01, 0x0D, "value"));
        assertArrayEquals(new int[] {0x7D, 0x7E, 0x7F, 0x80, 0x81},
                store.latest(0x01, 0x64, DecodedValue.RAW_FIELD).raw());
        assertArrayEquals(new int[] {0x01, 0x0A, 0x0B, 0x0C, 0x0D},
                store.latest(0x01, 0x66, DecodedValue.RAW_FIELD).raw());

        // The fast PIDs are due again and still share one request.
        clock.advance(PollPlan.FAST_PERIOD_MILLIS);
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        assertEquals(Poller.RAN, p.runOnce());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void pidOfUnknownLengthFirstInLineGoesBeforeTheSharedRequest() {
        ObdClient c = connectedCan(t);
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x64).add(0x0C).add(0x66).add(0x0D).build());
        int start = t.sent().size();
        t.expect("0164", "41 64 7D 7E 7F 80 81\r\r>")
                .expect("010C0D", "41 0C 1A F8 0D 3C\r\r>")
                .expect("0166", "41 66 01 0A 0B 0C 0D\r\r>");

        for (int i = 0; i < 3; i++) {
            assertEquals(Poller.RAN, p.runOnce());
        }

        assertEquals(java.util.Arrays.asList("0164", "010C0D", "0166"), sentAfterInit(start));
        assertEquals(Boolean.TRUE, c.multiPidAccepted());
    }

    @Test
    public void weightedRoundRobinOnKLine() {
        ObdClient c = connectedKLine(LinkOptions.builder().readVinAtInit(false).build());
        int start = t.sent().size();
        t.on("010C", "41 0C 1A F8\r\r>").on("0105", "41 05 7B\r\r>").on("010F", "41 0F 44\r\r>");
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x0C).add(0x05).add(0x0F).build()); // 200, 1000, 1000 ms

        int requests = 0;
        while (clock.nowMillis() < 2_000) {
            long r = p.runOnce();
            if (r > 0) {
                clock.advance(r);
            } else {
                requests++;
                clock.advance(10); // each request takes 10 ms
            }
        }
        List<String> sent = sentAfterInit(start);
        assertEquals(requests, sent.size());
        // First round in plan order, one PID per request.
        assertEquals("010C", sent.get(0));
        assertEquals("0105", sent.get(1));
        assertEquals("010F", sent.get(2));
        int rpm = 0;
        int other = 0;
        for (String s : sent) {
            if (s.equals("010C")) {
                rpm++;
            } else {
                other++;
            }
        }
        // 2 s at 200 ms vs 2 × 2 s at 1 s.
        assertTrue("rpm " + rpm, rpm >= 9 && rpm <= 11);
        assertTrue("others " + other, other >= 4 && other <= 6);
    }

    @Test
    public void overloadedPidsTakeTurns() {
        ObdClient c = connectedKLine(LinkOptions.builder().readVinAtInit(false).build());
        int start = t.sent().size();
        t.on("0105", "41 05 7B\r\r>").on("010F", "41 0F 44\r\r>").on("0110", "41 10 01 F4\r\r>");
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x05, 10).add(0x0F, 10).add(0x10, 10).build());
        for (int i = 0; i < 9; i++) {
            assertEquals(Poller.RAN, p.runOnce());
            clock.advance(50); // slower than every period
        }
        List<String> sent = sentAfterInit(start);
        for (int i = 0; i < 9; i += 3) {
            assertEquals("0105", sent.get(i));
            assertEquals("010F", sent.get(i + 1));
            assertEquals("0110", sent.get(i + 2));
        }
    }

    @Test
    public void focusPollsOnePidBackToBack() {
        ObdClient c = connectedCan(t);
        int start = t.sent().size();
        t.on("010D", "41 0D 3C\r\r>");
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x0C).add(0x0D).add(0x05).build().withFocus(0x0D));
        for (int i = 0; i < 3; i++) {
            assertEquals(Poller.RAN, p.runOnce());
        }
        assertEquals(java.util.Arrays.asList("010D", "010D", "010D"), sentAfterInit(start));
    }

    @Test
    public void suspendedPidIsSkippedAndMarkedUnavailable() {
        ObdClient c = connectedKLine(LinkOptions.builder().readVinAtInit(false).dataDisableMax(2).build());
        Poller p = new Poller(c, store, clock, null);
        final List<Integer> unavailable = new ArrayList<>();
        store.observe(0x01, ValueStore.ANY, new ValueStore.Observer() {
            @Override
            public void onUnavailable(int service, int pid) {
                unavailable.add(pid);
            }
        });
        p.setPlan(PollPlan.builder().add(0x0A, 100).build());
        t.expect("010A", "NO DATA\r\r>");
        p.runOnce();
        clock.advance(100);
        t.expect("010A", "NO DATA\r\r>");
        p.runOnce();

        assertTrue(c.isSuspended(0x0A));
        assertTrue(store.isUnavailable(0x01, 0x0A));
        assertEquals(java.util.Collections.singletonList(0x0A), unavailable);
        clock.advance(100);
        assertEquals(Poller.IDLE, p.runOnce()); // nothing left to poll, nothing sent
        assertEquals(0, t.remainingExpectations());

        // A user action re-enables it.
        c.resume(0x0A);
        p.forget(0x0A);
        store.clearUnavailable(0x01, 0x0A);
        t.expect("010A", "41 0A 64\r\r>");
        assertEquals(Poller.RAN, p.runOnce());
        assertFalse(store.isUnavailable(0x01, 0x0A));
        assertNotNull(store.get(ValueKey.of(0x01, 0x0A, "value")));
    }

    @Test
    public void bufferFullDoublesPeriods() {
        ObdClient c = connectedKLine(LinkOptions.builder().readVinAtInit(false).build());
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x05, 500).build());
        t.expect("0105", "BUFFER FULL\r\r>");
        p.runOnce();
        assertTrue(c.isPollingSlowed());
        assertEquals(1_000, p.runOnce());
    }

    @Test
    public void customAndSensorPidsAreNeverSent() {
        ObdClient c = connectedCan(t);
        int start = t.sent().size();
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0xF101).add(0x0105).build());
        assertEquals(Poller.IDLE, p.runOnce());
        assertTrue(sentAfterInit(start).isEmpty());

        p.setPlan(PollPlan.builder().add(0xF101).add(0x05).build());
        t.expect("0105", "41 05 7B\r\r>");
        assertEquals(Poller.RAN, p.runOnce());
        assertEquals(java.util.Collections.singletonList("0105"), sentAfterInit(start));
    }

    @Test
    public void planChangeKeepsDueTimesOfRemainingPids() {
        ObdClient c = connectedKLine(LinkOptions.builder().readVinAtInit(false).build());
        Poller p = new Poller(c, store, clock, null);
        t.on("0105", "41 05 7B\r\r>").on("010F", "41 0F 44\r\r>");
        p.setPlan(PollPlan.builder().add(0x05).build());
        p.runOnce();
        clock.advance(300);
        p.setPlan(PollPlan.builder().add(0x05).add(0x0F).build());
        int before = t.sent().size();
        assertEquals(Poller.RAN, p.runOnce()); // 0F is new: due at once
        assertEquals("010F", t.sent().get(before));
        assertEquals(700, p.runOnce()); // 05 still due 1 s after its last read
    }

    @Test
    public void storeHoldsValuesPerEcu() {
        ObdClient c = connectedCan(t);
        Poller p = new Poller(c, store, clock, null);
        p.setPlan(PollPlan.builder().add(0x0C).build());
        t.expect("010C", "41 0C 1A F8\r\r>");
        p.runOnce();
        List<DecodedValue> v = store.values(0x01, 0x0C);
        assertEquals(1, v.size());
        assertEquals(0, store.timestamp(ValueKey.of(v.get(0))) - clock.nowMillis());
    }
}
