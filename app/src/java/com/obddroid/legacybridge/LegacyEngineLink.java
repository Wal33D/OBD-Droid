package com.obddroid.legacybridge;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.obddroid.connection.AbstractObdLink;
import com.obddroid.connection.ConnectionMedium;
import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.ProtocolEngine;
import com.obddroid.link.ClearConfirmation;
import com.obddroid.link.ClearResult;
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.LinkOptions;
import com.obddroid.link.ObdClient;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.value.ValueStore;
import com.obddroid.obd.ElmProt;
import com.obddroid.obd.ObdProt;
import com.obddroid.services.BluetoothCommService;
import com.obddroid.services.CommService;
import com.obddroid.services.NetworkCommService;
import com.obddroid.services.UsbCommService;
import com.obddroid.ui.activities.MainActivity;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * {@link com.obddroid.connection.ObdLink} over the old engine: the CommService transports feeding
 * the {@link CommService#elm} singleton. Type conversion and forwarding only (PLAN.md 5.3);
 * deleted with the old engine at the cutover (P5).
 */
public final class LegacyEngineLink extends AbstractObdLink {

    private static final Logger log = Logger.getLogger("LegacyEngineLink");

    private final Context context;
    private final Handler handler;
    private final ValueStore values;
    private CommService comm;

    /** One request at a time, off the main thread: each pauses the old engine's polling. */
    private final ExecutorService requests = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "legacy-link-requests");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * The new engine's requests, sent over the adapter the old engine set up: no initialisation,
     * no re-initialisation and no timing changes, which stay the old engine's.
     */
    private static final LinkOptions REQUEST_OPTIONS = LinkOptions.builder()
            .adaptiveTiming(LinkOptions.AdaptiveTiming.OFF)
            .resetOnErrorCount(0)
            .build();

    /** Time for the old engine to finish the poll in flight after its service is switched off. */
    private static final long PAUSE_MILLIS = 100L;

    /**
     * The old engine's own set of learned ECU addresses, as its ECU address event hands it over;
     * null before the first event.
     */
    private volatile Set<Integer> elmAddresses;

    /** Old-engine status and ECU address changes, forwarded as link events. */
    private final PropertyChangeListener elmListener = this::onElmProperty;

    /**
     * @param context  any context; the application context is kept
     * @param dispatch where listeners and callbacks run (the main thread)
     * @param values   the app's value store; the old engine's lists forward into
     *                 {@link com.obddroid.connection.LinkService#values()} ({@link LegacyDataStore})
     */
    public LegacyEngineLink(Context context, Executor dispatch, ValueStore values) {
        super(dispatch);
        this.context = context.getApplicationContext();
        this.values = values;
        this.handler = new Handler(Looper.getMainLooper(), this::onCommMessage);
        CommService.elm.addPropertyChangeListener(elmListener);
    }

    @Override
    public ProtocolEngine engine() {
        return ProtocolEngine.LEGACY;
    }

    @Override
    public boolean isDemoRunning() {
        return ElmProt.runDemo;
    }

    // ---- connection lifecycle ----------------------------------------------------------------

    @Override
    public void connectBluetooth(BluetoothDevice device, boolean secure) {
        setMedium(ConnectionMedium.BLUETOOTH);
        comm = new BluetoothCommService(context, handler);
        comm.connect(device, secure);
    }

    @Override
    public void connectUsb(UsbSerialPort port) {
        setMedium(ConnectionMedium.USB);
        comm = new UsbCommService(context, handler);
        comm.connect(port, true);
    }

    @Override
    public void connectNetwork(String host, int port) {
        setMedium(ConnectionMedium.NETWORK);
        NetworkCommService network = new NetworkCommService(context, handler);
        comm = network;
        network.connect(host, port);
    }

    @Override
    public void disconnect() {
        if (comm != null) {
            comm.stop();
        }
    }

    @Override
    public void initialize() {
        CommService.elm.reset();
    }

    @Override
    public void sleep() {
        CommService.elm.goToSleep();
    }

    @Override
    public void startDemo() {
        new Thread(CommService.elm, "legacy-demo").start();
    }

    @Override
    public void stopDemo() {
        ElmProt.runDemo = false;
    }

    /** CommService reports through a Handler with MainActivity's message codes; convert them. */
    private boolean onCommMessage(Message msg) {
        switch (msg.what) {
            case MainActivity.MESSAGE_STATE_CHANGE:
                setState(convert((CommService.STATE) msg.obj));
                return true;
            case MainActivity.MESSAGE_DEVICE_NAME:
                fireDeviceName(msg.getData().getString(MainActivity.DEVICE_NAME));
                return true;
            case MainActivity.MESSAGE_TOAST:
                fireMessage(msg.getData().getString(MainActivity.TOAST));
                return true;
            default:
                return false;
        }
    }

    static ConnectionState convert(CommService.STATE state) {
        if (state == null) {
            return ConnectionState.NONE;
        }
        switch (state) {
            case CONNECTING:
                return ConnectionState.CONNECTING;
            case CONNECTED:
                return ConnectionState.CONNECTED;
            case OFFLINE:
                return ConnectionState.OFFLINE;
            case NONE:
            case LISTEN:
            default:
                return ConnectionState.NONE;
        }
    }

    private void onElmProperty(PropertyChangeEvent event) {
        String name = event.getPropertyName();
        if (ElmProt.PROP_STATUS.equals(name) && event.getNewValue() instanceof ElmProt.STAT) {
            fireStatus(((ElmProt.STAT) event.getNewValue()).name());
        } else if (ElmProt.PROP_ECU_ADDRESS.equals(name) && event.getNewValue() instanceof Set) {
            @SuppressWarnings("unchecked")
            Set<Integer> addresses = (Set<Integer>) event.getNewValue();
            elmAddresses = addresses;
            fireEcuAddresses(addresses);
        }
    }

    // ---- requests ----------------------------------------------------------------------------

    @Override
    public void startLiveData() {
        CommService.elm.setService(ObdProt.OBD_SVC_DATA);
    }

    @Override
    public void stopActivity() {
        if (CommService.elm.getService() != ObdProt.OBD_SVC_NONE) {
            CommService.elm.setService(ObdProt.OBD_SVC_NONE, false);
        }
    }

    @Override
    public boolean isActive() {
        return CommService.elm.getService() != ObdProt.OBD_SVC_NONE;
    }

    @Override
    public void clearEcuSelection() {
        Set<Integer> addresses = elmAddresses;
        if (addresses != null) {
            synchronized (CommService.elm) {
                addresses.clear();
            }
        }
    }

    @Override
    public Set<Integer> ecuAddresses() {
        Set<Integer> addresses = elmAddresses;
        if (addresses == null) {
            return Collections.emptySet();
        }
        synchronized (CommService.elm) {
            return new TreeSet<>(addresses);
        }
    }

    @Override
    public void sendRaw(String command) {
        CommService.elm.sendTelegram(command.toCharArray());
    }

    /** Filled from the old engine's value lists by {@link LegacyValueForwarder}. */
    @Override
    public ValueStore values() {
        return values;
    }

    @Override
    public void setCustomValues(List<CustomValue> customValues) {
        int added = LegacyCustomValues.apply(customValues);
        log.info("old engine: " + added + " of " + customValues.size() + " custom values in the live data list");
    }

    // The requests below run com.obddroid.link's ObdClient over the old engine's adapter channel
    // (LegacyTransport), with the old engine's polling paused: the requests and their decoding
    // are the new engine's, the adapter session stays the old engine's.

    @Override
    public void readDtcs(Dtc.Kind kind, Callback<ObdResult<List<Dtc>>> callback) {
        request("read DTCs", c -> c.readDtcs(kind, true), callback);
    }

    @Override
    public void clearDtcs(ClearConfirmation confirmation, Callback<ObdResult<ClearResult>> callback) {
        request("clear DTCs", c -> ObdResult.ok(c.clearDtcs(confirmation)), callback);
    }

    @Override
    public void freezeFrame(int frame, Callback<ObdResult<FreezeFrame>> callback) {
        request("freeze frame", c -> c.snapshotFreezeFrame(frame), callback);
    }

    @Override
    public void vehicleInfo(int infoType, Callback<ObdResult<List<VehicleInfo>>> callback) {
        request("vehicle info", c -> c.readVehicleInfo(infoType, true), callback);
    }

    @Override
    public void readCurrent(int[] pids, Callback<ObdResult<List<DecodedValue>>> callback) {
        int[] copy = pids.clone();
        request("read current", c -> c.readCurrent(copy), callback);
    }

    @Override
    public void discoverSupported(int service, Callback<ObdResult<SupportedPids>> callback) {
        request("discover", c -> c.discoverSupported(service), callback);
    }

    @Override
    public void allMonitorTests(Callback<ObdResult<List<MonitorTest>>> callback) {
        request("monitor tests", c -> c.readAllMonitorTests(true), callback);
    }

    @Override
    public void supportedControlTests(Callback<ObdResult<List<ControlTestId>>> callback) {
        request("control test listing", ObdClient::readSupportedControlTests, callback);
    }

    /** True when the old engine has a vehicle (or the demo) to send requests to. */
    private static boolean vehicleReachable() {
        if (ElmProt.runDemo) {
            return true;
        }
        ElmProt.STAT status = CommService.elm.getStatus();
        return status == ElmProt.STAT.CONNECTED || status == ElmProt.STAT.ECU_DETECTED
                || status == ElmProt.STAT.ECU_SELECTED;
    }

    private <T> void request(String name, Function<ObdClient, ObdResult<T>> task, Callback<ObdResult<T>> callback) {
        requests.execute(() -> deliver(callback, run(name, task)));
    }

    private static <T> ObdResult<T> run(String name, Function<ObdClient, ObdResult<T>> task) {
        if (!vehicleReachable()) {
            log.info(name + ": the old engine has no vehicle connection (" + CommService.elm.getStatus() + ")");
            return ObdResult.failure(ObdError.NOT_SUPPORTED);
        }
        ElmProt elm = CommService.elm;
        int previousService = elm.getService();
        boolean paused = previousService != ObdProt.OBD_SVC_NONE;
        LegacyTransport transport = null;
        try {
            if (paused) {
                elm.setService(ObdProt.OBD_SVC_NONE, false);
                Thread.sleep(PAUSE_MILLIS);
            }
            transport = new LegacyTransport(elm);
            return task.apply(new ObdClient(transport, REQUEST_OPTIONS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ObdResult.failure(ObdError.CANCELLED);
        } catch (RuntimeException e) {
            log.warning(name + " failed on the old engine: " + e);
            return ObdResult.failure(ObdError.LINK_LOST);
        } finally {
            if (transport != null) {
                transport.close();
            }
            if (paused) {
                elm.setService(previousService, false);
            }
        }
    }

    @Override
    public void selectEcu(int ecu, Callback<ObdResult<Integer>> callback) {
        int address = Math.max(ecu, 0); // 0 clears the old engine's address filter
        CommService.elm.setEcuAddress(address);
        deliver(callback, ObdResult.ok(address));
    }

    @Override
    public void dispose() {
        requests.shutdownNow();
        disconnect();
        CommService.elm.removePropertyChangeListener(elmListener);
    }
}
