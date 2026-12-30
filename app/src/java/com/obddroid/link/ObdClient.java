package com.obddroid.link;

import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.DtcDecoder;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.MonitorTestDecoder;
import com.obddroid.link.decode.MonitorTestTable;
import com.obddroid.link.decode.PidDecoder;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.ElmSession;
import com.obddroid.link.elm.ElmStatus;
import com.obddroid.link.elm.FrameAssembler;
import com.obddroid.link.elm.Hex;
import com.obddroid.link.elm.RawLineListener;
import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The OBD-II layer over one ELM327 adapter connection: initialisation and protocol
 * detection (spec 4.2), OBD services 01, 02, 03, 04, 06, 07, 09 and 0A, the supported-TID
 * listing of 08 (section 5), error
 * handling (section 9) and link states (section 10).
 *
 * <p>Every method blocks until the adapter has answered and must run on a background
 * thread; one request is in flight at a time (methods are synchronized). Errors come back as
 * {@link ObdResult} values and never as exceptions, except for programming errors (a PID out
 * of range, a clear without confirmation).
 *
 * <p>This class does not open or reopen transports and does not poll; those belong to the
 * layer above (spec 2.2 {@code VehicleLink}).
 */
public final class ObdClient {

    /** The ELM327's default reply wait ({@code ATST 32}, about 200 ms). */
    public static final long DEFAULT_ADAPTER_TIMEOUT_MILLIS = 200;
    /** Extra app-side wait beyond the adapter's own timeout (spec 4.4). */
    public static final long APP_MARGIN_MILLIS = 1_000;
    /**
     * The app-side wait for a Service 09 request, which is not sent a second time (spec 8). On a
     * K-line a VIN comes in five messages, up to 300 ms apart from a slow ECU.
     */
    static final long VEHICLE_INFO_TIMEOUT_MILLIS = 3_000;
    static final long AT_TIMEOUT_MILLIS = 1_000;
    static final long RESET_TIMEOUT_MILLIS = 2_000;
    static final long CUSTOM_TIMEOUT_MILLIS = 2_000;
    static final long DRAIN_SILENCE_MILLIS = 200;
    static final long DRAIN_MAX_MILLIS = 2_000;
    /** The five zero data bytes of a K-line / J1850 Service 08 request [J1979]. */
    static final String NON_CAN_SERVICE_08_DATA = "0000000000";
    /** Timeouts in a row after which the link counts as lost (spec 9). */
    public static final int MAX_CONSECUTIVE_TIMEOUTS = 3;
    /** Adapter resets with no good reply in between after which the link counts as lost (spec 9). */
    public static final int MAX_CONSECUTIVE_RESETS = 2;
    /** Service 01 PIDs per request on CAN [J1979]. */
    public static final int MAX_PIDS_PER_REQUEST = 6;

    private final Transport transport;
    private final ElmSession session;
    private final Clock clock;
    private final LinkOptions options;
    private final PidDecoder decoder;
    private MonitorTestTable testTable;
    private final LinkLogger log;
    private final List<LinkListener> listeners = new CopyOnWriteArrayList<>();

    private LinkState state = LinkState.DISCONNECTED;
    /** Set once the transport is closed, by the app or because the link failed; nothing is sent after. */
    private boolean closed;
    private final Set<String> unsupported = new LinkedHashSet<>();
    private String identity;
    private String description;
    private Double voltage;
    private ElmProtocol protocol;
    private boolean protocolAutomatic;
    private boolean adapterReady;
    private LinkOptions.AdaptiveTiming timing;
    private final AppTiming appTiming = new AppTiming();
    private Boolean multiPid;
    private int consecutiveTimeouts;
    /** Times the adapter reset itself since it last completed a request of the app. */
    private int consecutiveResets;
    /** Times the adapter was initialised again because it had reset itself. */
    private int adapterRestarts;
    private int consecutiveErrors;
    private int consecutiveNoBus;
    private boolean reinitializing;
    /** The connect call itself is running ({@link #initialize}), a re-initialisation inside it included. */
    private boolean connectCall;
    /** What the last re-initialisation ended in, another object after each one; null before the first. */
    private InitResult reinitResult;
    private boolean pollingSlowed;
    private final Map<Integer, Integer> pidFailures = new HashMap<>();
    private final Set<Integer> suspendedPids = new HashSet<>();
    private final Set<Integer> answeredPids = new HashSet<>();
    private SupportedPids supported01;
    /** A protocol detection ({@link #connectVehicle}) ended with a vehicle connected; never unset. */
    private boolean vehicleReached;
    /** The one request per connection that learns the ECU addresses was made (spec 4.5). */
    private boolean ecuAddressesAsked;
    private FreezeFrame lastFreezeFrame;
    private List<VehicleInfo> vin;
    /** An ECU answered the last request that went out. */
    private boolean lastRequestAnswered;
    /** How Service 09 as a whole failed on this connection; null while it may still answer (spec 8). */
    private Classified noVehicleInfo;
    private int selectedEcu = EcuMessage.UNKNOWN_ECU;
    /** True while a reply filter ({@code ATCRA} with an address) may be set in the adapter. */
    private boolean replyFilterSet;
    private SupportedPidCache pidCache;
    private String cacheAdapterId;

    public ObdClient(Transport transport, Clock clock, LinkOptions options, PidTable table, LinkLogger log) {
        this(transport, clock, options, table, null, log);
    }

    /**
     * @param testTable the Service 06/08 tables; null loads {@link MonitorTestTable#standard()}
     *                  when first needed
     */
    public ObdClient(Transport transport, Clock clock, LinkOptions options, PidTable table,
            MonitorTestTable testTable, LinkLogger log) {
        this.transport = transport;
        this.testTable = testTable;
        this.clock = clock;
        this.options = options == null ? LinkOptions.defaults() : options;
        this.decoder = new PidDecoder(table);
        this.log = log == null ? LinkLogger.NONE : log;
        this.session = new ElmSession(transport, clock, this.log);
        this.timing = this.options.adaptiveTiming();
    }

    /** With the system clock, the shipped PID table and no logging. */
    public ObdClient(Transport transport, LinkOptions options) {
        this(transport, Clock.SYSTEM, options, PidTable.standard(), LinkLogger.NONE);
    }

    // ---- observation -----------------------------------------------------------------------

    public void addListener(LinkListener listener) {
        listeners.add(listener);
    }

    public void removeListener(LinkListener listener) {
        listeners.remove(listener);
    }

    /** Lines as they arrive, before header stripping (spec C14, C13). */
    public void addRawListener(RawLineListener listener) {
        session.addRawListener(listener);
    }

    public void removeRawListener(RawLineListener listener) {
        session.removeRawListener(listener);
    }

    public synchronized LinkState state() {
        return state;
    }

    /** What init learned about the adapter, or null before the adapter answered. */
    public synchronized AdapterInfo adapterInfo() {
        if (!adapterReady) {
            return null;
        }
        return new AdapterInfo(identity, description, voltage, protocol, protocolAutomatic, unsupported, timing);
    }

    /** The detected vehicle protocol, or null. */
    public synchronized ElmProtocol protocol() {
        return protocol;
    }

    /** Service 01 supported PIDs from the last discovery, cached for the session (C5); or null. */
    public synchronized SupportedPids supportedPids() {
        return supported01;
    }

    /** True after the adapter reported {@code BUFFER FULL}: pollers should double their periods. */
    public synchronized boolean isPollingSlowed() {
        return pollingSlowed;
    }

    /**
     * True once a CAN ECU answered a multi-PID request in full; false once one answered a PID
     * alone that it left out of a multi-PID request, having never accepted one (quirk Q-09);
     * null while neither has happened.
     */
    public synchronized Boolean multiPidAccepted() {
        return multiPid;
    }

    /**
     * True when the PID failed {@code data_disable_max} times in a row and should not be polled
     * again this session (spec 5.2).
     */
    public synchronized boolean isSuspended(int pid) {
        return suspendedPids.contains(pid);
    }

    /** A suspended PID may be polled again: the user asked for it, or the vehicle or the adapter came back. */
    public synchronized void resume(int pid) {
        suspendedPids.remove(pid);
        pidFailures.remove(pid);
    }

    /**
     * How often the adapter was initialised again on this connection because it had reset itself
     * (spec 9). Runs that the setting {@code elm_reset_on_nrc} asks for do not count.
     */
    synchronized int adapterRestarts() {
        return adapterRestarts;
    }

    /**
     * True once a vehicle was detected on this connection. Until then its protocol, supported PIDs
     * and ECUs are unknown, and only {@link #connectVehicle} finds them (spec 10).
     */
    public synchronized boolean isVehicleReached() {
        return vehicleReached;
    }

    /**
     * Asks whether any ECU answers ({@code 0100}, which every OBD-II vehicle supports), and
     * moves the state to or from {@link LinkState#NO_VEHICLE_DATA} accordingly (spec 10). While no
     * vehicle was reached on this connection this is the whole detection of
     * {@link #connectVehicle}, without {@link LinkState#SEARCHING}: the state stays
     * {@code NO_VEHICLE_DATA} until a vehicle is connected.
     */
    public synchronized void checkVehicle() {
        if (neverReached()) {
            connectVehicle(false, true);
        } else {
            askSupported01();
        }
    }

    /** The adapter is ready, but no detection on this connection has found a vehicle yet. */
    private boolean neverReached() {
        return state == LinkState.NO_VEHICLE_DATA && !vehicleReached;
    }

    /** The current {@code ATST} value when app-side timing is in effect. */
    synchronized int appTimingValue() {
        return appTiming.current();
    }

    /** The last freeze-frame snapshot, or null (spec 5.3). */
    public synchronized FreezeFrame cachedFreezeFrame() {
        return lastFreezeFrame;
    }

    /** The VIN answers cached this session, or null. */
    public synchronized List<VehicleInfo> cachedVin() {
        return vin;
    }

    /**
     * Uses a supported-PID cache (spec 5.1): {@link #connectVehicle} skips the discovery walk
     * when the vehicle's entry is valid, and stores a complete discovery otherwise.
     *
     * @param adapterId names the adapter when the vehicle has no VIN (for example the Bluetooth
     *     address or host and port); null uses the adapter's identity line
     */
    public synchronized void useSupportedPidCache(SupportedPidCache cache, String adapterId) {
        this.pidCache = cache;
        this.cacheAdapterId = adapterId;
    }

    // ---- initialisation --------------------------------------------------------------------

    /**
     * Runs the whole initialisation sequence of spec 4.2, steps 1–13. If the adapter does not answer
     * or the link is lost, the transport is closed and the client cannot be used afterwards.
     *
     * <p>An interrupt of the calling thread cancels the connection (spec 12): whichever step it
     * lands in, nothing more is sent, the transport is closed and the result is
     * {@link LinkState#DISCONNECTED} with {@link ObdError#CANCELLED}, as after {@link #close()}.
     * The interrupt stays on the thread for the caller.
     *
     * <p>The reset puts the adapter back on functional addressing, so an ECU selected before the
     * call is no longer selected after it, and it is not selected again (spec 4.5): the caller
     * calls {@link #selectEcu} again if it still wants one ECU.
     */
    public synchronized InitResult initialize() {
        connectCall = true;
        try {
            return runInitialization();
        } finally {
            connectCall = false;
        }
    }

    /** The sequence itself, for {@link #initialize} and {@link #reinitialize}. */
    private InitResult runInitialization() {
        adapterReady = false;
        // The reset below (or the adapter's own, spec 9) clears the header and the filter in the adapter.
        selectedEcu = EcuMessage.UNKNOWN_ECU;
        replyFilterSet = false;
        session.expectBanner();
        setState(LinkState.ADAPTER_INIT);
        int drained = session.drain(DRAIN_SILENCE_MILLIS, DRAIN_MAX_MILLIS);
        if (connectCancelled()) {
            return cancelledResult();
        }
        if (drained < 0) {
            return linkLostResult();
        }
        step(1, null, "ok");

        ElmReply reset = send("ATZ", RESET_TIMEOUT_MILLIS);
        if (!reset.isOk() && !reset.status().isLinkFailure()) {
            step(2, "ATZ", outcome(reset));
            reset = send("ATWS", RESET_TIMEOUT_MILLIS);
        }
        if (connectCancelled()) {
            return cancelledResult();
        }
        if (reset.status().isLinkFailure()) {
            return linkLostResult();
        }
        if (!reset.isOk()) {
            step(2, reset.command(), "failed");
            setState(LinkState.DISCONNECTED);
            return new InitResult(LinkState.DISCONNECTED, ObdError.ADAPTER_NOT_RESPONDING, null, null, null);
        }
        identity = banner(reset);
        appTiming.onAdapterReset(); // sent before the first request, step 11 (spec 4.4)
        step(2, reset.command(), "ok");

        initStep(3, "ATE0");
        initStep(4, "ATL0");
        initStep(5, options.spaces() ? "ATS1" : "ATS0");
        initStep(6, "ATH0");

        LinkOptions.AdaptiveTiming wanted = options.adaptiveTiming();
        String atCommand = wanted == LinkOptions.AdaptiveTiming.ADAPTER ? "ATAT1"
                : wanted == LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE ? "ATAT2" : "ATAT0";
        ElmReply at = initStep(7, atCommand);
        if (connectCancelled()) {
            return cancelledResult();
        }
        timing = wanted;
        if ((wanted == LinkOptions.AdaptiveTiming.ADAPTER || wanted == LinkOptions.AdaptiveTiming.ADAPTER_AGGRESSIVE)
                && (at == null || !at.isOk())) {
            timing = LinkOptions.AdaptiveTiming.APP; // quirk Q-01: adapter timing unsupported
            log.debug("adapter rejected " + atCommand + ": app-side timing in use");
        }

        ElmProtocol preferred = options.preferredProtocol();
        ElmReply sp = preferred == null ? null : initStep(8, "ATSP" + preferred.code());
        if (preferred == null || sp == null || !sp.isOk()) {
            initStep(8, "ATSP0");
        }

        int n = 0;
        for (String command : options.customInitCommands()) {
            if (connectCancelled()) {
                return cancelledResult();
            }
            n++;
            if (options.isDisabled(command)) {
                step(9, "custom " + n, "skipped");
                continue;
            }
            ElmReply r = session.execute(command, CUSTOM_TIMEOUT_MILLIS, true);
            if (r.status() == ElmStatus.UNKNOWN_COMMAND) {
                unsupported.add(Hex.compact(command));
            }
            step(9, "custom " + n, outcome(r));
        }

        ElmReply info = initStep(10, "ATI");
        if (info != null && info.isOk() && info.firstLine() != null) {
            identity = info.firstLine();
        }
        ElmReply desc = initStep(10, "AT@1");
        if (desc != null && desc.isOk()) {
            description = desc.firstLine();
        }
        ElmReply rv = initStep(10, "ATRV");
        voltage = rv != null && rv.isOk() ? AdapterInfo.parseVoltage(rv.firstLine()) : null;
        if (connectCancelled()) {
            return cancelledResult();
        }
        if (isLinkGone()) {
            return linkLostResult();
        }
        // A banner up to here belongs to the resets above or to the connect (Q-16).
        session.forgetRestart();
        adapterReady = true;
        setState(LinkState.ADAPTER_READY);
        return connectVehicle(connectCall, false);
    }

    /**
     * Steps 11–13 of spec 4.2: detect the vehicle protocol with {@code 0100}, read it back with
     * {@code ATDPN}, walk the supported-PID ranges and read the VIN. Partial results allowed.
     *
     * <p>If it is cancelled, the state is {@link LinkState#NO_VEHICLE_DATA}, nothing it read is
     * kept, and the next attempt starts over; the first detection of a connection leaves the
     * vehicle not reached. Only a re-initialisation (spec 9) on the way is finished all the same,
     * and its result stands.
     */
    public synchronized InitResult connectVehicle() {
        return connectVehicle(false, false);
    }

    /**
     * @param connecting these steps end the connect call itself ({@link #initialize}), so a
     *     cancelled call ends the connection; otherwise a cancelled call leaves the link open
     * @param quiet do not report {@link LinkState#SEARCHING}: nobody asked for this attempt
     */
    private InitResult connectVehicle(boolean connecting, boolean quiet) {
        if (!quiet) {
            setState(LinkState.SEARCHING);
        }
        Classified first = detect();
        if (connecting && connectCancelled()) {
            return cancelledResult();
        }
        if (isLinkGone()) {
            return linkLostResult();
        }
        if ((first.error == ObdError.ADAPTER_RESET || first.error == ObdError.CANCELLED)
                && state == LinkState.VEHICLE_CONNECTED) {
            // The initialisation that the reset started (spec 9) ran these steps and found the vehicle.
            return new InitResult(LinkState.VEHICLE_CONNECTED, null, adapterInfo(), supported01,
                    options.readVinAtInit() ? vin : null, reinitResult.walkFailures());
        }
        if (first.error != null) {
            setState(LinkState.NO_VEHICLE_DATA);
            return new InitResult(LinkState.NO_VEHICLE_DATA, first.error, adapterInfo(), null, null);
        }
        InitResult reinitBefore = reinitResult;
        SupportedPids supportedBefore = supported01;
        boolean askedBefore = ecuAddressesAsked;
        SupportedPids sp = new SupportedPids();
        addBitmaps(sp, first.positives, 0x01, 0x00);
        List<VehicleInfo> vinInfo = null;
        boolean vinRead = false;
        String cacheKey = null;
        SupportedPids cached = null;
        if (pidCache != null && protocol != null) {
            // The VIN names the vehicle, so with a cache it is read before the walk (step 13).
            if (options.readVinAtInit()) {
                ObdResult<List<VehicleInfo>> v = readVehicleInfo(VehicleInfo.VIN);
                InitResult reinit = resultOfReinit(reinitBefore, connecting);
                if (reinit != null) {
                    return reinit;
                }
                vinInfo = v.isOk() ? v.value() : null;
                vinRead = true;
            }
            cacheKey = SupportedPidCache.vehicleKey(vinText(vinInfo), cacheAdapterId != null ? cacheAdapterId : identity);
            cached = pidCache.lookup(cacheKey, protocol, sp);
        }
        boolean complete = true;
        List<EcuFailure> failures = new ArrayList<>();
        if (cached != null) {
            log.debug("supported PIDs from the cache: discovery walk skipped");
            sp = cached;
        } else {
            complete = walk(0x01, -1, sp, 0x00, failures);
            InitResult reinit = resultOfReinit(reinitBefore, connecting);
            if (reinit != null) {
                return reinit; // the new run read all ranges, these are only some
            }
            if (pidCache != null && complete && failures.isEmpty() && !isLinkGone()) {
                pidCache.store(cacheKey, protocol, sp);
            }
        }
        if (!connecting && cancelled()) {
            return cancelledDetectionResult(); // the walk may have been cut short: keep none of it
        }
        setSupported01(sp);
        if (complete) {
            learnEcuAddresses(connecting);
            InitResult reinit = resultOfReinit(reinitBefore, connecting);
            if (reinit != null) {
                return reinit;
            }
        }
        if (!vinRead && options.readVinAtInit()) {
            ObdResult<List<VehicleInfo>> v = readVehicleInfo(VehicleInfo.VIN);
            InitResult reinit = resultOfReinit(reinitBefore, connecting);
            if (reinit != null) {
                return reinit;
            }
            vinInfo = v.isOk() ? v.value() : null;
        }
        if (connecting && connectCancelled()) {
            return cancelledResult();
        }
        step(13, null, "ok");
        if (isLinkGone()) {
            return linkLostResult();
        }
        if (!connecting && cancelled()) {
            supported01 = supportedBefore;
            ecuAddressesAsked = askedBefore; // that request may be the one cut short
            return cancelledDetectionResult();
        }
        vehicleReached = true;
        setState(LinkState.VEHICLE_CONNECTED);
        return new InitResult(LinkState.VEHICLE_CONNECTED, null, adapterInfo(), sp, vinInfo, failures);
    }

    /**
     * The result of steps 11-13 if the adapter was initialised again during them: that run did the
     * same steps, so its result and state stand, with a vehicle or without one (spec 9).
     *
     * @param before {@link #reinitResult} when the steps began
     * @return null if these steps go on
     */
    private InitResult resultOfReinit(InitResult before, boolean connecting) {
        if (reinitResult == before) {
            return null;
        }
        if (connecting && connectCancelled()) {
            return cancelledResult();
        }
        if (isLinkGone()) {
            return linkLostResult();
        }
        setState(reinitResult.state());
        return reinitResult;
    }

    /** A detection on an open link was cancelled: the link stays open, the vehicle is asked again later. */
    private InitResult cancelledDetectionResult() {
        setState(LinkState.NO_VEHICLE_DATA);
        return new InitResult(LinkState.NO_VEHICLE_DATA, ObdError.CANCELLED, adapterInfo(), null, null);
    }

    /** A new discovery takes the place of the last one; the ECU addresses known by then stay known. */
    private void setSupported01(SupportedPids sp) {
        if (supported01 != null) {
            sp.addEcus(supported01.ecus());
        }
        supported01 = sp;
    }

    /**
     * Learns which ECUs answer: {@code 0100} with headers on, once per connection (spec 4.5). The
     * discovery before it ran with headers off and could not tell. If this request fails, the
     * addresses stay unknown and nothing else changes: its failure does not count towards the
     * limits of spec 9 and is not followed by protocol detection.
     */
    private void learnEcuAddresses(boolean connecting) {
        if (ecuAddressesAsked || session.headersOn() // on already: the discovery has the addresses
                || options.isDisabled("ATH0") || unsupported.contains("ATH0")) { // no way back
            return;
        }
        ecuAddressesAsked = true;
        int timeouts = consecutiveTimeouts;
        int noBus = consecutiveNoBus;
        boolean slowed = pollingSlowed;
        Classified c = classify(withHeaders("0100", false, connecting), 0x01);
        if (c.error != null) {
            log.debug("ECU addresses stay unknown: " + c.error);
            consecutiveTimeouts = timeouts;
            consecutiveNoBus = noBus;
            pollingSlowed = slowed;
            return;
        }
        Set<Integer> ecus = new LinkedHashSet<>();
        for (EcuMessage m : c.positives) {
            if (m.length() >= 6 && m.byteAt(1) == 0x00) {
                ecus.add(m.ecu());
            }
        }
        supported01.addEcus(ecus);
    }

    /** {@code 0100} with the search timeout (step 11), once more after CAN ERROR; then ATDPN (step 12). */
    private Classified detect() {
        ObdResponse r = exchange("0100", ElmSession.SEARCH_TIMEOUT_MILLIS, false);
        if (r.status == ElmStatus.CAN_ERROR) {
            step(11, "0100", outcome(r.status));
            r = exchange("0100", ElmSession.SEARCH_TIMEOUT_MILLIS, false);
        }
        step(11, "0100", outcome(r.status));
        Classified c = classify(r, 0x01);
        if (c.error != null) {
            return c;
        }
        ElmReply dpn = send("ATDPN", AT_TIMEOUT_MILLIS);
        ElmProtocol.Detected detected = dpn.isOk() ? ElmProtocol.parseDpn(String.valueOf(dpn.firstLine())) : null;
        if (detected != null) {
            protocol = detected.protocol;
            protocolAutomatic = detected.automatic;
            session.setProtocol(protocol);
        }
        step(12, "ATDPN", detected == null ? outcome(dpn) : "ok");
        return c;
    }

    // ---- Service 01 --------------------------------------------------------------------------

    /**
     * Reads current data (Service 01). On CAN, several PIDs go in one request (up to six)
     * until an ECU refuses a multi-PID request; from then on single-PID requests are used for
     * the session (spec 5.2, quirk Q-09).
     *
     * <p>An ECU has refused when a shared request left a PID unanswered and the single-PID
     * request sent right after it is answered, before any shared request was answered in full.
     * A shared request that fails together with its single-PID requests decides nothing (with
     * the ignition off every request gets {@code NO DATA}), and an ECU that answered a shared
     * request in full once keeps getting them.
     *
     * <p>Only PIDs whose data length the PID table knows share a request ({@link #canBatch}).
     * A PID of unknown length is always requested alone: in a shared reply nothing says where
     * its bytes end, so the PIDs after it could not be told apart from its data.
     *
     * @param pids PIDs 0x00–0xFF; custom and sensor values are never sent (spec 6.4)
     */
    public synchronized ObdResult<List<DecodedValue>> readCurrent(int... pids) {
        List<Integer> wanted = new ArrayList<>();
        for (int pid : pids) {
            if (pid < 0 || pid > 0xFF) {
                throw new IllegalArgumentException("PID out of the Service 01 range (custom values are never sent): " + pid);
            }
            if (!wanted.contains(pid)) {
                wanted.add(pid);
            }
        }
        List<DecodedValue> values = new ArrayList<>();
        List<EcuFailure> failures = new ArrayList<>();
        Set<Integer> done = new HashSet<>();
        ObdError firstError = null;
        int firstNrc = -1;
        List<Integer> batchable = new ArrayList<>();
        for (int pid : wanted) {
            if (canBatch(pid)) {
                batchable.add(pid);
            }
        }
        // PIDs that a shared request of this call left unanswered. Their single-PID requests
        // below settle what that meant (quirk Q-09).
        Set<Integer> unansweredInShared = new HashSet<>();
        if (batchable.size() > 1 && protocol != null && protocol.isCan() && !Boolean.FALSE.equals(multiPid)) {
            for (int i = 0; i < batchable.size(); i += MAX_PIDS_PER_REQUEST) {
                List<Integer> batch = batchable.subList(i, Math.min(i + MAX_PIDS_PER_REQUEST, batchable.size()));
                if (batch.size() < 2) {
                    break;
                }
                ObdResult<List<DecodedValue>> r = requestService01(batch);
                Set<Integer> got = new HashSet<>();
                if (r.isOk()) {
                    for (DecodedValue v : r.value()) {
                        got.add(v.pid());
                    }
                    values.addAll(r.value());
                    failures.addAll(r.ecuFailures());
                }
                for (int pid : got) {
                    markAnswered(pid);
                }
                done.addAll(got);
                if (got.containsAll(batch)) {
                    multiPid = Boolean.TRUE;
                } else {
                    // Failed or incomplete. Alone this decides nothing: with the ignition off
                    // every request gets NO DATA. The rest of this call goes one PID at a time.
                    unansweredInShared.addAll(batch);
                    unansweredInShared.removeAll(got);
                    log.debug("multi-PID request not answered in full (" + r + "): asking for the rest singly");
                    break;
                }
            }
        }
        for (int pid : wanted) {
            if (done.contains(pid)) {
                continue;
            }
            ObdResult<List<DecodedValue>> r = requestService01(Collections.singletonList(pid));
            if (r.isOk()) {
                values.addAll(r.value());
                failures.addAll(r.ecuFailures());
                markAnswered(pid);
                if (multiPid == null && unansweredInShared.contains(pid)) {
                    // The ECU answers this PID alone but did not in the shared request, and it
                    // never accepted a shared request: Q-09.
                    multiPid = Boolean.FALSE;
                    log.debug(String.format(java.util.Locale.ROOT,
                            "PID %02X answered alone but not in a multi-PID request: single-PID requests for this session",
                            pid));
                }
            } else {
                failures.addAll(r.ecuFailures());
                if (firstError == null) {
                    firstError = r.error();
                    firstNrc = r.nrc();
                }
                if (r.error() == ObdError.NO_DATA || r.error() == ObdError.NEGATIVE_RESPONSE) {
                    markFailed(pid, r.error());
                }
            }
        }
        if (values.isEmpty()) {
            return ObdResult.failure(firstError == null ? ObdError.NO_DATA : firstError, firstNrc, failures);
        }
        return ObdResult.ok(values, failures);
    }

    /**
     * Whether a Service 01 PID may share a request with other PIDs: only when the PID table
     * gives its data length, which is what splits a multi-PID reply.
     */
    public boolean canBatch(int pid) {
        return decoder.table().dataLength(pid) >= 0;
    }

    private ObdResult<List<DecodedValue>> requestService01(List<Integer> pids) {
        StringBuilder request = new StringBuilder("01");
        for (int pid : pids) {
            request.append(Hex.byteHex(pid));
        }
        ObdResponse r = exchange(request.toString(), normalTimeout(), true);
        Classified c = classify(r, 0x01);
        if (c.error != null) {
            countFailure(c);
            return ObdResult.failure(c.error, c.nrc, c.failures);
        }
        List<DecodedValue> values = new ArrayList<>();
        List<EcuFailure> failures = new ArrayList<>(c.failures);
        for (EcuMessage m : c.positives) {
            PidDecoder.Result d = decoder.decodeService01(m);
            if (d.isMalformed()) {
                failures.add(new EcuFailure(m.ecu(), ObdError.MALFORMED_RESPONSE, -1, -1, d.malformedReason()));
            }
            for (DecodedValue v : d.values()) {
                if (pids.contains(v.pid())) {
                    values.add(v);
                }
            }
        }
        if (values.isEmpty()) {
            ObdError e = failures.isEmpty() ? ObdError.NO_DATA : ObdError.MALFORMED_RESPONSE;
            countOutcome(e);
            return ObdResult.failure(e, -1, failures);
        }
        if (timing == LinkOptions.AdaptiveTiming.APP && r.reply != null) {
            appTiming.onAnswer(r.reply.elapsedMillis());
        }
        countOutcome(null);
        return ObdResult.ok(values, failures);
    }

    private void markAnswered(int pid) {
        answeredPids.add(pid);
        pidFailures.remove(pid);
    }

    private void markFailed(int pid, ObdError error) {
        if (error == ObdError.NO_DATA && timing == LinkOptions.AdaptiveTiming.APP && answeredPids.contains(pid)) {
            appTiming.onNoDataAfterAnswer(); // quirk Q-10
        }
        Integer count = pidFailures.get(pid);
        int n = count == null ? 1 : count + 1;
        pidFailures.put(pid, n);
        if (n >= options.dataDisableMax()) {
            suspendedPids.add(pid);
            log.debug(String.format(java.util.Locale.ROOT, "PID %02X unavailable after %d failures", pid, n));
        }
    }

    // ---- supported numbers -----------------------------------------------------------------

    /**
     * Supported PIDs (Service 01), MIDs (06), TIDs (08) or INFOTYPEs (09), per ECU, walking the
     * ranges 00, 20, ... E0 while the last bit of a range is set (spec 5.1). A later range that
     * fails is reported in {@link ObdResult#ecuFailures()} and the ranges before it are kept. While
     * no vehicle was reached on this connection the vehicle is detected first, as by
     * {@link #connectVehicle}. PIDs that come from that detection, or from a re-initialisation on
     * the way (spec 9), are returned with the failures of the walk that read them.
     */
    public synchronized ObdResult<SupportedPids> discoverSupported(int service) {
        if (service == 0x02) {
            return discoverFreezeFrameSupported(0);
        }
        return discover(service, -1);
    }

    /** Supported PIDs of one freeze frame ({@code 02 00 frame}, spec 5.3). */
    public synchronized ObdResult<SupportedPids> discoverFreezeFrameSupported(int frame) {
        return discover(0x02, frame);
    }

    private ObdResult<SupportedPids> discover(int service, int frame) {
        if (neverReached()) {
            InitResult found = connectVehicle();
            if (!found.vehicleConnected()) {
                return ObdResult.failure(found.error());
            }
            if (cancelled()) { // a re-initialisation on the way found the vehicle all the same
                return ObdResult.failure(ObdError.CANCELLED);
            }
            if (service == 0x01) {
                return ObdResult.ok(found.supportedPids(), found.walkFailures()); // the detection just asked for them
            }
        }
        SupportedPids sp = new SupportedPids();
        List<EcuFailure> failures = new ArrayList<>();
        if (service == 0x09 && isVehicleInfoKnownMissing()) {
            return ObdResult.failure(noVehicleInfo.error, noVehicleInfo.nrc, noVehicleInfo.failures);
        }
        ObdResponse r = service == 0x01
                ? askSupported01() : exchange(rangeRequest(service, 0x00, frame), normalTimeout(), true);
        Classified c = classify(r, service);
        failures.addAll(c.failures);
        if (c.error != null) {
            if (service == 0x09) {
                noteVehicleInfoRefused(c);
            }
            countFailure(c);
            return ObdResult.failure(c.error, c.nrc, failures);
        }
        addBitmaps(sp, c.positives, service, 0x00);
        InitResult reinitBefore = reinitResult;
        walk(service, frame, sp, 0x00, failures);
        if (cancelled()) {
            return ObdResult.failure(ObdError.CANCELLED, -1, failures); // not all ranges were read
        }
        if (sp.isEmpty()) {
            return ObdResult.failure(ObdError.MALFORMED_RESPONSE, -1, failures);
        }
        if (service == 0x01) {
            if (reinitResult != reinitBefore) {
                // The adapter was initialised again on the way: the result of that run stands (spec 9).
                if (!reinitResult.vehicleConnected()) {
                    return ObdResult.failure(reinitResult.error());
                }
                sp = reinitResult.supportedPids();
                failures.clear();
                failures.addAll(reinitResult.walkFailures());
            } else {
                setSupported01(sp);
            }
        }
        countOutcome(null);
        return ObdResult.ok(sp, failures);
    }

    /** {@code 0100}: no ECU answering this one means that no ECU answers at all. */
    private ObdResponse askSupported01() {
        ObdResponse r = exchange("0100", normalTimeout(), true);
        if (r.error == ObdError.NO_DATA || r.error == ObdError.NO_VEHICLE_BUS || r.error == ObdError.BUS_INIT_FAILED) {
            vehicleSilent();
        }
        return r;
    }

    private void vehicleSilent() {
        if (state == LinkState.VEHICLE_CONNECTED || state == LinkState.ECU_SELECTED) {
            log.debug("no ECU answers any more");
            setState(LinkState.NO_VEHICLE_DATA);
        }
    }

    /** One more request in a row that could not reach the vehicle bus (spec 9). */
    private void countNoBus() {
        if (++consecutiveNoBus >= options.dataDisableMax()) {
            vehicleSilent();
        }
    }

    /**
     * True if a detection that failed this way after CAN ERROR reached no ECU. Not so when an ECU
     * did answer, or when the call was cancelled, the link lost or the adapter reset meanwhile.
     */
    private static boolean leavesBusUnreachable(ObdError detection) {
        switch (detection) {
            case BUS_ERROR:
            case NO_VEHICLE_BUS:
            case BUS_INIT_FAILED:
            case NO_DATA:
            case TIMEOUT:
                return true;
            default:
                return false;
        }
    }

    /** An ECU answered: a vehicle that was connected before and fell silent is back. */
    private void vehicleAnswered() {
        consecutiveNoBus = 0;
        if (state == LinkState.NO_VEHICLE_DATA && vehicleReached) {
            setState(selectedEcu == EcuMessage.UNKNOWN_ECU ? LinkState.VEHICLE_CONNECTED : LinkState.ECU_SELECTED);
        }
    }

    /**
     * Walks the ranges after {@code fromBase}; true if every announced range was read. The walk
     * ends at a range that fails, NO DATA included, since the range before announced it. That
     * range is added to {@code failures} ("02 20: BUS_ERROR"), unless an ECU's own failure is.
     */
    private boolean walk(int service, int frame, SupportedPids sp, int fromBase, List<EcuFailure> failures) {
        int base = fromBase;
        while (base < 0xE0 && sp.isSupported(base + 0x20)) {
            base += 0x20;
            ObdResponse r = exchange(rangeRequest(service, base, frame), normalTimeout(), true);
            Classified c = classify(r, service);
            failures.addAll(c.failures);
            if (c.error != null) {
                if (c.failures.isEmpty()) {
                    failures.add(requestFailure(service, base, c.error, c.nrc));
                }
                return false;
            }
            if (!addBitmaps(sp, c.positives, service, base)) {
                failures.add(requestFailure(service, base, ObdError.MALFORMED_RESPONSE, -1));
                return false;
            }
        }
        return true;
    }

    /**
     * {@code 01 base}; {@code 02 base frame}; on K-line and J1850 Service 08 carries five data
     * bytes, zero here ({@code 08 00 00 00 00 00 00}) [J1979].
     */
    private String rangeRequest(int service, int base, int frame) {
        String s = Hex.byteHex(service) + Hex.byteHex(base);
        if (service == 0x02) {
            return s + Hex.byteHex(Math.max(0, frame));
        }
        if (service == 0x08 && protocol != null && !protocol.isCan()) {
            return s + NON_CAN_SERVICE_08_DATA;
        }
        return s;
    }

    /**
     * Adds every {@code 4x base bitmap} message. A 6-byte message holds the bitmap at bytes
     * 2–5; a 7-byte one has a frame, message-number or component byte first (Service 02,
     * non-CAN 06 and 09). Service 08 on K-line and J1850 has its fill byte last [J1979].
     */
    private static boolean addBitmaps(SupportedPids sp, List<EcuMessage> positives, int service, int base) {
        boolean any = false;
        for (EcuMessage m : positives) {
            int[] p = m.payload();
            if (p.length < 6 || p[1] != base) {
                continue;
            }
            int[] bitmap = p.length >= 7 && service != 0x08 ? Hex.slice(p, 3, 7) : Hex.slice(p, 2, 6);
            sp.add(m.ecu(), base, bitmap);
            any = true;
        }
        return any;
    }

    // ---- Service 02 --------------------------------------------------------------------------

    /** Reads one PID of one freeze frame ({@code 02 pid frame}, spec 5.3). */
    public synchronized ObdResult<List<DecodedValue>> readFreezeFrame(int pid, int frame) {
        if (pid < 0 || pid > 0xFF || frame < 0 || frame > 0xFF) {
            throw new IllegalArgumentException("PID and frame must be 0x00-0xFF");
        }
        ObdResponse r = exchange("02" + Hex.byteHex(pid) + Hex.byteHex(frame), normalTimeout(), true);
        Classified c = classify(r, 0x02);
        if (c.error != null) {
            countFailure(c);
            return ObdResult.failure(c.error, c.nrc, c.failures);
        }
        List<DecodedValue> values = new ArrayList<>();
        List<EcuFailure> failures = new ArrayList<>(c.failures);
        for (EcuMessage m : c.positives) {
            PidDecoder.Result d = decoder.decodeService02(m, frame);
            if (d.isMalformed()) {
                failures.add(new EcuFailure(m.ecu(), ObdError.MALFORMED_RESPONSE, -1, -1, d.malformedReason()));
            }
            for (DecodedValue v : d.values()) {
                if (v.pid() == pid) {
                    values.add(v);
                }
            }
        }
        if (values.isEmpty()) {
            countOutcome(ObdError.MALFORMED_RESPONSE);
            return ObdResult.failure(ObdError.MALFORMED_RESPONSE, -1, failures);
        }
        countOutcome(null);
        return ObdResult.ok(values, failures);
    }

    /**
     * Snapshots a freeze frame: the DTC that stored it ({@code 02 02 frame}; none means no
     * frame), its supported PIDs, then each PID. A request that fails after the first one is
     * reported in {@link ObdResult#ecuFailures()} and the values that were read are kept. The
     * snapshot is cached (spec 5.3), unless the call was cancelled before it was complete.
     */
    public synchronized ObdResult<FreezeFrame> snapshotFreezeFrame(int frame) {
        ObdResult<List<DecodedValue>> dtcResult = readFreezeFrame(0x02, frame);
        if (!dtcResult.isOk()) {
            return ObdResult.failure(dtcResult.error(), dtcResult.nrc(), dtcResult.ecuFailures());
        }
        Dtc dtc = null;
        for (DecodedValue v : dtcResult.value()) {
            if (v.dtc() != null) {
                dtc = v.dtc();
                break;
            }
        }
        List<DecodedValue> values = new ArrayList<>(dtcResult.value());
        List<EcuFailure> failures = new ArrayList<>(dtcResult.ecuFailures());
        if (dtc != null) {
            ObdResult<SupportedPids> sp = discover(0x02, frame);
            failures.addAll(sp.ecuFailures());
            if (sp.error() == ObdError.CANCELLED) {
                return ObdResult.failure(ObdError.CANCELLED, -1, failures);
            }
            if (sp.isOk()) {
                for (int pid : sp.value().all()) {
                    if (pid % 0x20 == 0 || pid == 0x02) {
                        continue;
                    }
                    ObdResult<List<DecodedValue>> r = readFreezeFrame(pid, frame);
                    if (r.isOk()) {
                        values.addAll(r.value());
                    }
                    failures.addAll(r.ecuFailures());
                    if (r.error() == ObdError.CANCELLED) {
                        return ObdResult.failure(ObdError.CANCELLED, -1, failures);
                    }
                    if (!r.isOk() && r.ecuFailures().isEmpty()) {
                        failures.add(requestFailure(0x02, pid, r));
                    }
                }
            } else if (sp.ecuFailures().isEmpty()) {
                failures.add(requestFailure(0x02, 0x00, sp));
            }
        }
        lastFreezeFrame = new FreezeFrame(frame, dtc, values, clock.nowMillis());
        return ObdResult.ok(lastFreezeFrame, failures);
    }

    // ---- Services 03, 07, 0A, 04 -------------------------------------------------------------

    /** Reads stored (03), pending (07) or permanent (0A) DTCs, headers as they are (spec 7). */
    public ObdResult<List<Dtc>> readDtcs(Dtc.Kind kind) {
        return readDtcs(kind, false);
    }

    /**
     * Reads DTCs. With {@code identifyEcus} the request is sent with headers on, so each DTC
     * carries its ECU address; headers are switched off again afterwards (spec 4.5, C8).
     */
    public synchronized ObdResult<List<Dtc>> readDtcs(Dtc.Kind kind, boolean identifyEcus) {
        if (kind == Dtc.Kind.FREEZE_FRAME) {
            throw new IllegalArgumentException("freeze-frame DTCs come from readFreezeFrame(0x02, frame)");
        }
        String request = Hex.byteHex(kind.service());
        ObdResponse r = identifyEcus ? withHeaders(request) : exchange(request, normalTimeout(), true);
        Classified c = classify(r, kind.service());
        if (c.error != null) {
            countFailure(c);
            return ObdResult.failure(c.error, c.nrc, c.failures);
        }
        List<Dtc> dtcs = new ArrayList<>();
        List<EcuFailure> failures = new ArrayList<>(c.failures);
        Boolean can = protocol == null ? null : protocol.isCan();
        for (EcuMessage m : c.positives) {
            DtcDecoder.Result d = DtcDecoder.decode(m, kind, can);
            if (d.countMismatch()) {
                log.debug("DTC count byte says " + d.declaredCount() + ", received " + d.dtcs().size());
            }
            if (d.malformed()) {
                failures.add(new EcuFailure(m.ecu(), ObdError.MALFORMED_RESPONSE, -1, -1, "half a DTC at the end"));
            }
            dtcs.addAll(d.dtcs());
        }
        countOutcome(null);
        return ObdResult.ok(dtcs, failures);
    }

    /**
     * Clears DTCs (Service 04), only with the user's confirmation. A refusal is reported and
     * never retried automatically. After {@code 44} the caches are cleared and 03, 07, 0A and
     * PID 01 are read again to confirm (spec 7.3).
     */
    public synchronized ClearResult clearDtcs(ClearConfirmation confirmation) {
        if (confirmation == null) {
            throw new IllegalArgumentException("clearing DTCs needs the user's confirmation");
        }
        ObdResponse r = exchange("04", normalTimeout(), false);
        Classified c = classify(r, 0x04);
        if (c.positives.isEmpty()) {
            countFailure(c);
            if (c.error == ObdError.NEGATIVE_RESPONSE) {
                return new ClearResult(ClearResult.Outcome.REFUSED, c.nrc, null, null, null);
            }
            return new ClearResult(ClearResult.Outcome.FAILED, -1, c.error, null, null);
        }
        countOutcome(null);
        lastFreezeFrame = null;
        List<Dtc> remaining = new ArrayList<>();
        List<Dtc.Kind> kinds = new ArrayList<>();
        kinds.add(Dtc.Kind.STORED);
        kinds.add(Dtc.Kind.PENDING);
        if (protocol == null || protocol.isCan()) {
            kinds.add(Dtc.Kind.PERMANENT);
        }
        for (Dtc.Kind kind : kinds) {
            ObdResult<List<Dtc>> d = readDtcs(kind, false);
            if (d.isOk()) {
                remaining.addAll(d.value());
            }
        }
        ObdResult<List<DecodedValue>> monitor = readCurrent(0x01);
        return new ClearResult(ClearResult.Outcome.ACCEPTED, -1, null, remaining,
                monitor.isOk() ? monitor.value() : null);
    }

    // ---- Service 06 --------------------------------------------------------------------------

    /** Reads the results of one OBDMID (CAN) or TID (K-line, J1850), headers as they are. */
    public ObdResult<List<MonitorTest>> readMonitorTests(int number) {
        return readMonitorTests(number, false);
    }

    /**
     * Reads on-board monitor test results (Service 06, spec 5, C11): {@code 06 mid} on CAN,
     * where one MID answers with every test of that monitor; {@code 06 tid} on K-line and
     * J1850. With {@code identifyEcus} headers are on for the request, so each result carries
     * its ECU address, and off again afterwards.
     *
     * @param number the OBDMID on CAN, the TID otherwise; not a bitmap number (00, 20, ... E0),
     *               which {@link #discoverSupported(int) discoverSupported(0x06)} reads
     */
    public synchronized ObdResult<List<MonitorTest>> readMonitorTests(int number, boolean identifyEcus) {
        if (number <= 0 || number > 0xFF || number % 0x20 == 0) {
            throw new IllegalArgumentException("MID/TID must be 01-FF and not a bitmap number (00, 20, ... E0)");
        }
        String request = "06" + Hex.byteHex(number);
        ObdResponse r = identifyEcus ? withHeaders(request) : exchange(request, normalTimeout(), true);
        Classified c = classify(r, 0x06);
        if (c.error != null) {
            countFailure(c);
            return ObdResult.failure(c.error, c.nrc, c.failures);
        }
        Boolean can = protocol == null ? null : protocol.isCan();
        MonitorTestTable table = testTable();
        List<MonitorTest> tests = new ArrayList<>();
        List<EcuFailure> failures = new ArrayList<>(c.failures);
        for (EcuMessage m : c.positives) {
            if (m.length() < 2 || m.byteAt(1) != number) {
                log.debug("ignoring a Service 06 reply for another MID/TID: " + m);
                continue;
            }
            MonitorTestDecoder.Result d = MonitorTestDecoder.decode(m, can, table);
            if (d.isMalformed()) {
                failures.add(new EcuFailure(m.ecu(), ObdError.MALFORMED_RESPONSE, -1, -1, d.malformedReason()));
            }
            tests.addAll(d.tests());
        }
        if (tests.isEmpty()) {
            countOutcome(ObdError.MALFORMED_RESPONSE);
            return ObdResult.failure(ObdError.MALFORMED_RESPONSE, -1, failures);
        }
        countOutcome(null);
        return ObdResult.ok(tests, failures);
    }

    /**
     * Discovers the supported MIDs (TIDs on K-line and J1850) and reads each one's results
     * (C11). A number that fails is reported in {@link ObdResult#ecuFailures()} and the rest
     * are still read; discovery failing, the link being lost or the call being cancelled
     * fails the whole call.
     */
    public synchronized ObdResult<List<MonitorTest>> readAllMonitorTests(boolean identifyEcus) {
        ObdResult<SupportedPids> sp = discover(0x06, -1);
        if (!sp.isOk()) {
            return ObdResult.failure(sp.error(), sp.nrc(), sp.ecuFailures());
        }
        List<MonitorTest> tests = new ArrayList<>();
        List<EcuFailure> failures = new ArrayList<>(sp.ecuFailures());
        for (int number : sp.value().all()) {
            if (number % 0x20 == 0) {
                continue;
            }
            ObdResult<List<MonitorTest>> r = readMonitorTests(number, identifyEcus);
            failures.addAll(r.ecuFailures());
            if (r.isOk()) {
                tests.addAll(r.value());
            } else if (r.error() == ObdError.LINK_LOST || r.error() == ObdError.CANCELLED) {
                return ObdResult.failure(r.error(), -1, failures);
            } else if (r.ecuFailures().isEmpty()) {
                failures.add(requestFailure(0x06, number, r));
            }
        }
        return ObdResult.ok(tests, failures);
    }

    /** One request of several that failed as a whole; the detail names it ("06 05: BUS_ERROR"). */
    private static EcuFailure requestFailure(int service, int number, ObdResult<?> r) {
        return requestFailure(service, number, r.error(), r.nrc());
    }

    private static EcuFailure requestFailure(int service, int number, ObdError error, int nrc) {
        return new EcuFailure(EcuMessage.UNKNOWN_ECU, error, service, nrc,
                Hex.byteHex(service) + " " + Hex.byteHex(number) + ": " + error);
    }

    // ---- Service 08 (listing only) -----------------------------------------------------------

    /**
     * Lists the Service 08 test IDs each ECU supports (C11): the bitmaps at {@code 08 00},
     * {@code 08 20}, ... (spec 5.1), without the bitmap numbers themselves. Listing only: no
     * control test is ever started (spec 5, open question 6).
     */
    public synchronized ObdResult<List<ControlTestId>> readSupportedControlTests() {
        ObdResult<SupportedPids> sp = discover(0x08, -1);
        if (!sp.isOk()) {
            return ObdResult.failure(sp.error(), sp.nrc(), sp.ecuFailures());
        }
        MonitorTestTable table = testTable();
        List<ControlTestId> out = new ArrayList<>();
        for (int ecu : sp.value().sources()) {
            for (int tid : sp.value().forEcu(ecu)) {
                if (tid % 0x20 != 0) {
                    out.add(new ControlTestId(ecu, tid, table.controlTestName(tid)));
                }
            }
        }
        return ObdResult.ok(out, sp.ecuFailures());
    }

    private MonitorTestTable testTable() {
        if (testTable == null) {
            testTable = MonitorTestTable.standard();
        }
        return testTable;
    }

    // ---- Service 09 --------------------------------------------------------------------------

    /** Reads one Service 09 INFOTYPE, headers as they are (spec 8). */
    public ObdResult<List<VehicleInfo>> readVehicleInfo(int infoType) {
        return readVehicleInfo(infoType, false);
    }

    /**
     * Reads one Service 09 INFOTYPE. With {@code identifyEcus} headers are on for the request,
     * so each answer carries its ECU address (spec C13), and off again afterwards.
     */
    public synchronized ObdResult<List<VehicleInfo>> readVehicleInfo(int infoType, boolean identifyEcus) {
        if (isVehicleInfoKnownMissing()) {
            return ObdResult.failure(noVehicleInfo.error, noVehicleInfo.nrc, noVehicleInfo.failures);
        }
        String request = "09" + Hex.byteHex(infoType);
        ObdResponse r = identifyEcus ? withHeaders(request) : exchange(request, normalTimeout(), true);
        Classified c = classify(r, 0x09);
        if (c.error != null) {
            noteVehicleInfoRefused(c);
            countFailure(c);
            return ObdResult.failure(c.error, c.nrc, c.failures);
        }
        List<VehicleInfo> infos = VehicleInfoDecoder.decode(infoType, c.positives,
                protocol == null ? null : protocol.isCan());
        if (infos.isEmpty()) {
            countOutcome(ObdError.MALFORMED_RESPONSE);
            return ObdResult.failure(ObdError.MALFORMED_RESPONSE, -1, c.failures);
        }
        if (infoType == VehicleInfo.VIN) {
            vin = infos;
        }
        countOutcome(null);
        return ObdResult.ok(infos, c.failures);
    }

    /**
     * True when Service 09 already proved missing on this connection: the request is not sent again
     * (spec 8). Not so for a call that ends as lost or cancelled anyway.
     */
    private boolean isVehicleInfoKnownMissing() {
        return noVehicleInfo != null && !isLinkGone() && !cancelled();
    }

    /**
     * Keeps "service not supported" as the answer of the vehicle, if every ECU that answered said so.
     * With one ECU selected only that one was asked, so nothing is kept.
     */
    private void noteVehicleInfoRefused(Classified c) {
        if (selectedEcu != EcuMessage.UNKNOWN_ECU || c.error != ObdError.NEGATIVE_RESPONSE) {
            return;
        }
        for (EcuFailure f : c.failures) {
            if (f.nrc() != ObdError.NRC_SERVICE_NOT_SUPPORTED) {
                return;
            }
        }
        noVehicleInfo = c;
    }

    // ---- multiple ECUs, raw access -----------------------------------------------------------

    /**
     * Addresses one ECU physically (CAN only): {@code ATSH 7E0} and {@code ATCRA 7E8} for
     * 11-bit IDs, {@code ATSH DA xx F1} and {@code ATCRA 18 DA F1 xx} for 29-bit (spec 4.5).
     * The reply filter is optional: an adapter that answers {@code ?} to it, or a setting that
     * disables it, leaves the ECU selected by the header alone. If the filter fails in any other
     * way, or an earlier filter for another ECU is still set, functional addressing is restored
     * and the call fails.
     *
     * @param ecu the ECU address as reported: {@code 0x7E8}–{@code 0x7EF}, or the 29-bit source byte
     */
    public synchronized ObdResult<Integer> selectEcu(int ecu) {
        if (!readyAfterRestart()) {
            return ObdResult.failure(errorOf(restartedStatus()));
        }
        if (protocol == null || !protocol.isCan()) {
            return ObdResult.failure(ObdError.NOT_SUPPORTED);
        }
        String header;
        String filter;
        if (protocol.family() == ElmProtocol.Family.CAN_11) {
            if (ecu < 0x7E8 || ecu > 0x7EF) {
                throw new IllegalArgumentException("11-bit ECU addresses are 7E8-7EF");
            }
            header = "ATSH" + Integer.toHexString(ecu - 8).toUpperCase(java.util.Locale.ROOT);
            filter = "ATCRA" + Integer.toHexString(ecu).toUpperCase(java.util.Locale.ROOT);
        } else {
            header = "ATSHDA" + Hex.byteHex(ecu) + "F1";
            filter = "ATCRA18DAF1" + Hex.byteHex(ecu);
        }
        int before = selectedEcu;
        ElmReply h = send(header, AT_TIMEOUT_MILLIS);
        if (!h.isOk()) {
            return ObdResult.failure(errorOf(h.status()));
        }
        selectedEcu = ecu;
        ElmReply f = send(filter, AT_TIMEOUT_MILLIS);
        boolean noFilterCommand = f.status() == ElmStatus.UNKNOWN_COMMAND;
        if (f.isOk()) {
            replyFilterSet = true;
        } else if (!noFilterCommand || replyFilterSet) {
            if (!noFilterCommand) {
                replyFilterSet = true; // no clear answer: the adapter may have set it
            }
            restoreFunctionalAddressing();
            if (selectedEcu != before) {
                publishSelection();
            }
            return ObdResult.failure(errorOf(f.status()));
        }
        consecutiveResets = 0;
        publishSelection();
        return ObdResult.ok(ecu);
    }

    /**
     * Back to functional addressing: {@code ATCRA} (no argument; {@code ATAR} on an adapter that
     * does not know that form), then {@code ATSH 7DF} (or {@code DB 33 F1}). If either step
     * fails, the ECU that was selected still is.
     */
    public synchronized ObdResult<Integer> selectAllEcus() {
        if (!readyAfterRestart()) {
            return ObdResult.failure(errorOf(restartedStatus()));
        }
        if (protocol == null || !protocol.isCan()) {
            return ObdResult.failure(ObdError.NOT_SUPPORTED);
        }
        ElmReply r = restoreFunctionalAddressing();
        if (!r.isOk()) {
            return ObdResult.failure(errorOf(r.status())); // nothing to publish: the selection stands
        }
        consecutiveResets = 0;
        publishSelection();
        return ObdResult.ok(EcuMessage.UNKNOWN_ECU);
    }

    /**
     * Clears the reply filter, then sets the functional header. The filter goes first, so that a
     * failure at either step leaves an ECU that is still addressed physically, with or without a
     * filter, and never a functional header behind a filter for one ECU. {@code ?} to
     * {@code ATCRA} matters only while a filter is set: an ELM327 before v1.4b takes
     * {@code ATCRA} with an address only, and {@code ATAR} clears the filter there (spec 4.5).
     *
     * @return the reply of the step that failed, or of the header command
     */
    private ElmReply restoreFunctionalAddressing() {
        ElmReply f = send("ATCRA", AT_TIMEOUT_MILLIS);
        if (f.status() == ElmStatus.UNKNOWN_COMMAND && replyFilterSet) {
            f = send("ATAR", AT_TIMEOUT_MILLIS);
        }
        if (f.isOk()) {
            replyFilterSet = false;
        } else if (f.status() != ElmStatus.UNKNOWN_COMMAND || replyFilterSet) {
            return f;
        }
        String header = protocol.family() == ElmProtocol.Family.CAN_11 ? "ATSH7DF" : "ATSHDB33F1";
        ElmReply h = send(header, AT_TIMEOUT_MILLIS);
        if (h.isOk()) {
            selectedEcu = EcuMessage.UNKNOWN_ECU;
        }
        return h;
    }

    /** Makes the state follow {@link #selectedEcu}, unless the vehicle is silent or the link is gone. */
    private void publishSelection() {
        if (state == LinkState.NO_VEHICLE_DATA || isLinkGone()) {
            return; // only the adapter answered, not the vehicle; or nothing answers any more
        }
        setState(selectedEcu == EcuMessage.UNKNOWN_ECU ? LinkState.VEHICLE_CONNECTED : LinkState.ECU_SELECTED);
    }

    /**
     * The physically addressed ECU, or {@link EcuMessage#UNKNOWN_ECU} for all. It is all again
     * after every run of {@link #initialize}, including the ones spec 9 starts by itself.
     */
    public synchronized int selectedEcu() {
        return selectedEcu;
    }

    /**
     * Sends any AT or OBD command and returns the adapter's reply lines, headers included,
     * before decoding (spec C14). The layer's own state (headers, unsupported commands) follows.
     * If the adapter resets itself instead of answering, the reply is {@link ElmStatus#ADAPTER_RESET}
     * and the initialisation runs before the next request (spec 9).
     */
    public synchronized ElmReply raw(String command, long timeoutMillis) {
        if (!readyAfterRestart()) {
            return ElmReply.synthetic(command, restartedStatus());
        }
        ElmReply reply = send(command, timeoutMillis);
        noteCompleted(reply.status());
        return reply;
    }

    /** Closes the transport. The client cannot be used afterwards. */
    public synchronized void close() {
        closeTransport();
        setState(LinkState.DISCONNECTED);
    }

    // ---- plumbing ----------------------------------------------------------------------------

    /** A reply turned into messages, with the adapter-level outcome. */
    private static final class ObdResponse {
        final ObdError error;
        final ElmStatus status;
        final List<EcuMessage> messages;
        final ElmReply reply;

        ObdResponse(ObdError error, ElmStatus status, List<EcuMessage> messages, ElmReply reply) {
            this.error = error;
            this.status = status;
            this.messages = messages;
            this.reply = reply;
        }
    }

    /** Messages sorted into positive answers and per-ECU failures. */
    private static final class Classified {
        final List<EcuMessage> positives = new ArrayList<>();
        final List<EcuFailure> failures = new ArrayList<>();
        ObdError error;
        int nrc = -1;
    }

    private void closeTransport() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            transport.close();
        } catch (IOException e) {
            log.debug("closing the transport failed: " + e.getMessage());
        }
    }

    /** True once the transport has failed or is closed: no command can reach the adapter any more. */
    private boolean isLinkGone() {
        return closed || session.isLinkLost();
    }

    /**
     * Sends one command; records {@code ?} answers and skips disabled or known-unsupported commands.
     * Once the call is cancelled nothing is sent and the reply is {@link ElmStatus#CANCELLED}.
     */
    private ElmReply send(String command, long timeoutMillis) {
        return send(command, timeoutMillis, false);
    }

    /**
     * As {@link #send}, for a command that puts the adapter back as it was after a request: it is
     * sent, and its reply awaited, even when the call was cancelled (spec 4.5).
     */
    private ElmReply sendRestoring(String command, long timeoutMillis) {
        return send(command, timeoutMillis, true);
    }

    private ElmReply send(String command, long timeoutMillis, boolean restoring) {
        if (closed) {
            return ElmReply.synthetic(command, ElmStatus.LINK_LOST);
        }
        String key = Hex.compact(command);
        if (options.isDisabled(command) || unsupported.contains(key)) {
            return ElmReply.synthetic(command, ElmStatus.UNKNOWN_COMMAND);
        }
        ElmReply reply = restoring
                ? session.executeUninterrupted(command, timeoutMillis)
                : session.execute(command, timeoutMillis);
        if (reply.status() == ElmStatus.UNKNOWN_COMMAND) {
            unsupported.add(key);
        } else if (reply.status() == ElmStatus.LINK_LOST) {
            setState(LinkState.LINK_LOST);
        }
        return reply;
    }

    /** One step of {@link #initialize}; null when it was not sent: disabled, or the connection cancelled. */
    private ElmReply initStep(int step, String command) {
        if (options.isDisabled(command)) {
            step(step, command, "skipped");
            return null;
        }
        if (connectCancelled()) {
            return null; // not a step any more: initialize() ends the connection
        }
        ElmReply r = send(command, AT_TIMEOUT_MILLIS);
        step(step, command, outcome(r));
        return r;
    }

    /**
     * Sends an OBD request with the error handling of spec 9: one resend after STOPPED or a
     * timeout; link lost after three timeouts in a row; re-init after an adapter reset
     * ({@link #recoverFromReset}), also one that happened since the last request
     * ({@link #readyAfterRestart});
     * protocol detection once more after CAN ERROR. {@code data_disable_max} replies in a row that
     * the vehicle bus cannot be reached mean {@link LinkState#NO_VEHICLE_DATA} (spec 10); a CAN ERROR
     * is one of them when the new detection fails too.
     *
     * <p>A Service 09 request is the exception: if it gets no reply at all right after a request that
     * an ECU answered, it is not resent, does not count as a timeout, and ends Service 09 for this
     * connection (spec 8).
     */
    private ObdResponse exchange(String request, long timeoutMillis, boolean redetectOnCanError) {
        if (isLinkGone()) {
            return new ObdResponse(ObdError.LINK_LOST, ElmStatus.LINK_LOST, Collections.<EcuMessage>emptyList(), null);
        }
        if (cancelled()) {
            // The call was cancelled (spec C20): nothing more goes out for it, and a pending
            // ATST value stays pending for the next request.
            return new ObdResponse(ObdError.CANCELLED, ElmStatus.CANCELLED, Collections.<EcuMessage>emptyList(), null);
        }
        if (!readyAfterRestart()) {
            return restartedResponse(request);
        }
        if (applyTiming() == ElmStatus.ADAPTER_RESET && !readyAfterRestart()) {
            return restartedResponse(request);
        }
        boolean vehicleInfo = request.startsWith("09");
        // The link and the vehicle worked just now, so a silence is about Service 09 alone (spec 8).
        boolean answering = lastRequestAnswered;
        lastRequestAnswered = false;
        ElmReply reply = send(request,
                vehicleInfo ? Math.max(timeoutMillis, VEHICLE_INFO_TIMEOUT_MILLIS) : timeoutMillis);
        if (reply.status() == ElmStatus.STOPPED || reply.status() == ElmStatus.TIMEOUT) {
            boolean silent = reply.status() == ElmStatus.TIMEOUT && reply.lines().isEmpty() && session.isPromptOwed();
            int restarts = adapterRestarts;
            if (!readyAfterRestart()) { // the banner may come after the timeout
                return restartedResponse(request);
            }
            if (vehicleInfo && answering && silent && adapterRestarts == restarts) {
                log.debug("no reply to " + request + ": Service 09 is not asked again on this connection");
                noVehicleInfo = new Classified();
                noVehicleInfo.error = ObdError.TIMEOUT;
                return new ObdResponse(ObdError.TIMEOUT, ElmStatus.TIMEOUT, Collections.<EcuMessage>emptyList(), reply);
            }
            log.debug("resending " + request + " after " + reply.status());
            reply = send(request, timeoutMillis);
        }
        ElmStatus status = reply.status();
        if (status == ElmStatus.TIMEOUT) {
            if (++consecutiveTimeouts >= MAX_CONSECUTIVE_TIMEOUTS) {
                setState(LinkState.LINK_LOST);
                return new ObdResponse(ObdError.LINK_LOST, status, Collections.<EcuMessage>emptyList(), reply);
            }
        } else if (status != ElmStatus.CANCELLED) {
            consecutiveTimeouts = 0;
        }
        noteCompleted(status);
        if (status == ElmStatus.BUFFER_FULL) {
            pollingSlowed = true;
        }
        if (status == ElmStatus.ADAPTER_RESET && !reinitializing) {
            recoverFromReset();
            return restartedResponse(request);
        }
        if (status == ElmStatus.CAN_ERROR && redetectOnCanError && !reinitializing) {
            log.debug("CAN ERROR on " + request + ": detecting the protocol again");
            int noBus = consecutiveNoBus;
            Classified again = detect();
            if (again.error == null) {
                return exchange(request, timeoutMillis, false);
            }
            if (again.error == ObdError.CANCELLED) {
                return new ObdResponse(ObdError.CANCELLED, ElmStatus.CANCELLED, Collections.<EcuMessage>emptyList(),
                        reply);
            }
            if (leavesBusUnreachable(again.error)) {
                consecutiveNoBus = noBus; // the detection may have counted itself: one request counts once
                countNoBus();
            }
        }
        List<EcuMessage> messages = status == ElmStatus.OK
                ? FrameAssembler.assemble(reply.lines(), session.headersOn(), protocol)
                : Collections.<EcuMessage>emptyList();
        if (status == ElmStatus.UNABLE_TO_CONNECT || status == ElmStatus.BUS_INIT_ERROR) {
            countNoBus();
        } else {
            for (EcuMessage m : messages) {
                if (!m.isMalformed()) {
                    lastRequestAnswered = true;
                    vehicleAnswered();
                    break;
                }
            }
        }
        return new ObdResponse(errorOf(status), status, messages, reply);
    }

    private Classified classify(ObdResponse r, int service) {
        Classified c = new Classified();
        if (r.error != null) {
            c.error = r.error;
            return c;
        }
        EcuFailure firstNegative = null;
        for (EcuMessage m : r.messages) {
            if (m.isMalformed()) {
                c.failures.add(new EcuFailure(m.ecu(), ObdError.MALFORMED_RESPONSE, -1, -1, m.malformedReason()));
            } else if (m.isNegativeResponse()) {
                if (m.negativeResponseCode() == ObdError.NRC_RESPONSE_PENDING) {
                    continue;
                }
                EcuFailure f = new EcuFailure(m.ecu(), ObdError.NEGATIVE_RESPONSE, m.negativeResponseService(),
                        m.negativeResponseCode(), ObdError.describeNrc(m.negativeResponseCode()));
                c.failures.add(f);
                if (firstNegative == null) {
                    firstNegative = f;
                }
            } else if (m.length() > 0 && m.byteAt(0) == service + 0x40) {
                c.positives.add(m);
            } else {
                log.debug("ignoring a reply to another request: " + m);
            }
        }
        if (c.positives.isEmpty()) {
            if (firstNegative != null) {
                c.error = ObdError.NEGATIVE_RESPONSE;
                c.nrc = firstNegative.nrc();
            } else if (!c.failures.isEmpty()) {
                c.error = ObdError.MALFORMED_RESPONSE;
            } else {
                c.error = ObdError.NO_DATA;
            }
        }
        return c;
    }

    private ObdResponse withHeaders(String request) {
        return withHeaders(request, true, false);
    }

    /**
     * @param connecting the request is part of the connect call: when that is cancelled the
     *     transport is closed next, so nothing is sent any more, not even to restore the headers
     */
    private ObdResponse withHeaders(String request, boolean redetectOnCanError, boolean connecting) {
        if (session.headersOn()) {
            return exchange(request, normalTimeout(), redetectOnCanError);
        }
        if (!readyAfterRestart()) {
            return restartedResponse(request);
        }
        ElmReply on = send("ATH1", AT_TIMEOUT_MILLIS);
        if (!on.isOk()) {
            // Without a clear answer the adapter may have switched headers on all the same. A
            // cancelled ATH1 counts only if it went out before the cancel.
            boolean maybeOn = on.status() == ElmStatus.CANCELLED
                    ? session.isPromptOwed() : on.status() != ElmStatus.UNKNOWN_COMMAND;
            if (maybeOn) {
                restoreHeadersOff(connecting);
            }
            return new ObdResponse(errorOf(on.status()), on.status(), Collections.<EcuMessage>emptyList(), on);
        }
        try {
            return exchange(request, normalTimeout(), redetectOnCanError);
        } finally {
            // Always, on success, failure or cancellation (spec 4.5).
            restoreHeadersOff(connecting);
        }
    }

    private void restoreHeadersOff(boolean connecting) {
        if (connecting && connectCancelled()) {
            return;
        }
        sendRestoring("ATH0", AT_TIMEOUT_MILLIS);
    }

    /** Sends a pending {@code ATST} value; the status of its reply, or null if there was none to send. */
    private ElmStatus applyTiming() {
        if (timing != LinkOptions.AdaptiveTiming.APP) {
            return null;
        }
        int value = appTiming.takePending();
        return value < 0 ? null : send("ATST" + Hex.byteHex(value), AT_TIMEOUT_MILLIS).status();
    }

    private long normalTimeout() {
        long adapter = timing == LinkOptions.AdaptiveTiming.APP
                ? appTiming.adapterTimeoutMillis() : DEFAULT_ADAPTER_TIMEOUT_MILLIS;
        return adapter + APP_MARGIN_MILLIS;
    }

    /** {@link #countOutcome} for a failed request, which ends as cancelled if it was during the re-init. */
    private void countFailure(Classified c) {
        InitResult before = reinitResult;
        countOutcome(c.error);
        if (reinitResult != before && cancelled()) {
            c.error = ObdError.CANCELLED;
            c.nrc = -1;
        }
    }

    /** Setting {@code elm_reset_on_nrc}: re-init after that many bus errors, timeouts or refusals in a row. */
    private void countOutcome(ObdError error) {
        int limit = options.resetOnErrorCount();
        if (limit <= 0 || reinitializing) {
            return;
        }
        if (error == ObdError.BUS_ERROR || error == ObdError.TIMEOUT || error == ObdError.NEGATIVE_RESPONSE) {
            if (++consecutiveErrors >= limit) {
                consecutiveErrors = 0;
                log.debug("re-initialising after " + limit + " errors in a row");
                reinitialize();
            }
        } else if (error == null) {
            consecutiveErrors = 0;
        }
    }

    /**
     * To be called before a request goes out: if the adapter restarted by itself since its last
     * initialisation, it is back on its defaults, and the initialisation runs again first (spec 9).
     *
     * @return false when the request must not be sent after that, because it was meant for what the
     *     restart ended (one selected ECU, headers on), or because no vehicle is connected now, or
     *     the link was given up, or the call was cancelled meanwhile
     */
    private boolean readyAfterRestart() {
        if (reinitializing || isLinkGone() || cancelled() || !session.restartSeen()) {
            return true;
        }
        boolean settingsNeeded = selectedEcu != EcuMessage.UNKNOWN_ECU || session.headersOn();
        do {
            recoverFromReset();
            // Seen again: it also reset itself during steps 11-13 of the new initialisation.
        } while (!isLinkGone() && !cancelled() && session.restartSeen());
        return !settingsNeeded && state == LinkState.VEHICLE_CONNECTED && !cancelled();
    }

    /**
     * The adapter reset itself: one new initialisation. If it had reset before and has not completed
     * a request since, another one would only go round in circles: the link counts as lost.
     */
    private void recoverFromReset() {
        if (isLinkGone()) {
            return;
        }
        if (++consecutiveResets >= MAX_CONSECUTIVE_RESETS) {
            log.debug("the adapter keeps resetting itself: giving up the link");
            setState(LinkState.LINK_LOST);
            return;
        }
        log.debug("the adapter reset itself: initialising it again");
        adapterRestarts++;
        reinitialize();
    }

    /**
     * Ends a run of adapter resets if the adapter completed a request with this status, data or a
     * word such as {@code NO DATA}. The requests of a re-initialisation do not count: they succeed
     * in every round of a loop.
     */
    private void noteCompleted(ElmStatus status) {
        if (!reinitializing && status != ElmStatus.ADAPTER_RESET && status != ElmStatus.TIMEOUT
                && !status.isLinkFailure()) {
            consecutiveResets = 0;
        }
    }

    /** The answer to a request that the adapter's restart ended, or kept from being sent. */
    private ObdResponse restartedResponse(String request) {
        ElmStatus status = restartedStatus();
        return new ObdResponse(errorOf(status), status, Collections.<EcuMessage>emptyList(),
                ElmReply.synthetic(request, status));
    }

    /** How such a request ends: cancelled, if it was cancelled while the adapter was initialised again. */
    private ElmStatus restartedStatus() {
        return cancelled() ? ElmStatus.CANCELLED : ElmStatus.ADAPTER_RESET;
    }

    /**
     * Runs the initialisation inside another request on an open link. Cancelling that request does
     * not stop it halfway, which would leave the adapter reset but without its settings: the
     * interrupt is held back and is on the thread again afterwards (spec 12). Only a cancelled
     * connect call ends it, together with the connection.
     */
    private void reinitialize() {
        if (isLinkGone()) {
            return;
        }
        reinitializing = true;
        if (!connectCall) {
            session.holdInterrupts();
        }
        try {
            reinitResult = runInitialization();
        } finally {
            reinitializing = false;
            session.releaseInterrupts();
        }
    }

    /** True when the running call was cancelled and is to stop now; not while {@link #reinitialize} holds that back. */
    private boolean cancelled() {
        return (connectCall || !reinitializing) && Thread.currentThread().isInterrupted();
    }

    /** True when the call that is connecting was cancelled (spec 12): its thread is interrupted. */
    private boolean connectCancelled() {
        return connectCall && cancelled();
    }

    /** A cancelled connection ends as after {@link #close()}: transport closed, nothing more sent. */
    private InitResult cancelledResult() {
        setState(LinkState.DISCONNECTED);
        return new InitResult(LinkState.DISCONNECTED, ObdError.CANCELLED, null, null, null);
    }

    private InitResult linkLostResult() {
        setState(LinkState.LINK_LOST);
        return new InitResult(LinkState.LINK_LOST, ObdError.LINK_LOST, adapterReady ? adapterInfo() : null, null, null);
    }

    /** The states without a link close the transport first, so a listener may connect again at once. */
    private void setState(LinkState next) {
        if (next == LinkState.LINK_LOST || next == LinkState.DISCONNECTED) {
            closeTransport();
        }
        LinkState previous = state;
        if (previous == next) {
            return;
        }
        state = next;
        for (LinkListener l : listeners) {
            l.onStateChanged(previous, next);
        }
    }

    private void step(int step, String command, String outcome) {
        for (LinkListener l : listeners) {
            l.onInitStep(step, command, outcome);
        }
    }

    private static String vinText(List<VehicleInfo> infos) {
        if (infos != null) {
            for (VehicleInfo i : infos) {
                if (i.text() != null && !i.text().trim().isEmpty()) {
                    return i.text();
                }
            }
        }
        return null;
    }

    private static String banner(ElmReply reply) {
        for (String line : reply.lines()) {
            if (line.toUpperCase(java.util.Locale.ROOT).startsWith("ELM")) {
                return line;
            }
        }
        return reply.firstLine();
    }

    private static String outcome(ElmReply reply) {
        return outcome(reply.status());
    }

    private static String outcome(ElmStatus status) {
        switch (status) {
            case OK:
                return "ok";
            case UNKNOWN_COMMAND:
                return "unsupported";
            default:
                return status.name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    static ObdError errorOf(ElmStatus status) {
        switch (status) {
            case OK:
                return null;
            case UNKNOWN_COMMAND:
                return ObdError.UNSUPPORTED_COMMAND;
            case NO_DATA:
                return ObdError.NO_DATA;
            case UNABLE_TO_CONNECT:
                return ObdError.NO_VEHICLE_BUS;
            case BUS_INIT_ERROR:
                return ObdError.BUS_INIT_FAILED;
            case CAN_ERROR:
            case BUS_ERROR:
                return ObdError.BUS_ERROR;
            case BUFFER_FULL:
                return ObdError.BUFFER_FULL;
            case STOPPED:
                return ObdError.STOPPED;
            case ADAPTER_RESET:
                return ObdError.ADAPTER_RESET;
            case TIMEOUT:
                return ObdError.TIMEOUT;
            case LINK_LOST:
                return ObdError.LINK_LOST;
            case CANCELLED:
            default:
                return ObdError.CANCELLED;
        }
    }
}
