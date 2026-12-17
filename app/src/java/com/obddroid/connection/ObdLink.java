package com.obddroid.connection;

import android.bluetooth.BluetoothDevice;

import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.value.ValueStore;

import java.util.List;
import java.util.Set;

/**
 * OBD-Droid's own view of a connection to a vehicle: what the app's call sites need, whichever
 * {@link ProtocolEngine} runs underneath. {@link LinkService} holds the active one.
 *
 * <p>Two implementations exist until the cutover (PLAN.md P5): {@link NewEngineLink} over
 * com.obddroid.link, and com.obddroid.legacybridge.LegacyEngineLink over the old engine.
 *
 * <p>Requests never block the caller. Listener and callback calls arrive on the main thread.
 */
public interface ObdLink {

    /** Connection events. Every method has an empty default; listeners override what they need. */
    interface Listener {
        /** The adapter connection changed state. */
        default void onConnectionState(ConnectionState state) {
        }

        /** The name of the adapter just connected. */
        default void onDeviceName(String name) {
        }

        /** A message for the user, such as "unable to connect" or "connection lost". */
        default void onMessage(String text) {
        }

        /** The engine's vehicle-side status changed; {@code status} is the engine's state name. */
        default void onStatus(String status) {
        }

        /** The engine learned the set of responding ECU addresses. */
        default void onEcuAddresses(Set<Integer> addresses) {
        }
    }

    /** Receives the result of a request, on the main thread. */
    interface Callback<T> {
        void onResult(T result);
    }

    ProtocolEngine engine();

    /** The medium of the current or last connection, or null before the first one. */
    ConnectionMedium medium();

    ConnectionState state();

    /** True while the demo source is running. The demo is not an adapter connection. */
    boolean isDemoRunning();

    // ---- connection lifecycle ----------------------------------------------------------------

    void connectBluetooth(BluetoothDevice device, boolean secure);

    void connectUsb(UsbSerialPort port);

    void connectNetwork(String host, int port);

    /** Closes the adapter connection. Listeners see {@link ConnectionState#OFFLINE}. */
    void disconnect();

    /**
     * Starts the adapter session once the transport is {@link ConnectionState#CONNECTED}. The old
     * engine resets the adapter here; the new engine has already initialised during connect.
     */
    void initialize();

    /** Puts the engine to sleep before the app leaves: no more requests are sent. */
    void sleep();

    /** Starts the demo source: simulated vehicle data without an adapter. */
    void startDemo();

    void stopDemo();

    // ---- requests ----------------------------------------------------------------------------

    /** Stops whatever the engine is polling or reading. The connection stays open. */
    void stopActivity();

    /** True while the engine polls or reads something. */
    boolean isActive();

    /** Forgets the ECU addresses learned on this connection and addresses all ECUs again. */
    void clearEcuSelection();

    /** The ECU addresses learned on this connection; empty if none. */
    Set<Integer> ecuAddresses();

    /** Sends one adapter command (for example "ATZ"). The reply, if any, is not reported. */
    void sendRaw(String command);

    /** Current values, filled by polling. The old engine fills it once obd-7ba.4 lands. */
    ValueStore values();

    void readDtcs(Dtc.Kind kind, Callback<ObdResult<List<Dtc>>> callback);

    void freezeFrame(int frame, Callback<ObdResult<FreezeFrame>> callback);

    void vehicleInfo(int infoType, Callback<ObdResult<List<VehicleInfo>>> callback);

    /** Addresses one ECU; a negative {@code ecu} addresses all of them again. */
    void selectEcu(int ecu, Callback<ObdResult<Integer>> callback);

    // ---- observation -------------------------------------------------------------------------

    void addListener(Listener listener);

    void removeListener(Listener listener);

    /** Disconnects and releases the engine; the link cannot be used afterwards. */
    void dispose();
}
