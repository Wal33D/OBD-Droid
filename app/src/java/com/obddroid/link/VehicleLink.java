package com.obddroid.link;

import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.ElmStatus;
import com.obddroid.link.elm.RawLineListener;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.link.poll.Poller;
import com.obddroid.link.transport.Transport;
import com.obddroid.link.value.ValueStore;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The app's long-lived connection to a vehicle (spec 2.2): one I/O thread running an
 * {@link ObdClient}, with one request in flight at a time (spec 12, C20).
 *
 * <ul>
 *   <li>Every request returns a {@link LinkCall} at once (a future with callbacks); nothing
 *       blocks the caller. Calls run in the order they were made.</li>
 *   <li>Between calls the I/O thread polls the {@link PollPlan} into the {@link ValueStore}
 *       (spec 5.2). A call made while polling runs after the poll request in flight, before the
 *       next one: one-shot requests pre-empt polling but never interrupt a request.</li>
 *   <li>{@link #state()} is the client's link state (spec 10), plus {@link LinkState#CONNECTING}
 *       while the transport opens and {@link LinkState#STOPPED} after {@link #stopPolling()}.</li>
 *   <li>A connection that ends (a disconnect, a lost link, another connection opening) takes
 *       its vehicle's values out of the store and its poll plan with it: the next connection
 *       starts with neither, since it may be to another vehicle.</li>
 *   <li>When every polled PID is suspended the link asks whether the vehicle answers at all; if
 *       not, the state is {@link LinkState#NO_VEHICLE_DATA}. It then asks again now and then, less
 *       and less often; once the vehicle answers, the state and polling recover. The same goes for
 *       a connection that found no vehicle to begin with (ignition off): each attempt is then a
 *       full detection.</li>
 * </ul>
 *
 * <p>Listeners and callbacks run on the I/O thread; UI code must post to the main thread.
 */
public final class VehicleLink {

    /** Opens a transport. Runs on the I/O thread, so it may block (Bluetooth, TCP connect). */
    public interface TransportOpener {
        Transport open() throws IOException;

        /**
         * Gives up an {@link #open} in progress, or not started yet, because the connection is no
         * longer wanted: open() should then throw soon. Called from any thread, also when nothing is
         * opening. The I/O thread is interrupted as well, so only an open() that ignores interrupts
         * (a socket connect) needs this.
         */
        default void cancel() {
        }
    }

    /** Work on the client, run on the I/O thread. */
    public interface Task<T> {
        T run(ObdClient client);
    }

    /** One {@link #connect} call, until the next connect or disconnect ends it. */
    private static final class Connection {
        final TransportOpener opener;
        final LinkListener listener;
        /** Set by the thread that ends it; from then on nothing is sent and no event is reported. */
        volatile boolean ended;

        Connection(TransportOpener opener, LinkListener listener) {
            this.opener = opener;
            this.listener = listener;
        }

        /** The transport, failing as soon as the connection has ended; the I/O thread closes it. */
        Transport gate(Transport transport) {
            return new Transport() {
                @Override
                public void write(byte[] data) throws IOException {
                    checkOpen();
                    transport.write(data);
                }

                @Override
                public int read(byte[] buffer, long timeoutMillis) throws IOException {
                    checkOpen();
                    int n = transport.read(buffer, timeoutMillis);
                    checkOpen();
                    return n;
                }

                @Override
                public void close() throws IOException {
                    transport.close();
                }
            };
        }

        private void checkOpen() throws IOException {
            if (ended) {
                throw new IOException("disconnected by the app");
            }
        }
    }

    /** How the I/O thread waits for the next due poll; tests replace it to move a virtual clock. */
    interface Idler {
        void idle(Object lock, long millis) throws InterruptedException;
    }

    private static final Idler WAIT = (lock, millis) -> lock.wait(millis);

    /** First wait before asking a silent vehicle again; it doubles up to {@link #RECHECK_MAX_MILLIS}. */
    static final long RECHECK_FIRST_MILLIS = 5_000L;
    static final long RECHECK_MAX_MILLIS = 60_000L;

    private final ValueStore store;
    private final SupportedPidCache cache;
    private final Clock clock;
    private final PidTable table;
    private final LinkLogger log;
    private final Idler idler;
    private final List<LinkListener> listeners = new CopyOnWriteArrayList<>();
    private final List<RawLineListener> rawListeners = new CopyOnWriteArrayList<>();

    private final Object lock = new Object();
    private final ArrayDeque<LinkCall<?>> queue = new ArrayDeque<>();
    private boolean shutdown;
    /** The connection asked for last, or null after a disconnect. Guarded by {@link #lock}. */
    private Connection latest;
    private final Thread worker;

    // Owned by the I/O thread.
    private Connection connection;
    private ObdClient client;
    private Poller poller;
    private PollPlan plan;
    private boolean pollingStopped;
    private boolean pollIdle;
    private boolean asleep;
    /** The vehicle fell silent, or was never reached, and has not been connected since. */
    private boolean silent;
    /** {@link ObdClient#adapterRestarts} when the vehicle was last seen connected. */
    private int restartsSeen;
    private long recheckDelay;
    private long recheckAt;
    private LinkState clientState = LinkState.DISCONNECTED;

    // Snapshots for any thread.
    private volatile LinkState state = LinkState.DISCONNECTED;
    private volatile AdapterInfo adapterInfo;
    private volatile ElmProtocol protocol;
    private volatile SupportedPids supportedPids;
    private volatile PollPlan currentPlan;

    private final LinkListener clientListener = new LinkListener() {
        @Override
        public void onStateChanged(LinkState previous, LinkState current) {
            if (connection.ended) {
                return; // the call that ended it reports DISCONNECTED
            }
            clientState = current;
            if (current == LinkState.NO_VEHICLE_DATA) {
                if (!silent) { // a detection that failed again does not make the rechecks more frequent
                    silent = true;
                    recheckDelay = RECHECK_FIRST_MILLIS;
                    recheckAt = clock.nowMillis() + recheckDelay;
                }
            } else if (silent && isVehicleConnected()) {
                silent = false;
                resumePlannedPids(); // they were suspended because the vehicle was silent
                pollingStopped = false; // report that the vehicle is back, polled or not
            } else if (isVehicleConnected() && client.adapterRestarts() != restartsSeen) {
                resumePlannedPids(); // what reset the adapter may have kept the vehicle from answering
            } else if (current == LinkState.LINK_LOST || current == LinkState.DISCONNECTED) {
                forgetVehicle(); // before the listeners hear of it
            }
            if (isVehicleConnected()) {
                restartsSeen = client.adapterRestarts(); // one reset resumes the PIDs once
                snapshot(); // a listener may ask for the supported PIDs at once
            }
            publishState();
        }

        @Override
        public void onInitStep(int step, String command, String outcome) {
            if (connection.ended) {
                return;
            }
            for (LinkListener l : listeners) {
                l.onInitStep(step, command, outcome);
            }
            if (connection.listener != null) {
                connection.listener.onInitStep(step, command, outcome);
            }
        }
    };

    private final RawLineListener rawForwarder = (command, line) -> {
        for (RawLineListener l : rawListeners) {
            l.onLine(command, line);
        }
    };

    /**
     * @param store where polled and one-shot Service 01 values go; it outlives connections, a
     *     vehicle's values in it do not
     * @param cache supported-PID cache (spec 5.1), or null for none
     */
    public VehicleLink(ValueStore store, SupportedPidCache cache, Clock clock, PidTable table, LinkLogger log) {
        this(store, cache, clock, table, log, WAIT);
    }

    /** With the system clock, the shipped PID table and no logging. */
    public VehicleLink(ValueStore store, SupportedPidCache cache) {
        this(store, cache, Clock.SYSTEM, PidTable.standard(), LinkLogger.NONE);
    }

    VehicleLink(ValueStore store, SupportedPidCache cache, Clock clock, PidTable table, LinkLogger log, Idler idler) {
        this.store = store;
        this.cache = cache;
        this.clock = clock;
        this.table = table;
        this.log = log == null ? LinkLogger.NONE : log;
        this.idler = idler;
        this.worker = new Thread(this::loop, "obd-link-io");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    // ---- observation -------------------------------------------------------------------------

    public void addListener(LinkListener listener) {
        listeners.add(listener);
    }

    public void removeListener(LinkListener listener) {
        listeners.remove(listener);
    }

    /** Adapter lines before header stripping (spec C13, C14), for this and later connections. */
    public void addRawListener(RawLineListener listener) {
        rawListeners.add(listener);
    }

    public void removeRawListener(RawLineListener listener) {
        rawListeners.remove(listener);
    }

    public LinkState state() {
        return state;
    }

    /** What initialisation learned about the adapter, or null. */
    public AdapterInfo adapterInfo() {
        return adapterInfo;
    }

    /** The detected vehicle protocol, or null. */
    public ElmProtocol protocol() {
        return protocol;
    }

    /**
     * Service 01 supported PIDs from the last discovery and the known ECU addresses, or null (C5).
     * Set before {@link LinkState#VEHICLE_CONNECTED} is reported.
     */
    public SupportedPids supportedPids() {
        return supportedPids;
    }

    public ValueStore valueStore() {
        return store;
    }

    /** The plan being polled, or null. */
    public PollPlan pollPlan() {
        return currentPlan;
    }

    // ---- connection --------------------------------------------------------------------------

    /**
     * Opens the transport and runs initialisation (spec 4.2) on the I/O thread. A connection
     * already open or opening is ended first, as by {@link #disconnect()}. Nothing carries over
     * from it: not an earlier {@link #stopPolling()} (the new connection reports the vehicle's own
     * state), not the poll plan, not the vehicle's values in the store.
     *
     * <p>Cancelling the returned call while it runs, with {@code mayInterruptIfRunning}, gives the
     * connection up as {@link #disconnect()} does: whichever step it has reached, nothing more is
     * sent, the transport is closed and the next state is {@link LinkState#DISCONNECTED}.
     *
     * @param adapterId names the adapter for the supported-PID cache when the vehicle has no VIN
     *     (Bluetooth address, host and port); null uses the adapter's identity line
     */
    public LinkCall<InitResult> connect(TransportOpener opener, LinkOptions options, String adapterId) {
        return connect(opener, options, adapterId, null);
    }

    /**
     * As above, with a listener for this connection's events only, called after the others. It hears
     * nothing of the connections before, and nothing once a disconnect() or another connect() ended
     * this one, except an event already being delivered at that moment.
     */
    public LinkCall<InitResult> connect(TransportOpener opener, LinkOptions options, String adapterId,
            LinkListener own) {
        Connection wanted = new Connection(opener, own);
        return replaceConnection("connect", wanted, () -> {
            closeClient();
            forgetVehicle();
            setLinkState(LinkState.DISCONNECTED);
            if (wanted.ended) {
                return endedResult();
            }
            pollingStopped = false;
            asleep = false;
            connection = wanted;
            setLinkState(LinkState.CONNECTING);
            Transport transport;
            try {
                transport = opener.open();
            } catch (IOException | RuntimeException e) {
                if (wanted.ended) {
                    return endedResult();
                }
                log.debug("opening the transport failed: " + e);
                setLinkState(LinkState.DISCONNECTED);
                return new InitResult(LinkState.DISCONNECTED, ObdError.LINK_LOST, null, null, null);
            }
            ObdClient c = new ObdClient(wanted.gate(transport), clock, options, table, log);
            c.addListener(clientListener);
            c.addRawListener(rawForwarder);
            if (cache != null) {
                c.useSupportedPidCache(cache, adapterId);
            }
            client = c;
            poller = new Poller(c, store, clock, log);
            poller.setPlan(plan);
            pollIdle = false;
            restartsSeen = 0;
            InitResult r = c.initialize();
            if (wanted.ended) {
                return endedResult();
            }
            if (r.state() == LinkState.DISCONNECTED && r.error() == ObdError.CANCELLED) {
                // This call was cancelled while it ran: the client has closed the transport, and
                // the link lets go of the connection as after disconnect().
                forgetVehicle();
                setLinkState(LinkState.DISCONNECTED); // while the connection's own listener still hears it
                closeClient();
                return r;
            }
            snapshot();
            return r;
        });
    }

    /** The outcome of a connection that was ended before its initialisation was over. */
    private static InitResult endedResult() {
        return new InitResult(LinkState.DISCONNECTED, ObdError.CANCELLED, null, null, null);
    }

    /** Opens an already constructed transport. */
    public LinkCall<InitResult> connect(Transport transport, LinkOptions options, String adapterId) {
        return connect(() -> transport, options, adapterId);
    }

    /**
     * Stops polling and closes the transport. The poll plan and the vehicle's values in the store
     * go with the connection; phone sensor values and every definition stay.
     *
     * <p>A connection being opened or initialised, or a request in flight, is given up at once:
     * nothing more is sent, its result is an error, and the next state is
     * {@link LinkState#DISCONNECTED}.
     */
    public LinkCall<Void> disconnect() {
        return replaceConnection("disconnect", null, () -> {
            closeClient();
            forgetVehicle();
            setLinkState(LinkState.DISCONNECTED);
            return null;
        });
    }

    /** Disconnects and ends the I/O thread. The link cannot be used afterwards. */
    public LinkCall<Void> shutdown() {
        LinkCall<Void> call = disconnect();
        synchronized (lock) {
            shutdown = true;
            lock.notifyAll();
        }
        return call;
    }

    // ---- polling (spec 5.2, C6) --------------------------------------------------------------

    /**
     * Polls this plan from now on, replacing any other; leaves {@link LinkState#STOPPED}. This is a
     * user action (spec 5.2): it re-enables the plan's suspended PIDs, and in
     * {@link LinkState#NO_VEHICLE_DATA} it tries the vehicle again.
     */
    public LinkCall<Void> poll(PollPlan newPlan) {
        return enqueue("poll", () -> {
            setPlan(newPlan);
            resumePlannedPids();
            pollingStopped = false;
            asleep = false;
            if (client != null && clientState == LinkState.NO_VEHICLE_DATA) {
                if (client.isVehicleReached()) {
                    client.checkVehicle();
                } else {
                    client.connectVehicle(); // never reached since connecting: detect it first
                }
                snapshot();
            }
            publishState();
            return null;
        });
    }

    /** Stops polling; the link stays open ({@link LinkState#STOPPED}). */
    public LinkCall<Void> stopPolling() {
        return enqueue("stop polling", () -> {
            setPlan(null);
            pollingStopped = true;
            publishState();
            return null;
        });
    }

    /** {@link #stopPolling()}, and a silent vehicle is not asked again until the next poll or connection. */
    public LinkCall<Void> sleep() {
        return enqueue("sleep", () -> {
            setPlan(null);
            pollingStopped = true;
            asleep = true;
            publishState();
            return null;
        });
    }

    /** Polls one PID exclusively, back to back (focus mode), until {@link #clearFocus()}. */
    public LinkCall<Void> focus(int pid) {
        return enqueue("focus", () -> {
            setPlan(plan == null ? PollPlan.builder().focus(pid).build() : plan.withFocus(pid));
            resumeIfUnavailable(pid);
            return null;
        });
    }

    public LinkCall<Void> clearFocus() {
        return enqueue("clear focus", () -> {
            if (plan != null) {
                setPlan(plan.withoutFocus());
            }
            return null;
        });
    }

    /** Re-enables a PID suspended after {@code data_disable_max} failures (a user action, spec 5.2). */
    public LinkCall<Void> resume(int pid) {
        return enqueue("resume", () -> {
            resumePid(pid);
            return null;
        });
    }

    // ---- one-shot requests (C7–C15) ----------------------------------------------------------

    /** Runs any client operation on the I/O thread; fails with {@link IllegalStateException} when not connected. */
    public <T> LinkCall<T> submit(String name, Task<T> task) {
        return enqueue(name, () -> {
            if (client == null) {
                throw new IllegalStateException("not connected");
            }
            T result = task.run(client);
            snapshot();
            return result;
        });
    }

    /** Reads Service 01 PIDs once (C7); the values also go to the store. */
    public LinkCall<ObdResult<List<DecodedValue>>> readCurrent(int... pids) {
        for (int pid : pids) {
            if (pid < 0 || pid > 0xFF) {
                throw new IllegalArgumentException("not a Service 01 PID (custom values are never sent): " + pid);
            }
        }
        final int[] copy = pids.clone();
        return submitObd("read current", c -> {
            ObdResult<List<DecodedValue>> r = c.readCurrent(copy);
            if (r.isOk()) {
                store.putAll(r.value());
            }
            return r;
        });
    }

    /** Stored, pending or permanent DTCs (C8); with {@code identifyEcus} each carries its ECU. */
    public LinkCall<ObdResult<List<Dtc>>> readDtcs(Dtc.Kind kind, boolean identifyEcus) {
        return submitObd("read DTCs", c -> c.readDtcs(kind, identifyEcus));
    }

    /** Clears DTCs with the user's confirmation (C9). */
    public LinkCall<ClearResult> clearDtcs(ClearConfirmation confirmation) {
        return enqueue("clear DTCs", () -> {
            if (client == null) {
                return new ClearResult(ClearResult.Outcome.FAILED, -1, notConnectedError(), null, null);
            }
            ClearResult r = client.clearDtcs(confirmation);
            snapshot();
            return r;
        });
    }

    /** Snapshots a freeze frame (C10). */
    public LinkCall<ObdResult<FreezeFrame>> freezeFrame(int frame) {
        return submitObd("freeze frame", c -> c.snapshotFreezeFrame(frame));
    }

    /** Service 06 results of one OBDMID (CAN) or TID (K-line, J1850) (C11). */
    public LinkCall<ObdResult<List<MonitorTest>>> monitorTests(int number, boolean identifyEcus) {
        return submitObd("monitor tests", c -> c.readMonitorTests(number, identifyEcus));
    }

    /** Every supported Service 06 MID (or TID) and its results (C11). */
    public LinkCall<ObdResult<List<MonitorTest>>> allMonitorTests(boolean identifyEcus) {
        return submitObd("all monitor tests", c -> c.readAllMonitorTests(identifyEcus));
    }

    /** The Service 08 test IDs each ECU supports; listing only, no test is started (C11). */
    public LinkCall<ObdResult<List<ControlTestId>>> supportedControlTests() {
        return submitObd("control test listing", ObdClient::readSupportedControlTests);
    }

    /** One Service 09 INFOTYPE (C12). */
    public LinkCall<ObdResult<List<VehicleInfo>>> vehicleInfo(int infoType, boolean identifyEcus) {
        return submitObd("vehicle info", c -> c.readVehicleInfo(infoType, identifyEcus));
    }

    /**
     * Supported PIDs, MIDs, TIDs or INFOTYPEs of a service (C5, C11). If this connection has not
     * reached a vehicle yet, the vehicle is detected first (spec 10).
     */
    public LinkCall<ObdResult<SupportedPids>> discoverSupported(int service) {
        return submitObd("discover", c -> c.discoverSupported(service));
    }

    /**
     * Addresses one ECU physically (C13). The selection lasts until {@link #selectAllEcus} or the
     * next adapter reset, which the state leaving {@link LinkState#ECU_SELECTED} shows (spec 4.5).
     */
    public LinkCall<ObdResult<Integer>> selectEcu(int ecu) {
        return submitObd("select ECU", c -> c.selectEcu(ecu));
    }

    /** Back to functional addressing. */
    public LinkCall<ObdResult<Integer>> selectAllEcus() {
        return submitObd("select all ECUs", ObdClient::selectAllEcus);
    }

    /** Sends any AT or OBD command and returns the raw reply lines (C14, C15). */
    public LinkCall<ElmReply> raw(String command, long timeoutMillis) {
        return enqueue("raw", () -> {
            if (client == null) {
                return ElmReply.synthetic(command, ElmStatus.LINK_LOST);
            }
            ElmReply r = client.raw(command, timeoutMillis);
            snapshot();
            return r;
        });
    }

    private <T> LinkCall<ObdResult<T>> submitObd(String name, Task<ObdResult<T>> task) {
        return enqueue(name, () -> {
            if (client == null) {
                return ObdResult.<T>failure(notConnectedError());
            }
            ObdResult<T> r = task.run(client);
            snapshot();
            return r;
        });
    }

    private ObdError notConnectedError() {
        return state == LinkState.LINK_LOST ? ObdError.LINK_LOST : ObdError.NOT_SUPPORTED;
    }

    // ---- the I/O thread ----------------------------------------------------------------------

    private <T> LinkCall<T> enqueue(String name, LinkCall.Body<T> body) {
        LinkCall<T> call = new LinkCall<>(name, body);
        synchronized (lock) {
            if (shutdown) {
                throw new IllegalStateException("link shut down");
            }
            queue.add(call);
            lock.notifyAll();
        }
        return call;
    }

    /**
     * Queues a call that takes the place of the current connection, and ends that one now: the I/O
     * thread is interrupted, so whatever it is doing for it stops, and then runs the queued call.
     */
    private <T> LinkCall<T> replaceConnection(String name, Connection next, LinkCall.Body<T> body) {
        Connection old;
        LinkCall<T> call;
        synchronized (lock) {
            call = enqueue(name, body);
            old = latest;
            latest = next;
            if (old != null) {
                old.ended = true;
                worker.interrupt(); // under the lock: loop() clears it before the next call
            }
        }
        if (old != null) {
            old.opener.cancel();
        }
        return call;
    }

    private void loop() {
        while (true) {
            LinkCall<?> call;
            boolean recheck;
            synchronized (lock) {
                while (true) {
                    call = queue.poll();
                    if (call != null) {
                        Thread.interrupted(); // meant for the work before this call
                    }
                    recheck = canRecheck();
                    if (call != null || recheck || canPoll()) {
                        break;
                    }
                    if (shutdown) {
                        return;
                    }
                    try {
                        lock.wait();
                    } catch (InterruptedException e) {
                        // A late interrupt from a cancelled call; nothing to do.
                    }
                }
            }
            if (call != null) {
                call.execute();
                continue;
            }
            long next;
            try {
                next = recheck ? recheckVehicle() : poller.runOnce();
                if (next == Poller.IDLE) {
                    pollIdle = true; // before the check, which may resume the PIDs
                    if (anyPlannedPidSuspended()) {
                        client.checkVehicle(); // only these PIDs, or the whole vehicle?
                    }
                }
            } catch (RuntimeException e) {
                log.debug("polling failed: " + e);
                next = Poller.IDLE;
                pollIdle = true;
            }
            Thread.interrupted();
            if (next > 0) {
                synchronized (lock) {
                    if (queue.isEmpty() && !shutdown) {
                        try {
                            idler.idle(lock, next);
                        } catch (InterruptedException e) {
                            // see above
                        }
                    }
                }
            }
        }
    }

    /** Called with {@link #lock} held, on the I/O thread. */
    private boolean canPoll() {
        return !shutdown && client != null && poller != null && plan != null && !pollIdle
                && isVehicleConnected();
    }

    /** Called with {@link #lock} held, on the I/O thread: the vehicle fell silent, or was never reached. */
    private boolean canRecheck() {
        return !shutdown && !asleep && client != null && clientState == LinkState.NO_VEHICLE_DATA;
    }

    /** Asks a silent vehicle again when that is due; returns the wait until then, or {@link Poller#RAN}. */
    private long recheckVehicle() {
        long wait = recheckAt - clock.nowMillis();
        if (wait > 0) {
            return wait;
        }
        recheckDelay = Math.min(recheckDelay * 2, RECHECK_MAX_MILLIS);
        try {
            client.checkVehicle();
        } finally {
            recheckAt = clock.nowMillis() + recheckDelay; // from its end: a protocol search takes seconds
        }
        return Poller.RAN;
    }

    private boolean isVehicleConnected() {
        return clientState == LinkState.VEHICLE_CONNECTED || clientState == LinkState.ECU_SELECTED;
    }

    private Set<Integer> plannedPids() {
        Set<Integer> pids = new LinkedHashSet<>();
        if (plan != null) {
            pids.addAll(plan.periods().keySet());
            if (plan.hasFocus()) {
                pids.add(plan.focusPid());
            }
        }
        return pids;
    }

    private boolean anyPlannedPidSuspended() {
        for (int pid : plannedPids()) {
            if (client.isSuspended(pid)) {
                return true;
            }
        }
        return false;
    }

    private void resumePlannedPids() {
        for (int pid : plannedPids()) {
            resumeIfUnavailable(pid);
        }
    }

    private void resumeIfUnavailable(int pid) {
        if (store.isUnavailable(0x01, pid) || (client != null && client.isSuspended(pid))) {
            resumePid(pid);
        }
    }

    private void resumePid(int pid) {
        if (client != null) {
            client.resume(pid);
        }
        if (poller != null) {
            poller.forget(pid);
        }
        store.clearUnavailable(0x01, pid);
        pollIdle = false;
    }

    private void setPlan(PollPlan p) {
        plan = p;
        currentPlan = p;
        pollIdle = false;
        if (poller != null) {
            poller.setPlan(p);
        }
    }

    /**
     * The connection ended or is being replaced: what was read from its vehicle is no longer
     * current, and what was polled on it may not suit the next one. May run inside a poll (a
     * request that found the link lost), so the poller is left alone: it cannot poll a lost
     * link, and takes the next plan like any other.
     */
    private void forgetVehicle() {
        plan = null;
        currentPlan = null;
        store.clearVehicleValues();
    }

    private void closeClient() {
        if (client != null) {
            ObdClient c = client;
            client = null;
            poller = null;
            c.close();
            c.removeListener(clientListener);
            c.removeRawListener(rawForwarder);
            clientState = LinkState.DISCONNECTED;
        }
        silent = false;
        adapterInfo = null;
        protocol = null;
        supportedPids = null;
        connection = null;
    }

    private void snapshot() {
        ObdClient c = client;
        if (c != null) {
            adapterInfo = c.adapterInfo();
            protocol = c.protocol();
            supportedPids = c.supportedPids();
        }
    }

    private void publishState() {
        LinkState effective = clientState;
        if (pollingStopped && (effective == LinkState.VEHICLE_CONNECTED || effective == LinkState.ECU_SELECTED)) {
            effective = LinkState.STOPPED;
        }
        setLinkState(effective);
    }

    private void setLinkState(LinkState next) {
        LinkState previous = state;
        if (previous == next) {
            return;
        }
        state = next;
        for (LinkListener l : listeners) {
            l.onStateChanged(previous, next);
        }
        Connection c = connection;
        if (c != null && c.listener != null && !c.ended) {
            c.listener.onStateChanged(previous, next);
        }
    }
}
