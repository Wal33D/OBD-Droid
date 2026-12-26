package com.obddroid.connection;

import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.custompid.CustomPidRequest;
import com.obddroid.custompid.PidFormulaParser;
import com.obddroid.link.Clock;
import com.obddroid.link.LinkCall;
import com.obddroid.link.LinkState;
import com.obddroid.link.ObdClient;
import com.obddroid.link.VehicleLink;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.FrameAssembler;
import com.obddroid.link.elm.Hex;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.logging.Logger;

/**
 * Reads the user's custom values (custom PIDs) on the new engine while live data is polled
 * (docs/protocol-spec.md C19 and 6.4). The engine never sends a custom value itself, so this
 * sends the request the user typed, evaluates the user's formula on the data bytes of the
 * answer and publishes the result in the value store under the value's reserved PID.
 *
 * <ul>
 *   <li><b>Period:</b> each value is read every {@link ValueDefinition#pollPeriodMillis()}
 *       (one second if not set); the one that has been due longest goes first.</li>
 *   <li><b>One at a time:</b> one request is under way at most, and the next one waits as long
 *       as the last one took, so the standard PIDs keep at least half of the link's time.</li>
 *   <li><b>Only read requests:</b> services 01, 02, 09, 21 and 22. Anything else (04 would
 *       clear the fault codes at every period) and a reserved PID number are never sent.</li>
 *   <li><b>Failures:</b> after {@code data_disable_max} answers in a row without a usable value
 *       the value is left alone and marked unavailable (spec 5.2), until live data is started
 *       again or the vehicle comes back.</li>
 *   <li><b>No result:</b> a formula may have no result for the bytes of one answer (A/B while B
 *       is 0). The value is then marked unavailable until a reading gives a number, but the
 *       vehicle did answer: it is no failure, and the value is read on.</li>
 *   <li><b>All left alone:</b> if no standard PID is polled either, nothing would notice that the
 *       ignition is off, so the vehicle itself is asked, once. If it is silent the engine looks
 *       for it from then on, and reading starts again when it is back.</li>
 *   <li><b>Bus not reached:</b> UNABLE TO CONNECT, BUS INIT ERROR and CAN ERROR say nothing about
 *       the value, so it is not left alone for them. After {@code data_disable_max} of them in a
 *       row, over all values, the vehicle is asked in the same way, and again after each further
 *       one: the engine takes a single CAN ERROR for no proof of a silent vehicle.</li>
 *   <li><b>No vehicle:</b> nothing is sent unless the vehicle is connected; reading picks up
 *       again when the engine reports it connected.</li>
 * </ul>
 */
final class CustomValuePoller {

    private static final Logger log = Logger.getLogger("CustomValuePoller");

    /** Time allowed for the adapter to answer one request. */
    private static final long TIMEOUT_MILLIS = 2_000L;

    private enum Kind {
        /** The formula gave a number. */
        VALUE,
        /** The vehicle answered, but the formula has no result for these bytes. */
        NO_VALUE,
        /** The vehicle answered nothing usable: counts towards leaving the value alone. */
        FAILED,
        /** The adapter could not reach the vehicle bus: is the vehicle still there? */
        NO_BUS,
        /** The adapter or the bus was in trouble: try again at the next period. */
        RETRY,
        /** No vehicle to ask: wait for the engine to report one. */
        NOT_CONNECTED
    }

    private static final class Outcome {
        static final Outcome NO_VALUE = new Outcome(Kind.NO_VALUE, Double.NaN);
        static final Outcome FAILED = new Outcome(Kind.FAILED, Double.NaN);
        static final Outcome NO_BUS = new Outcome(Kind.NO_BUS, Double.NaN);
        static final Outcome RETRY = new Outcome(Kind.RETRY, Double.NaN);
        static final Outcome NOT_CONNECTED = new Outcome(Kind.NOT_CONNECTED, Double.NaN);

        final Kind kind;
        final double value;

        Outcome(Kind kind, double value) {
            this.kind = kind;
            this.value = value;
        }
    }

    /** One custom value and where its reading stands. Guarded by {@link #lock}. */
    private static final class Entry {
        final ValueDefinition definition;
        final String request;
        final int[] requestBytes;
        final long periodMillis;
        long dueAt;
        int failures;
        boolean suspended;

        Entry(ValueDefinition definition, String request, long now) {
            this.definition = definition;
            this.request = request;
            this.requestBytes = Hex.parseBytes(request);
            this.periodMillis = definition.pollPeriodMillis() > 0
                    ? definition.pollPeriodMillis() : PollPlan.DEFAULT_PERIOD_MILLIS;
            this.dueAt = now;
        }
    }

    private final VehicleLink link;
    private final ValueStore store;
    private final Clock clock;
    private final IntSupplier failuresAllowed;

    private final Object lock = new Object();
    private List<Entry> entries = Collections.emptyList();
    /** Live data is on. */
    private boolean wanted;
    /** A read is scheduled or under way. */
    private boolean busy;
    private boolean closed;
    /** The next request starts no earlier, so that the standard PIDs get their turns. */
    private long notBefore;
    /** Requests in a row, of any value, that could not reach the vehicle bus. */
    private int noBusInARow;
    private ScheduledExecutorService timer;

    /**
     * @param failuresAllowed setting {@code data_disable_max}: failures in a row before a value
     *     is left alone
     */
    CustomValuePoller(VehicleLink link, ValueStore store, Clock clock, IntSupplier failuresAllowed) {
        this.link = link;
        this.store = store;
        this.clock = clock;
        this.failuresAllowed = failuresAllowed;
        this.notBefore = clock.nowMillis();
    }

    /**
     * Replaces the values to read. The caller has registered these same definition objects in the
     * store: an answer is published only while the store holds the definition it was read for.
     */
    void setValues(List<CustomValue> values) {
        long now = clock.nowMillis();
        List<Entry> next = new ArrayList<>(values.size());
        for (CustomValue v : values) {
            try {
                next.add(new Entry(v.definition(), wireRequest(v.request()), now));
            } catch (IllegalArgumentException e) {
                log.warning("custom value " + v.definition().mnemonic() + " is not read: " + e.getMessage());
            }
        }
        List<Entry> old;
        synchronized (lock) {
            old = entries;
            entries = Collections.unmodifiableList(next);
        }
        clearUnavailable(old);
        kick();
    }

    /** Live data started polling: a user action, so values left alone get a new chance (spec 5.2). */
    void start() {
        synchronized (lock) {
            wanted = true;
        }
        restart();
    }

    /** Live data stopped. A request on the wire finishes; nothing more is sent. */
    void stop() {
        synchronized (lock) {
            wanted = false;
        }
    }

    /** The engine reports a vehicle (again): every value gets a new chance. */
    void vehicleConnected() {
        restart();
    }

    /** Ends the reading for good. */
    void close() {
        ScheduledExecutorService t;
        synchronized (lock) {
            wanted = false;
            closed = true;
            t = timer;
            timer = null;
        }
        if (t != null) {
            t.shutdownNow();
        }
    }

    // ---- the request and the answer ------------------------------------------------------------

    /**
     * The request to send for what the user typed: hex digits, upper case, no spaces. The rule is
     * {@link CustomPidRequest#wireRequest}, which the custom PID editor applies as well.
     *
     * @throws IllegalArgumentException with the reason, if the request must not be sent
     */
    static String wireRequest(String typed) {
        return CustomPidRequest.wireRequest(typed);
    }

    /**
     * The data bytes (A, B, C, ...) of the first positive answer to the request: a message that
     * starts with the request's service + 0x40 and repeats the rest of the request [J1979,
     * ISO 14229-1], with at least one byte after that. Null if there is none.
     */
    static int[] dataBytes(int[] request, List<EcuMessage> messages) {
        for (EcuMessage m : messages) {
            if (m.isMalformed() || m.length() <= request.length || m.byteAt(0) != request[0] + 0x40) {
                continue;
            }
            boolean echoed = true;
            for (int i = 1; i < request.length && echoed; i++) {
                echoed = m.byteAt(i) == request[i];
            }
            if (echoed) {
                return Hex.slice(m.payload(), request.length, m.length());
            }
        }
        return null;
    }

    /** Asks the vehicle for one value. Runs on the engine's I/O thread. */
    private Outcome read(ObdClient client, Entry entry) {
        try {
            LinkState state = client.state();
            if (state != LinkState.VEHICLE_CONNECTED && state != LinkState.ECU_SELECTED) {
                return Outcome.NOT_CONNECTED;
            }
            ElmReply reply = client.raw(entry.request, TIMEOUT_MILLIS);
            switch (reply.status()) {
                case OK:
                    break;
                case NO_DATA:
                case UNKNOWN_COMMAND:
                    return Outcome.FAILED;
                case UNABLE_TO_CONNECT:
                case BUS_INIT_ERROR:
                case CAN_ERROR:
                    return Outcome.NO_BUS;
                default:
                    return Outcome.RETRY;
            }
            int[] data = dataBytes(entry.requestBytes,
                    FrameAssembler.assemble(reply.lines(), false, client.protocol()));
            if (data == null) {
                return Outcome.FAILED; // a negative response, or not an answer to this request
            }
            return new Outcome(Kind.VALUE, PidFormulaParser.evaluate(entry.definition.formula(), data));
        } catch (PidFormulaParser.NoValueException e) {
            log.fine("custom value " + entry.definition.mnemonic() + " has no value now: " + e.getMessage());
            return Outcome.NO_VALUE;
        } catch (PidFormulaParser.FormulaException | RuntimeException e) {
            log.fine("custom value " + entry.definition.mnemonic() + " not read: " + e);
            return Outcome.FAILED;
        }
    }

    /**
     * Every value was just left alone, or the vehicle bus is not reached any more: does the vehicle
     * still answer? With standard PIDs on the wire the engine finds that out itself. A silent
     * vehicle moves the engine to {@link LinkState#NO_VEHICLE_DATA}, where it asks again until the
     * vehicle is back and {@link #vehicleConnected} gives the values a new chance. One that answers
     * changes nothing.
     */
    private void askVehicle() {
        try {
            link.submit("custom values: vehicle check", client -> {
                LinkState state = client.state();
                if ((state == LinkState.VEHICLE_CONNECTED || state == LinkState.ECU_SELECTED)
                        && !pollsStandardPids(client)) {
                    client.checkVehicle();
                }
                return null;
            });
        } catch (IllegalStateException e) {
            log.fine("vehicle not asked: " + e.getMessage()); // the link is shut down
        }
    }

    /** Whether the engine still requests a PID of its plan, that is, one it has not suspended. */
    private boolean pollsStandardPids(ObdClient client) {
        PollPlan plan = link.pollPlan();
        if (plan == null) {
            return false;
        }
        for (int pid : plan.periods().keySet()) {
            if (!client.isSuspended(pid)) {
                return true;
            }
        }
        return plan.hasFocus() && !client.isSuspended(plan.focusPid());
    }

    // ---- scheduling ----------------------------------------------------------------------------

    private void restart() {
        List<Entry> current;
        synchronized (lock) {
            current = entries;
        }
        clearUnavailable(current);
        kick();
    }

    /** Forgets the failures of these values and takes back their unavailable marks. */
    private void clearUnavailable(List<Entry> list) {
        List<Entry> marked = new ArrayList<>();
        synchronized (lock) {
            noBusInARow = 0;
            for (Entry e : list) {
                e.failures = 0;
                if (e.suspended) {
                    e.suspended = false;
                    marked.add(e);
                }
            }
        }
        for (Entry e : marked) {
            store.clearUnavailable(e.definition.service(), e.definition.pid());
        }
    }

    /** Starts reading unless it is going on already or there is nothing to read. */
    private void kick() {
        synchronized (lock) {
            if (!wanted || busy || closed || entries.isEmpty()) {
                return;
            }
            busy = true;
        }
        schedule(0);
    }

    private void schedule(long delayMillis) {
        try {
            ScheduledExecutorService t;
            synchronized (lock) {
                if (closed) {
                    busy = false;
                    return;
                }
                if (timer == null) {
                    timer = Executors.newSingleThreadScheduledExecutor(r -> {
                        Thread thread = new Thread(r, "custom-values");
                        thread.setDaemon(true);
                        return thread;
                    });
                }
                t = timer;
            }
            t.schedule(this::tick, delayMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            synchronized (lock) {
                busy = false; // closed meanwhile
            }
        }
    }

    /** Sends the request of the value that has been due longest, or waits until one is due. */
    private void tick() {
        Entry due = null;
        long wait = 0;
        synchronized (lock) {
            Entry first = null;
            for (Entry e : entries) {
                if (!e.suspended && (first == null || e.dueAt < first.dueAt)) {
                    first = e;
                }
            }
            if (!wanted || closed || first == null) {
                busy = false;
                return;
            }
            wait = Math.max(first.dueAt, notBefore) - clock.nowMillis();
            if (wait <= 0) {
                due = first;
            }
        }
        if (due == null) {
            schedule(wait);
            return;
        }
        final Entry entry = due;
        final long started = clock.nowMillis();
        LinkCall<Outcome> call;
        try {
            call = link.submit("custom value", client -> read(client, entry));
        } catch (IllegalStateException e) {
            finished(entry, started, Outcome.NOT_CONNECTED); // the link is shut down
            return;
        }
        call.whenDone(new LinkCall.Callback<Outcome>() {
            @Override
            public void onResult(Outcome outcome) {
                finished(entry, started, outcome);
            }

            @Override
            public void onFailure(Throwable error) {
                finished(entry, started, Outcome.NOT_CONNECTED); // no adapter connection
            }

            @Override
            public void onCancelled() {
                finished(entry, started, Outcome.NOT_CONNECTED);
            }
        });
    }

    private void finished(Entry entry, long started, Outcome outcome) {
        boolean publish = false;
        boolean unavailable = false;
        boolean leftAlone = false;
        boolean ask = false;
        synchronized (lock) {
            if (outcome.kind == Kind.NOT_CONNECTED) {
                busy = false; // vehicleConnected() starts it again
                return;
            }
            long now = clock.nowMillis();
            notBefore = now + (now - started);
            entry.dueAt = now + entry.periodMillis;
            boolean current = entries.contains(entry); // else replaced while the request was under way
            if (outcome.kind == Kind.NO_BUS) {
                ask = ++noBusInARow >= failuresAllowed.getAsInt() && current && wanted && !closed;
            } else if (outcome.kind != Kind.RETRY) {
                noBusInARow = 0;
            }
            if (outcome.kind == Kind.VALUE) {
                entry.failures = 0;
                publish = current;
            } else if (outcome.kind == Kind.NO_VALUE) {
                entry.failures = 0;
                unavailable = current;
            } else if (outcome.kind == Kind.FAILED && ++entry.failures >= failuresAllowed.getAsInt()) {
                entry.suspended = true;
                unavailable = current;
                leftAlone = true;
                ask = current && wanted && !closed && allSuspended();
            }
        }
        ValueDefinition d = entry.definition;
        if ((publish || unavailable) && store.definition(d.service(), d.pid(), d.field()) != d) {
            // The definitions are replaced in the store first and here after that (setValues): an
            // answer that comes in between belongs to the old one and is not one of the new one's.
            log.fine("custom value " + d.mnemonic() + " was replaced while it was read");
        } else if (publish) {
            try {
                store.publish(d.service(), d.pid(), d.field(), outcome.value, null);
            } catch (IllegalArgumentException e) {
                log.fine("custom value " + d.mnemonic() + " is no longer registered");
            }
        } else if (unavailable) {
            if (leftAlone) {
                log.info("custom value " + d.mnemonic() + " gets no usable answer: not read any more");
            }
            store.markUnavailable(d.service(), d.pid());
        }
        if (ask) {
            askVehicle();
        }
        tick();
    }

    /** Called with {@link #lock} held. */
    private boolean allSuspended() {
        for (Entry e : entries) {
            if (!e.suspended) {
                return false;
            }
        }
        return true;
    }
}
