package com.obddroid.connection;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.ConnectivityManager;

import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.obddroid.link.ClearConfirmation;
import com.obddroid.link.ClearResult;
import com.obddroid.link.Clock;
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.LinkCall;
import com.obddroid.link.LinkListener;
import com.obddroid.link.LinkOptions;
import com.obddroid.link.LinkState;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.SupportedPidCache;
import com.obddroid.link.VehicleLink;
import com.obddroid.link.android.BluetoothSppTransport;
import com.obddroid.link.android.TcpTransport;
import com.obddroid.link.android.UsbSerialTransport;
import com.obddroid.link.android.WifiNetwork;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.demo.DemoAdapter;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.poll.PollPlan;
import com.obddroid.link.value.ValueStore;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * {@link ObdLink} over com.obddroid.link: a {@link VehicleLink} on the Android transports of
 * com.obddroid.link.android. Selected by the debug setting {@link ProtocolEngine#NEW}.
 *
 * <p>Connection states follow the transport: {@link ConnectionState#CONNECTED} once it is open
 * and the engine initialises the adapter, {@link ConnectionState#OFFLINE} when it closes or is
 * lost. The engine's own link state goes to {@link Listener#onStatus(String)}. The demo source
 * runs on the same engine but is not an adapter connection, so it reports only statuses.
 */
public final class NewEngineLink extends AbstractObdLink {

    private static final Logger log = Logger.getLogger("NewEngineLink");

    /** Time allowed for a raw adapter command. */
    private static final long RAW_TIMEOUT_MILLIS = 2_000L;

    /** The service the live data screens poll. */
    private static final int SERVICE_01 = 0x01;

    /** User-facing texts, so the link needs no resources (and runs in unit tests). */
    public interface Messages {
        String unableToConnect();

        String connectionLost();

        /** The connection opened, but the adapter never answered. */
        String adapterNotResponding();
    }

    private final Context context;
    private final Messages messages;
    private final VehicleLink link;
    /** Reads the user's custom values while live data is polled; the engine never sends those. */
    private final CustomValuePoller customValues;

    /** Guards {@link #current} together with the connection state it decides. */
    private final Object connectionLock = new Object();
    /** The adapter connection asked for last; null once disconnected. Events of others are dropped. */
    private AdapterConnection current;
    /** How the last connection ended by itself. Written with {@link #connectionLock} held. */
    private volatile ConnectionEnd connectionEnd = ConnectionEnd.NONE;

    /** Guards {@link #starting}, and the order in which a start and a stop reach the engine. */
    private final Object liveDataLock = new Object();
    /** The discovery of a live data start that has not begun polling yet, or null. */
    private LinkCall<ObdResult<SupportedPids>> starting;
    /**
     * Live data was started and has not been stopped, whether or not a vehicle answered the start.
     * Without a plan (the vehicle was silent, or the engine dropped the plan with the connection
     * it was made for) the next vehicle to answer gets one ({@link #resumeLiveData}). Guarded by
     * {@link #liveDataLock}.
     */
    private boolean wanted;
    /** The custom values last set, selected or not. Guarded by {@link #liveDataLock}. */
    private List<CustomValue> allCustomValues = Collections.emptyList();
    /** The selection live data was last started with. Guarded by {@link #liveDataLock}. */
    private LiveSelection planned = LiveSelection.all();
    /**
     * The PIDs the screen that started live data last needs, chosen or not; empty for a plain
     * start and once stopped. Guarded by {@link #liveDataLock}.
     */
    private Set<Integer> needed = Collections.emptySet();

    /** The log names the unread part of the supported PIDs once per connection, not at every start. */
    private final AtomicBoolean unreadPidsLogged = new AtomicBoolean();

    private volatile boolean demo;
    private volatile String adapterId;
    private volatile Supplier<LinkOptions> options = LinkOptions::defaults;
    private volatile Supplier<LiveSelection> selection = LiveSelection::all;
    private volatile IntSupplier usbSpeed = () -> 0;

    private final LinkListener engineListener = new LinkListener() {
        @Override
        public void onStateChanged(LinkState previous, LinkState current) {
            onEngineState(current);
        }

        @Override
        public void onInitStep(int step, String command, String outcome) {
            log.fine("init step " + step + " " + command + ": " + outcome);
        }
    };

    /**
     * @param context  any context, for system services; null in unit tests (no Bluetooth or USB)
     * @param dispatch where listeners and callbacks run (the main thread in the app)
     */
    public NewEngineLink(Context context, Executor dispatch, Messages messages) {
        this(context, dispatch, messages, PidTable.standard(), null);
    }

    /** As above, filling the given store (the app's shared one, {@link LinkService#values()}). */
    public NewEngineLink(Context context, Executor dispatch, ValueStore store, Messages messages) {
        this(context, dispatch, messages, PidTable.standard(), store);
    }

    NewEngineLink(Context context, Executor dispatch, Messages messages, PidTable table) {
        this(context, dispatch, messages, table, null);
    }

    private NewEngineLink(Context context, Executor dispatch, Messages messages, PidTable table, ValueStore values) {
        super(dispatch);
        this.context = context == null ? null : context.getApplicationContext();
        this.messages = messages;
        ValueStore store = values != null ? values : new ValueStore(table, Clock.SYSTEM);
        SupportedPidCache cache = new SupportedPidCache(SupportedPidCache.memoryStorage(), Clock.SYSTEM);
        this.link = new VehicleLink(store, cache, Clock.SYSTEM, table, null);
        this.customValues = new CustomValuePoller(link, store, Clock.SYSTEM,
                () -> currentOptions().dataDisableMax());
        this.link.addListener(engineListener);
    }

    /**
     * Where adapter connections take their settings from, asked at each connection (the app's
     * settings, com.obddroid.legacybridge.LinkSettings). The demo always runs on the defaults.
     */
    public void setOptions(Supplier<LinkOptions> source) {
        this.options = source != null ? source : LinkOptions::defaults;
    }

    /**
     * Where a live data start takes the values to read from, asked at each start (the setting
     * "Values to read", {@link LiveSelection#load}). Without a source every value is read.
     */
    public void setLiveSelection(Supplier<LiveSelection> source) {
        this.selection = source != null ? source : LiveSelection::all;
    }

    /**
     * Where a USB connection takes the serial speed to try first from, asked at each connection
     * (the adapter picker's "Serial speed", {@code comm_baudrate}). Without a source, or with 0,
     * only the usual speeds are tried (spec 3.3).
     */
    public void setUsbSpeed(IntSupplier source) {
        this.usbSpeed = source != null ? source : () -> 0;
    }

    /** The engine underneath, for callers moved onto it directly. */
    public VehicleLink vehicleLink() {
        return link;
    }

    @Override
    public ProtocolEngine engine() {
        return ProtocolEngine.NEW;
    }

    @Override
    public ConnectionEnd connectionEnd() {
        return connectionEnd;
    }

    @Override
    public String adapterId() {
        return adapterId;
    }

    @Override
    public boolean isDemoRunning() {
        return demo;
    }

    // ---- connection lifecycle ----------------------------------------------------------------

    @Override
    public void connectBluetooth(BluetoothDevice device, boolean secure) {
        // "secure" is the picker's secure Bluetooth switch. The secure RFCOMM socket is always tried
        // first (spec 3.1); off, the default, allows one insecure retry; on, there is no retry.
        BluetoothAdapter adapter = null;
        if (context != null) {
            BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            adapter = bm != null ? bm.getAdapter() : null;
        }
        final BluetoothAdapter bt = adapter;
        String address = device != null ? device.getAddress() : null;
        open(ConnectionMedium.BLUETOOTH, bluetoothName(device), address,
                BluetoothSppTransport.opener(bt, device, secure));
    }

    @Override
    public void connectUsb(UsbSerialPort port) {
        UsbDevice device = port != null ? port.getDriver().getDevice() : null;
        UsbManager manager = context != null ? (UsbManager) context.getSystemService(Context.USB_SERVICE) : null;
        String name = device != null && device.getProductName() != null ? device.getProductName() : "USB";
        String id = device != null
                ? UsbSerialTransport.adapterId(device.getVendorId(), device.getProductId(), usbSerial(device))
                : null;
        open(ConnectionMedium.USB, name, id, () -> {
            if (manager == null || device == null) {
                throw new IOException("no USB device");
            }
            return UsbSerialTransport.open(manager, device, Clock.SYSTEM, currentUsbSpeed());
        });
    }

    @Override
    public void connectNetwork(String host, int port) {
        ConnectivityManager networks = context != null
                ? (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE) : null;
        open(ConnectionMedium.NETWORK, host + ":" + port, TcpTransport.adapterId(host, port),
                TcpTransport.opener(() -> WifiNetwork.socketFactory(networks), host, port));
    }

    private void open(ConnectionMedium medium, String name, String adapterId, VehicleLink.TransportOpener opener) {
        stopDemoQuietly();
        setMedium(medium);
        LinkOptions settings = currentOptions();
        AdapterConnection connection = new AdapterConnection(name);
        synchronized (connectionLock) {
            unreadPidsLogged.set(false);
            this.adapterId = adapterId;
            link.connect(opener, settings, adapterId, connection);
            current = connection;
            connectionEnd = ConnectionEnd.NONE;
            // Now, not when the engine gets to it: the user can already disconnect it.
            setState(ConnectionState.CONNECTING);
        }
    }

    private LinkOptions currentOptions() {
        try {
            LinkOptions o = options.get();
            return o != null ? o : LinkOptions.defaults();
        } catch (RuntimeException e) {
            log.warning("adapter settings unreadable, using defaults: " + e);
            return LinkOptions.defaults();
        }
    }

    /** The speed the user chose for USB adapters, or 0 for none. */
    int currentUsbSpeed() {
        try {
            return Math.max(0, usbSpeed.getAsInt());
        } catch (RuntimeException e) {
            log.warning("USB serial speed unreadable, probing the usual speeds: " + e);
            return 0;
        }
    }

    private LiveSelection currentSelection() {
        try {
            LiveSelection chosen = selection.get();
            return chosen != null ? chosen : LiveSelection.all();
        } catch (RuntimeException e) {
            log.warning("values to read unreadable, reading all: " + e);
            return LiveSelection.all();
        }
    }

    @Override
    public void disconnect() {
        synchronized (connectionLock) {
            link.disconnect();
            current = null;
            ConnectionState s = state();
            if (s == ConnectionState.CONNECTING || s == ConnectionState.CONNECTED) {
                setState(ConnectionState.OFFLINE);
            }
        }
    }

    @Override
    public void initialize() {
        // VehicleLink.connect already ran the initialisation sequence (spec 4.2).
    }

    @Override
    public void sleep() {
        synchronized (liveDataLock) {
            cancelStart();
            wanted = false;
            needed = Collections.emptySet();
            customValues.stop();
            link.sleep();
        }
    }

    @Override
    public void startDemo() {
        if (demo) {
            return;
        }
        if (state() == ConnectionState.CONNECTED || state() == ConnectionState.CONNECTING) {
            disconnect();
        }
        demo = true;
        unreadPidsLogged.set(false);
        link.connect(DemoAdapter::create, LinkOptions.defaults(), "demo");
    }

    @Override
    public void stopDemo() {
        stopDemoQuietly();
    }

    private void stopDemoQuietly() {
        if (demo) {
            link.disconnect();
            demo = false;
        }
    }

    // ---- engine events -----------------------------------------------------------------------

    private void onEngineState(LinkState state) {
        fireStatus(state.name());
        if (state == LinkState.VEHICLE_CONNECTED || state == LinkState.ECU_SELECTED) {
            reportEcus(link.supportedPids());
            customValues.vehicleConnected();
            resumeLiveData();
        }
    }

    /** Tells the listeners which ECUs answered; nothing while no address is known. */
    void reportEcus(SupportedPids pids) {
        Set<Integer> known = knownEcus(pids);
        if (!known.isEmpty()) {
            fireEcuAddresses(known);
        }
    }

    /**
     * The ECU addresses in {@code pids}, ascending. Replies read with headers off carry no
     * address; the engine files them under {@link EcuMessage#UNKNOWN_ECU}, which is no ECU and is
     * left out (docs/protocol-spec.md 4.5).
     *
     * @param pids null before the engine has read them
     */
    static Set<Integer> knownEcus(SupportedPids pids) {
        if (pids == null) {
            return Collections.emptySet();
        }
        Set<Integer> known = new TreeSet<>(pids.ecus());
        known.remove(EcuMessage.UNKNOWN_ECU);
        return Collections.unmodifiableSet(known);
    }

    /** Turns the engine states of one adapter connection into the app's, while it is the current one. */
    private final class AdapterConnection implements LinkListener {

        private final String deviceName;

        AdapterConnection(String deviceName) {
            this.deviceName = deviceName;
        }

        @Override
        public void onStateChanged(LinkState previous, LinkState state) {
            synchronized (connectionLock) {
                if (current == this) {
                    report(previous, state);
                }
            }
        }

        @Override
        public void onInitStep(int step, String command, String outcome) {
            // engineListener logs the steps
        }

        private void report(LinkState previous, LinkState state) {
            ConnectionState before = state();
            switch (state) {
                case CONNECTING:
                    break; // open() reported it
                case DISCONNECTED:
                case LINK_LOST:
                    if (before != ConnectionState.CONNECTING && before != ConnectionState.CONNECTED) {
                        break; // reported already
                    }
                    ConnectionEnd end = endOf(previous, state, before);
                    connectionEnd = end; // first, so whoever sees OFFLINE can read it
                    setState(ConnectionState.OFFLINE);
                    fireMessage(message(end));
                    break;
                default:
                    // The transport is open: the adapter is initialising or talking to the vehicle.
                    if (before != ConnectionState.CONNECTED) {
                        fireDeviceName(deviceName);
                        setState(ConnectionState.CONNECTED);
                    }
                    break;
            }
        }

        private ConnectionEnd endOf(LinkState previous, LinkState state, ConnectionState before) {
            if (previous == LinkState.ADAPTER_INIT && state == LinkState.DISCONNECTED) {
                return ConnectionEnd.ADAPTER_SILENT;
            }
            return before == ConnectionState.CONNECTING ? ConnectionEnd.NEVER_OPENED : ConnectionEnd.LOST;
        }

        private String message(ConnectionEnd end) {
            switch (end) {
                case NEVER_OPENED:
                    return messages.unableToConnect();
                case ADAPTER_SILENT:
                    return messages.adapterNotResponding();
                default:
                    return messages.connectionLost();
            }
        }
    }

    // ---- requests ----------------------------------------------------------------------------

    /**
     * Polls the supported PIDs the user chose to read ({@link #setLiveSelection}), and reads the
     * chosen custom values. The choice is read now, so a changed setting counts from the next
     * start (the live data screen starts again whenever it comes to the front). PIDs a feature
     * screen asked for with its own start are dropped.
     */
    @Override
    public void startLiveData() {
        startLiveData(Collections.<Integer>emptySet());
    }

    /**
     * As {@link #startLiveData()}, and polls the supported PIDs among {@code neededPids} as well,
     * chosen or not: a feature screen gets the values it works with whatever "Values to read"
     * says (docs/protocol-spec.md 11). They hold for this start, and for the next vehicle if the
     * connection is lost meanwhile; the next start or stop drops them.
     *
     * <p>If no vehicle answers now, live data starts when one does, unless it is stopped first. If
     * the adapter resets itself instead of answering, the vehicle is asked once more.
     */
    @Override
    public void startLiveData(Set<Integer> neededPids) {
        LiveSelection chosen = currentSelection();
        Set<Integer> needs = neededPids == null || neededPids.isEmpty()
                ? Collections.<Integer>emptySet()
                : Collections.unmodifiableSet(new HashSet<>(neededPids));
        LinkCall<ObdResult<SupportedPids>> discovery;
        synchronized (liveDataLock) {
            cancelStart();
            wanted = true;
            needed = needs;
            discovery = link.discoverSupported(SERVICE_01);
            starting = discovery;
        }
        finishWhenDone(discovery, chosen, needs, true);
    }

    /** @param mayAskAgain ask once more if the adapter reset itself during this discovery */
    private void finishWhenDone(LinkCall<ObdResult<SupportedPids>> discovery, LiveSelection chosen,
            Set<Integer> needs, boolean mayAskAgain) {
        discovery.whenDone(new LinkCall.Callback<ObdResult<SupportedPids>>() {
            @Override
            public void onResult(ObdResult<SupportedPids> result) {
                if (mayAskAgain && result != null && result.error() == ObdError.ADAPTER_RESET
                        && askAgain(discovery, chosen, needs)) {
                    return;
                }
                finishStart(discovery, livePlan(result, chosen, needs), chosen);
            }

            @Override
            public void onFailure(Throwable error) {
                log.warning("new engine: PID discovery failed: " + error);
                finishStart(discovery, null, chosen);
            }
        });
    }

    /**
     * The adapter reset itself during a start's discovery and was initialised again. If that found
     * the vehicle, it was reported while the start was still pending, so {@link #resumeLiveData} did
     * nothing and no later event starts live data: the start goes on with a new discovery. Only one
     * per start, so an adapter that keeps resetting is not asked over and over.
     *
     * @return false if the start was stopped or replaced meanwhile, or no vehicle is connected (the
     *     next one to answer starts live data)
     */
    private boolean askAgain(LinkCall<ObdResult<SupportedPids>> discovery, LiveSelection chosen, Set<Integer> needs) {
        LinkCall<ObdResult<SupportedPids>> again;
        synchronized (liveDataLock) {
            if (starting != discovery || !isVehicleConnected(link.state())) {
                return false;
            }
            again = link.discoverSupported(SERVICE_01);
            starting = again;
        }
        finishWhenDone(again, chosen, needs, false);
        return true;
    }

    /** STOPPED is how the engine reports a connected vehicle after live data was stopped. */
    private static boolean isVehicleConnected(LinkState state) {
        return state == LinkState.VEHICLE_CONNECTED || state == LinkState.ECU_SELECTED
                || state == LinkState.STOPPED;
    }

    /** Polls the plan (null for nothing to poll), unless the start was stopped or replaced meanwhile. */
    private void finishStart(LinkCall<ObdResult<SupportedPids>> discovery, PollPlan plan, LiveSelection chosen) {
        synchronized (liveDataLock) {
            if (starting != discovery) {
                return;
            }
            starting = null;
            if (plan != null) {
                planned = chosen;
                customValues.setValues(chosenCustomValues());
                link.poll(plan);
                customValues.start();
            }
        }
    }

    /**
     * A vehicle is connected. If live data is wanted and has no plan, because the last connection
     * ended or no vehicle answered the start, it starts now, with the PIDs this vehicle supports
     * and those the screen that started it needs. This is tried once each time a vehicle is
     * reported, so one that names no PID to poll is not asked over and over.
     */
    private void resumeLiveData() {
        Set<Integer> needs;
        synchronized (liveDataLock) {
            if (!wanted || starting != null || link.pollPlan() != null) {
                return;
            }
            needs = needed;
        }
        startLiveData(needs);
    }

    /**
     * Drops a start that has not begun polling. A discovery already on the wire finishes, so the
     * adapter is not cut off in a reply. Called with {@link #liveDataLock} held.
     */
    private void cancelStart() {
        if (starting != null) {
            starting.cancel(false);
            starting = null;
        }
    }

    /**
     * The supported PIDs with a chosen value, and those the screen needs; null if the vehicle
     * named no PIDs to poll. A choice that leaves none of the supported PIDs gives an empty
     * plan: live data is on, so the chosen custom values are read, and no standard PID is asked
     * for.
     */
    private PollPlan livePlan(ObdResult<SupportedPids> result, LiveSelection chosen, Set<Integer> needs) {
        if (result == null || !result.isOk() || result.value() == null) {
            log.info("new engine: no supported Service 01 PIDs to poll: "
                    + (result == null ? "no result" : result.error()));
            return null;
        }
        String unread = LinkRequests.unreadParts(result);
        if (!unread.isEmpty() && unreadPidsLogged.compareAndSet(false, true)) {
            log.warning("new engine: supported Service 01 PIDs only partly read, polling the others: " + unread);
        }
        Set<Integer> chosenPids = chosen.isAll() ? null : chosen.pids(link.valueStore(), SERVICE_01);
        PollPlan.Builder plan = PollPlan.builder();
        int count = 0;
        for (int pid : result.value().all()) {
            // Skip the "supported PIDs" bitmaps (00, 20, 40, ...): discovery has them already
            if (pid % 0x20 != 0
                    && (chosenPids == null || chosenPids.contains(pid) || needs.contains(pid))) {
                plan.add(pid);
                count++;
            }
        }
        return count > 0 || chosenPids != null ? plan.build() : null;
    }

    /** The custom values to read under {@link #planned}. Called with {@link #liveDataLock} held. */
    private List<CustomValue> chosenCustomValues() {
        if (planned.isAll()) {
            return allCustomValues;
        }
        List<CustomValue> out = new ArrayList<>();
        for (CustomValue v : allCustomValues) {
            if (planned.includes(v.definition())) {
                out.add(v);
            }
        }
        return out;
    }

    @Override
    public void stopActivity() {
        synchronized (liveDataLock) {
            cancelStart();
            wanted = false;
            needed = Collections.emptySet();
            customValues.stop();
            link.stopPolling();
        }
    }

    /**
     * Also true while a live data start is pending, or waits for a silent vehicle to answer, so
     * callers that stop only an active link stop it.
     */
    @Override
    public boolean isActive() {
        LinkState s = link.state();
        synchronized (liveDataLock) {
            if (starting != null || (wanted && s == LinkState.NO_VEHICLE_DATA)) {
                return true;
            }
        }
        return link.pollPlan() != null && s != LinkState.STOPPED && s != LinkState.DISCONNECTED;
    }

    @Override
    public void clearEcuSelection() {
        link.selectAllEcus();
    }

    @Override
    public Set<Integer> ecuAddresses() {
        return knownEcus(link.supportedPids());
    }

    @Override
    public void sendRaw(String command) {
        link.raw(command, RAW_TIMEOUT_MILLIS);
    }

    @Override
    public ValueStore values() {
        return link.valueStore();
    }

    /**
     * The definitions are in the store already. While live data is polled each value's request
     * is sent at its period and the result of its formula goes into the store (spec C19, 6.4).
     * Only the values the user chose to read are sent ({@link #setLiveSelection}).
     */
    @Override
    public void setCustomValues(List<CustomValue> values) {
        synchronized (liveDataLock) {
            allCustomValues = values != null ? values : Collections.<CustomValue>emptyList();
            customValues.setValues(chosenCustomValues());
        }
    }

    @Override
    public void readDtcs(Dtc.Kind kind, Callback<ObdResult<List<Dtc>>> callback) {
        forward(link.readDtcs(kind, true), callback);
    }

    @Override
    public void clearDtcs(ClearConfirmation confirmation, Callback<ObdResult<ClearResult>> callback) {
        forward(link.clearDtcs(confirmation), ObdResult::ok, callback);
    }

    @Override
    public void freezeFrame(int frame, Callback<ObdResult<FreezeFrame>> callback) {
        forward(link.freezeFrame(frame), callback);
    }

    @Override
    public void readCurrent(int[] pids, Callback<ObdResult<List<DecodedValue>>> callback) {
        forward(link.readCurrent(pids), callback);
    }

    @Override
    public void discoverSupported(int service, Callback<ObdResult<SupportedPids>> callback) {
        forward(link.discoverSupported(service), callback);
    }

    @Override
    public void allMonitorTests(Callback<ObdResult<List<MonitorTest>>> callback) {
        forward(link.allMonitorTests(true), callback);
    }

    @Override
    public void supportedControlTests(Callback<ObdResult<List<ControlTestId>>> callback) {
        forward(link.supportedControlTests(), callback);
    }

    @Override
    public void vehicleInfo(int infoType, Callback<ObdResult<List<VehicleInfo>>> callback) {
        forward(link.vehicleInfo(infoType, true), callback);
    }

    @Override
    public void selectEcu(int ecu, Callback<ObdResult<Integer>> callback) {
        forward(ecu < 0 ? link.selectAllEcus() : link.selectEcu(ecu), callback);
    }

    /** Hands a call's outcome to the callback on the dispatch thread; a throw or cancel becomes an error. */
    private <T> void forward(LinkCall<ObdResult<T>> call, Callback<ObdResult<T>> callback) {
        forward(call, r -> r, callback);
    }

    private <V, T> void forward(LinkCall<V> call, Function<V, ObdResult<T>> convert,
            Callback<ObdResult<T>> callback) {
        call.whenDone(new LinkCall.Callback<V>() {
            @Override
            public void onResult(V value) {
                deliver(callback, convert.apply(value));
            }

            @Override
            public void onFailure(Throwable error) {
                log.warning("request failed: " + error);
                deliver(callback, ObdResult.failure(ObdError.LINK_LOST));
            }

            @Override
            public void onCancelled() {
                deliver(callback, ObdResult.failure(ObdError.CANCELLED));
            }
        });
    }

    @Override
    public void dispose() {
        demo = false;
        link.removeListener(engineListener);
        synchronized (connectionLock) {
            current = null;
            setState(ConnectionState.OFFLINE);
        }
        customValues.close();
        link.shutdown();
    }

    // ---- helpers -----------------------------------------------------------------------------

    private static String bluetoothName(BluetoothDevice device) {
        if (device == null) {
            return null;
        }
        try {
            String name = device.getName();
            return name != null ? name : device.getAddress();
        } catch (SecurityException e) {
            return device.getAddress();
        }
    }

    private static String usbSerial(UsbDevice device) {
        try {
            return device.getSerialNumber();
        } catch (SecurityException e) {
            return null;
        }
    }
}
