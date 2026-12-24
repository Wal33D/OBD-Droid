package com.obddroid.link.poll;

import com.obddroid.link.Clock;
import com.obddroid.link.LinkLogger;
import com.obddroid.link.ObdClient;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Polls Service 01 PIDs over an {@link ObdClient} into a {@link ValueStore} (spec 5.2, C6).
 *
 * <ul>
 *   <li><b>Order:</b> the PID that has been due longest goes first; after a read a PID is due
 *       again one period later. PIDs therefore take turns, and a PID with half the period gets
 *       about twice the turns (weighted round robin).</li>
 *   <li><b>Batching:</b> on CAN up to six due PIDs go in one request until an ECU refuses a
 *       multi-PID request ({@link ObdClient#multiPidAccepted}); otherwise one PID per request.
 *       A PID whose data length the PID table does not know never shares a request
 *       ({@link ObdClient#canBatch}): it is polled alone when its turn comes.</li>
 *   <li><b>Focus:</b> with a focus PID in the plan, only that PID is polled.</li>
 *   <li><b>Suspension:</b> PIDs the client suspended after {@code data_disable_max} failures
 *       are skipped and marked unavailable in the store.</li>
 *   <li><b>Slowing:</b> after {@code BUFFER FULL} every period is doubled.</li>
 *   <li><b>Never sent:</b> PIDs outside 00–FF (custom and sensor values, spec 6.4).</li>
 * </ul>
 *
 * <p>Not thread-safe: the link's I/O thread calls {@link #runOnce} between one-shot requests,
 * which is how those pre-empt polling without interrupting a request in flight.
 */
public final class Poller {

    /** {@link #runOnce} result: nothing can be polled (no plan, or every PID suspended). */
    public static final long IDLE = -1L;
    /** {@link #runOnce} result: one request was made. */
    public static final long RAN = 0L;

    private final ObdClient client;
    private final ValueStore store;
    private final Clock clock;
    private final LinkLogger log;
    private PollPlan plan;
    private final Map<Integer, Long> nextDue = new HashMap<>();
    private final Set<Integer> reportedUnavailable = new HashSet<>();
    private final Set<Integer> reportedNeverSent = new HashSet<>();

    public Poller(ObdClient client, ValueStore store, Clock clock, LinkLogger log) {
        this.client = client;
        this.store = store;
        this.clock = clock;
        this.log = log == null ? LinkLogger.NONE : log;
    }

    /** Sets the plan (null stops polling). PIDs new to the plan are due at once. */
    public void setPlan(PollPlan plan) {
        this.plan = plan;
        if (plan == null) {
            nextDue.clear();
            return;
        }
        nextDue.keySet().retainAll(plan.periods().keySet());
        if (plan.hasFocus() && !plan.periods().containsKey(plan.focusPid())) {
            nextDue.remove(plan.focusPid());
        }
    }

    public PollPlan plan() {
        return plan;
    }

    /** Forgets what is known about a PID, after the user re-enabled it (spec 5.2). */
    public void forget(int pid) {
        reportedUnavailable.remove(pid);
        nextDue.remove(pid);
    }

    /**
     * Makes at most one request.
     *
     * @return {@link #RAN} after a request; the milliseconds until the next PID is due; or
     *     {@link #IDLE} when there is nothing to poll
     */
    public long runOnce() {
        if (plan == null) {
            return IDLE;
        }
        List<Integer> eligible = eligible();
        if (eligible.isEmpty()) {
            return IDLE;
        }
        long now = clock.nowMillis();
        List<Integer> due = new ArrayList<>();
        long earliest = Long.MAX_VALUE;
        for (int pid : eligible) {
            Long at = nextDue.get(pid);
            long t = at == null ? Long.MIN_VALUE : at;
            if (t <= now) {
                due.add(pid);
            } else {
                earliest = Math.min(earliest, t);
            }
        }
        if (due.isEmpty()) {
            return Math.max(1L, earliest - now);
        }
        // Longest due first; the sort is stable, so ties keep plan order.
        java.util.Collections.sort(due, (a, b) -> Long.compare(dueTime(a), dueTime(b)));
        List<Integer> batch = nextBatch(due, batchSize());
        int[] pids = new int[batch.size()];
        for (int i = 0; i < pids.length; i++) {
            pids[i] = batch.get(i);
        }
        ObdResult<List<DecodedValue>> r = client.readCurrent(pids);
        if (r.isOk()) {
            store.putAll(r.value());
        }
        long factor = client.isPollingSlowed() ? 2L : 1L;
        for (int pid : pids) {
            nextDue.put(pid, now + period(pid) * factor);
            if (client.isSuspended(pid) && reportedUnavailable.add(pid)) {
                store.markUnavailable(0x01, pid);
            }
        }
        return RAN;
    }

    /**
     * The PIDs of the next request, from the due PIDs in turn order. The PID that has waited
     * longest always goes. Others join it only if both it and they can share a request; a PID
     * that cannot is left for its own request and stays first in line.
     */
    private List<Integer> nextBatch(List<Integer> due, int batchSize) {
        List<Integer> batch = new ArrayList<>();
        batch.add(due.get(0));
        if (batchSize > 1 && client.canBatch(due.get(0))) {
            for (int i = 1; i < due.size() && batch.size() < batchSize; i++) {
                if (client.canBatch(due.get(i))) {
                    batch.add(due.get(i));
                }
            }
        }
        return batch;
    }

    private long dueTime(int pid) {
        Long at = nextDue.get(pid);
        return at == null ? Long.MIN_VALUE : at;
    }

    private List<Integer> eligible() {
        List<Integer> out = new ArrayList<>();
        Iterable<Integer> candidates = plan.hasFocus()
                ? java.util.Collections.singletonList(plan.focusPid()) : plan.periods().keySet();
        for (int pid : candidates) {
            if (pid < 0 || pid > 0xFF) {
                if (reportedNeverSent.add(pid)) {
                    log.debug(String.format(java.util.Locale.ROOT,
                            "PID %X is not a Service 01 PID (custom or sensor value): never polled", pid));
                }
                continue;
            }
            if (client.isSuspended(pid)) {
                if (reportedUnavailable.add(pid)) {
                    store.markUnavailable(0x01, pid);
                }
                continue;
            }
            out.add(pid);
        }
        return out;
    }

    private long period(int pid) {
        if (plan.hasFocus()) {
            return plan.focusPeriodMillis();
        }
        Long p = plan.periods().get(pid);
        return p == null ? PollPlan.defaultPeriod(pid) : p;
    }

    private int batchSize() {
        ElmProtocol protocol = client.protocol();
        boolean can = protocol != null && protocol.isCan();
        return can && !Boolean.FALSE.equals(client.multiPidAccepted()) ? ObdClient.MAX_PIDS_PER_REQUEST : 1;
    }
}
