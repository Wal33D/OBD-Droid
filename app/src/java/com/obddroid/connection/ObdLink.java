package com.obddroid.connection;

import android.bluetooth.BluetoothDevice;

import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.obddroid.link.ClearConfirmation;
import com.obddroid.link.ClearResult;
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;

import java.util.List;
import java.util.Objects;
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

    /**
     * A user-defined value (custom PID): its definition in the value store, under service 01 and a
     * reserved PID, and the request that reads it from the vehicle, as typed by the user in hex
     * (service byte first, for example "221234").
     */
    final class CustomValue {

        private final ValueDefinition definition;
        private final String request;

        public CustomValue(ValueDefinition definition, String request) {
            this.definition = Objects.requireNonNull(definition, "definition");
            this.request = Objects.requireNonNull(request, "request");
        }

        public ValueDefinition definition() {
            return definition;
        }

        public String request() {
            return request;
        }

        @Override
        public String toString() {
            return definition + " <- " + request;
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

    /**
     * How the last adapter connection ended, if it ended by itself. Set before the listeners see
     * {@link ConnectionState#OFFLINE} and kept until the next connection starts; closing the
     * connection with {@link #disconnect()} never sets it. The demo does not change it.
     *
     * @return {@link ConnectionEnd#NONE} if there is nothing to tell, and always from an engine
     *     that does not keep it (the old one)
     */
    default ConnectionEnd connectionEnd() {
        return ConnectionEnd.NONE;
    }

    /**
     * Tells the adapter of the current or last connection from others, by its address; null if that
     * is not known. The demo has none, and leaves the last one's.
     */
    default String adapterId() {
        return null;
    }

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

    /**
     * Starts polling the vehicle's supported Service 01 PIDs for the live data screens; the
     * values go to {@link #values()} until {@link #stopActivity()}. The new engine polls only
     * the values the user chose to read ({@link LiveSelection}), and nothing a feature screen
     * asked for before ({@link #startLiveData(Set)}).
     */
    void startLiveData();

    /**
     * As {@link #startLiveData()}, for a screen that needs some Service 01 PIDs to work (Fuel
     * Economy, Track Mode): the PIDs it names are polled as well, whether the user chose to read
     * them or not, if the vehicle supports them (docs/protocol-spec.md 11). They count for this
     * start only: the next {@link #startLiveData()} or {@link #stopActivity()} drops them. An
     * engine that polls every supported PID anyway needs nothing more than the plain start.
     *
     * @param neededPids the Service 01 PIDs the screen reads; null or empty for none
     */
    default void startLiveData(Set<Integer> neededPids) {
        startLiveData();
    }

    /** Stops whatever the engine is polling or reading. The connection stays open. */
    void stopActivity();

    /** True while the engine polls or reads something. */
    boolean isActive();

    /**
     * Addresses all ECUs again. The new engine keeps the addresses it learned, which hold for the
     * whole connection, so {@link #ecuAddresses()} still lists them; the old engine forgets them.
     */
    void clearEcuSelection();

    /** The ECU addresses learned on this connection; empty if none. */
    Set<Integer> ecuAddresses();

    /** Sends one adapter command (for example "ATZ"). The reply, if any, is not reported. */
    void sendRaw(String command);

    /**
     * Current values, filled by polling. Every link the app creates shares one store
     * ({@link LinkService#values()}); the old engine forwards its value changes into it.
     */
    ValueStore values();

    /**
     * The user's custom values to read. Their definitions are already registered in
     * {@link #values()} ({@link LinkService#setCustomValues} does that); the link arranges the
     * reading. Replaces the previous list.
     */
    void setCustomValues(List<CustomValue> customValues);

    /** Stored, pending or permanent DTCs, each with the ECU that reported it where known. */
    void readDtcs(Dtc.Kind kind, Callback<ObdResult<List<Dtc>>> callback);

    /**
     * Clears DTCs (Service 04) after the user confirmed it, then reads the DTCs and the monitor
     * status again. A refusal is an ok result with {@link ClearResult.Outcome#REFUSED}, never
     * retried; a failure means the request did not run (no connection, link lost, cancelled).
     */
    void clearDtcs(ClearConfirmation confirmation, Callback<ObdResult<ClearResult>> callback);

    void freezeFrame(int frame, Callback<ObdResult<FreezeFrame>> callback);

    /** One Service 09 INFOTYPE, per ECU. */
    void vehicleInfo(int infoType, Callback<ObdResult<List<VehicleInfo>>> callback);

    /** Reads Service 01 PIDs once; the values also go to {@link #values()}. */
    void readCurrent(int[] pids, Callback<ObdResult<List<DecodedValue>>> callback);

    /** The supported PIDs, MIDs, TIDs or INFOTYPEs of a service (01, 06, 08 or 09), per ECU. */
    void discoverSupported(int service, Callback<ObdResult<SupportedPids>> callback);

    /** Every supported Service 06 monitor test and its result, per ECU. */
    void allMonitorTests(Callback<ObdResult<List<MonitorTest>>> callback);

    /** The Service 08 test IDs each ECU supports. Listing only: no test is started. */
    void supportedControlTests(Callback<ObdResult<List<ControlTestId>>> callback);

    /** Addresses one ECU; a negative {@code ecu} addresses all of them again. */
    void selectEcu(int ecu, Callback<ObdResult<Integer>> callback);

    // ---- observation -------------------------------------------------------------------------

    void addListener(Listener listener);

    void removeListener(Listener listener);

    /** Disconnects and releases the engine; the link cannot be used afterwards. */
    void dispose();
}
