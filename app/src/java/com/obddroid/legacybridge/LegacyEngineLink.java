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
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;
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
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executor;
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
            fireEcuAddresses(addresses);
        }
    }

    // ---- requests ----------------------------------------------------------------------------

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
        TreeSet<Integer> addresses = elmEcuAddresses();
        if (addresses != null) {
            addresses.clear();
        }
    }

    @Override
    public Set<Integer> ecuAddresses() {
        TreeSet<Integer> addresses = elmEcuAddresses();
        return addresses != null ? new TreeSet<>(addresses) : Collections.emptySet();
    }

    /** ElmProt keeps the learned addresses in a private field; read it as StateManager did. */
    @SuppressWarnings("unchecked")
    private static TreeSet<Integer> elmEcuAddresses() {
        try {
            Field field = ElmProt.class.getDeclaredField("ecuAddresses");
            field.setAccessible(true);
            Object value = field.get(CommService.elm);
            return value instanceof TreeSet ? (TreeSet<Integer>) value : null;
        } catch (ReflectiveOperationException | SecurityException e) {
            log.warning("cannot reach the old engine's ECU addresses: " + e);
            return null;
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

    // The old engine answers these through its service modes and lists (ObdProt.tCodes, VidPvs);
    // their callers move in obd-7ba.6, which forwards the results here.

    @Override
    public void readDtcs(Dtc.Kind kind, Callback<ObdResult<List<Dtc>>> callback) {
        deliver(callback, ObdResult.failure(ObdError.NOT_SUPPORTED));
    }

    @Override
    public void freezeFrame(int frame, Callback<ObdResult<FreezeFrame>> callback) {
        deliver(callback, ObdResult.failure(ObdError.NOT_SUPPORTED));
    }

    @Override
    public void vehicleInfo(int infoType, Callback<ObdResult<List<VehicleInfo>>> callback) {
        deliver(callback, ObdResult.failure(ObdError.NOT_SUPPORTED));
    }

    @Override
    public void selectEcu(int ecu, Callback<ObdResult<Integer>> callback) {
        int address = Math.max(ecu, 0); // 0 clears the old engine's address filter
        CommService.elm.setEcuAddress(address);
        deliver(callback, ObdResult.ok(address));
    }

    @Override
    public void dispose() {
        disconnect();
        CommService.elm.removePropertyChangeListener(elmListener);
    }
}
