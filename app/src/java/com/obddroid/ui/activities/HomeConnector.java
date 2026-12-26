package com.obddroid.ui.activities;

import com.obddroid.connection.ConnectionEnd;
import com.obddroid.connection.ConnectionMedium;
import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.ui.model.OperatingMode;

/**
 * Connect, disconnect and reconnect for the main screen (docs/ui-spec.md 3.1), without views.
 * <p>
 * The adapter picker's result says what to connect to; this class saves it as the last adapter,
 * asks the {@link Link} to connect and sets the mode. It also decides the once-per-process
 * auto-reconnect, the reconnect to the last adapter and the 15 s cooldown of a manual one, using
 * the session's {@link MainConnectionState}.
 */
final class HomeConnector {

    /** Preference keys of the last adapter, shared with the adapter picker. */
    static final String KEY_LAST_ADAPTER_TYPE = "LAST_ADAPTER_TYPE";
    static final String KEY_LAST_BT_ADDRESS = "LAST_DEV_ADDRESS";
    static final String KEY_NETWORK_ADDRESS = "DEVICE_ADDRESS";
    static final String KEY_NETWORK_PORT = "DEVICE_PORT";
    /** Name the adapter gave when it last connected, for the auto-reconnect countdown. */
    static final String KEY_LAST_ADAPTER_NAME = "last_adapter_name";
    /** The picker's secure Bluetooth switch. */
    static final String KEY_BT_SECURE = "bt_secure_connection";

    /** The picker's value of {@code adapter_type} for the demo source. */
    static final String PICKED_DEMO = "DEMO";

    /** Port of a Wi-Fi adapter when none is saved. */
    static final int DEFAULT_NETWORK_PORT = 35000;

    /** The parts of LinkService the main screen uses. */
    interface Link {
        void setMedium(ConnectionMedium medium);

        /**
         * Connects to the Bluetooth adapter at this address.
         *
         * @return false when nothing was started: the phone has no Bluetooth, or the address is
         *         not one
         */
        boolean connectBluetooth(String address, boolean secure);

        /**
         * Connects to the USB port the picker chose.
         *
         * @return false when the picker left no port
         */
        boolean connectUsb();

        void connectNetwork(String host, int port);

        void startDemo();

        void stopDemo();

        void disconnect();

        /** The adapter connection, or null when no link exists yet. */
        ConnectionState state();

        /**
         * How the last adapter connection ended by itself, also when no screen was listening; NONE
         * when the link has nothing to tell.
         */
        ConnectionEnd connectionEnd();

        boolean isDemoRunning();
    }

    /** The saved preferences this class reads and writes. */
    interface Settings {
        String getString(String key);

        int getInt(String key, int fallback);

        boolean getBoolean(String key, boolean fallback);

        void putString(String key, String value);

        void putInt(String key, int value);
    }

    /** What a picker result did. */
    enum Picked {
        /** An adapter connection was started. */
        CONNECTING,
        /** The demo source was started. */
        DEMO,
        /** The result named nothing usable, or the link refused it; nothing was started. */
        INVALID
    }

    /** What a reconnect to the last adapter does. */
    static final class Reconnect {
        enum Kind {
            /** A connection was started. */
            CONNECTING,
            /** The picker has to choose: USB, no adapter yet, or an unknown type. */
            OPEN_PICKER,
            /** The saved address is missing: say so, then open the picker. */
            MISSING_ADDRESS,
            /**
             * The link could not start a connection to the saved adapter: say so, then open the
             * picker.
             */
            NOT_STARTED,
            /** A manual reconnect came too soon; {@link #secondsLeft} says how long to wait. */
            COOLDOWN
        }

        final Kind kind;
        final long secondsLeft;

        private Reconnect(Kind kind, long secondsLeft) {
            this.kind = kind;
            this.secondsLeft = secondsLeft;
        }

        static Reconnect of(Kind kind) {
            return new Reconnect(kind, 0);
        }
    }

    /**
     * What the link did while the screen was not listening. A paused screen gets no link events
     * and they are not repeated, so a screen that comes back handles these like the events.
     */
    static final class Missed {
        /** A link that was already running became this session's connection. */
        final boolean adopted;
        /** The adapter state to handle now, or null when there is none to handle. */
        final ConnectionState state;
        /** The vehicle status the screen has not handled yet, or null. */
        final VehicleStatus status;

        private Missed(boolean adopted, ConnectionState state, VehicleStatus status) {
            this.adopted = adopted;
            this.state = state;
            this.status = status;
        }
    }

    private final HomeSession session;
    private final Link link;
    private final Settings settings;

    HomeConnector(HomeSession session, Link link, Settings settings) {
        this.session = session;
        this.link = link;
        this.settings = settings;
    }

    /**
     * Acts on the adapter picker's result.
     *
     * @param adapterType {@code adapter_type}: BLUETOOTH, USB, NETWORK or DEMO
     * @param btAddress   {@code device_address}, for Bluetooth
     * @param networkIp   {@code network_ip}, for Wi-Fi
     * @param networkPort {@code network_port}, for Wi-Fi; 0 or less for the default
     */
    Picked onPickerResult(String adapterType, String btAddress, String networkIp, int networkPort) {
        if (adapterType == null) {
            return Picked.INVALID;
        }
        if (PICKED_DEMO.equals(adapterType)) {
            session.startConnection(OperatingMode.DEMO);
            link.startDemo();
            return Picked.DEMO;
        }
        if (MainConnectionState.ADAPTER_USB.equals(adapterType)) {
            settings.putString(KEY_LAST_ADAPTER_TYPE, adapterType);
            return connectUsb() ? Picked.CONNECTING : Picked.INVALID;
        }
        boolean viaBluetooth = MainConnectionState.ADAPTER_BLUETOOTH.equals(adapterType);
        boolean viaNetwork = MainConnectionState.ADAPTER_NETWORK.equals(adapterType);
        if (viaBluetooth && !isBlank(btAddress)) {
            if (!connectBluetooth(btAddress)) {
                // Nothing was started, so the last adapter stays what it was.
                return Picked.INVALID;
            }
            settings.putString(KEY_LAST_ADAPTER_TYPE, adapterType);
            settings.putString(KEY_LAST_BT_ADDRESS, btAddress);
            return Picked.CONNECTING;
        }
        if (viaNetwork && !isBlank(networkIp)) {
            int port = networkPort > 0 ? networkPort : DEFAULT_NETWORK_PORT;
            settings.putString(KEY_LAST_ADAPTER_TYPE, adapterType);
            settings.putString(KEY_NETWORK_ADDRESS, networkIp);
            settings.putInt(KEY_NETWORK_PORT, port);
            connectNetwork(networkIp, port);
            return Picked.CONNECTING;
        }
        // An unknown type, or a Bluetooth or network pick without its address.
        return Picked.INVALID;
    }

    /** True while an adapter connection is open or opening, or the demo runs. */
    boolean isLinkUp() {
        ConnectionState state = link.state();
        return link.isDemoRunning()
                || state == ConnectionState.CONNECTED
                || state == ConnectionState.CONNECTING;
    }

    /**
     * Reads the link again for a screen that comes back to the front (ui-spec 3.1).
     *
     * @param current the vehicle status the link reports now
     */
    Missed catchUp(VehicleStatus current) {
        boolean adopted = adoptRunningLink();
        ConnectionState now = link.state();
        boolean open = now == ConnectionState.CONNECTED;
        ConnectionState state = null;
        if (session.mode() == OperatingMode.ONLINE) {
            if (open || now == ConnectionState.CONNECTING) {
                state = now;
            } else if (session.wasLinkSeenUp()) {
                // Only a link that was seen up can be lost: a connect that was just asked for
                // may not show in the link's state yet.
                state = ConnectionState.OFFLINE;
                if (!takeLinkEnd()) {
                    // It ended unheard and the link does not say how, so how far it got meanwhile
                    // is not known: it is not called a failed connect or a silent adapter.
                    session.raiseDrop(HomeStatus.Drop.LOST);
                }
            }
        }
        VehicleStatus status = null;
        boolean vehicleSide = open || link.isDemoRunning();
        // NONE and DISCONNECTED on a running link are what the last connection left behind.
        boolean ofThisConnection = current != null && current != VehicleStatus.NONE
                && current != VehicleStatus.DISCONNECTED;
        if (vehicleSide && session.mode() != OperatingMode.OFFLINE && state != ConnectionState.OFFLINE
                && ofThisConnection && current != session.vehicleStatus()) {
            status = current;
        }
        return new Missed(adopted, state, status);
    }

    /** A link already running that this session did not start (another screen) counts. */
    private boolean adoptRunningLink() {
        if (session.mode() != OperatingMode.OFFLINE || !isLinkUp()) {
            return false;
        }
        session.startConnection(link.isDemoRunning() ? OperatingMode.DEMO : OperatingMode.ONLINE);
        if (link.state() == ConnectionState.CONNECTED) {
            // Already in use: its adapter session is not started a second time.
            session.claimAdapterStart();
        }
        return true;
    }

    /**
     * Drops whatever is connected, without asking (the connect icon, before the picker opens).
     */
    void dropConnection() {
        boolean demo = link.isDemoRunning();
        ConnectionState state = link.state();
        // Mode first: the link may report OFFLINE at once, and that is not a lost connection.
        session.endConnection(false);
        if (demo) {
            link.stopDemo();
        }
        if (state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING) {
            link.disconnect();
        }
    }

    /**
     * The disconnect the user confirmed. Only one runs at a time, and nothing happens when nothing
     * is connected, so a second trigger does not stop the link again.
     *
     * @return true when this call disconnected
     */
    boolean disconnect() {
        MainConnectionState guard = session.connection;
        if (!guard.beginDisconnect()) {
            return false;
        }
        try {
            if (session.mode() == OperatingMode.OFFLINE && !isLinkUp()) {
                return false;
            }
            dropConnection();
            return true;
        } finally {
            guard.endDisconnect();
        }
    }

    /**
     * The adapter connection changed.
     *
     * @return true when the connection dropped without the user asking (show "connection lost")
     */
    boolean onConnectionState(ConnectionState state) {
        if (session.mode() != OperatingMode.ONLINE) {
            return false;
        }
        if (state == ConnectionState.OFFLINE) {
            takeLinkEnd();
            session.endConnection(true);
            return true;
        }
        if (state == ConnectionState.CONNECTING || state == ConnectionState.CONNECTED) {
            session.markLinkSeenUp();
        }
        if (state == ConnectionState.CONNECTED) {
            // Open: an end from here is the adapter's silence, until the adapter is ready.
            session.raiseDrop(HomeStatus.Drop.ADAPTER_SILENT);
        }
        return false;
    }

    /**
     * Names the drop the way the link does, in place of what the screen saw of the connection.
     *
     * @return false when the link has nothing to tell; the name then stays as it was
     */
    private boolean takeLinkEnd() {
        HomeStatus.Drop told = HomeStatus.dropOf(link.connectionEnd());
        if (told == null) {
            return false;
        }
        session.setDrop(told);
        return true;
    }

    /**
     * Whether the adapter session has to be started now: the adapter connection is open and this
     * connection has not asked yet. A state that arrives twice, as an event and read on resume,
     * asks once.
     */
    boolean claimAdapterStart(ConnectionState state) {
        return state == ConnectionState.CONNECTED && session.mode() == OperatingMode.ONLINE
                && session.claimAdapterStart();
    }

    /**
     * The link reported a vehicle status; a selected ECU is remembered, and so is how far the
     * connection got.
     */
    void onVehicleStatus(VehicleStatus status) {
        session.setVehicleStatus(status);
        HomeStatus.Drop reached = HomeStatus.reached(status);
        if (reached != null && session.mode() == OperatingMode.ONLINE) {
            session.raiseDrop(reached);
        }
        if (status == VehicleStatus.ECU_SELECTED) {
            session.connection.setEcuUserSelected(true);
        }
    }

    /** The adapter told its name: kept for the next auto-reconnect countdown. */
    void onDeviceName(String name) {
        if (!isBlank(name)) {
            settings.putString(KEY_LAST_ADAPTER_NAME, name);
        }
    }

    /**
     * The once-per-process auto-reconnect check, for the screen's first resume.
     */
    MainConnectionState.AutoReconnect checkAutoReconnect(boolean enabled) {
        MainConnectionState.AutoReconnect decision = session.connection.checkAutoReconnect(
                enabled, settings.getString(KEY_LAST_ADAPTER_TYPE), isLinkUp(), null);
        if (decision == MainConnectionState.AutoReconnect.COUNTDOWN
                && session.mode() != OperatingMode.OFFLINE) {
            return MainConnectionState.AutoReconnect.NOT_OFFLINE;
        }
        return decision;
    }

    /** The name the countdown shows for the last adapter. */
    String lastAdapterName() {
        String name = settings.getString(KEY_LAST_ADAPTER_NAME);
        return MainConnectionState.adapterDisplayName(
                settings.getString(KEY_LAST_ADAPTER_TYPE), name, name);
    }

    /**
     * Reconnects to the last adapter.
     *
     * @param manual true when the user asked; a manual reconnect waits out the cooldown
     * @param now    current time in milliseconds
     */
    Reconnect reconnect(boolean manual, long now) {
        MainConnectionState guard = session.connection;
        if (manual) {
            long wait = guard.reconnectCooldownSecondsLeft(now);
            if (wait > 0) {
                return new Reconnect(Reconnect.Kind.COOLDOWN, wait);
            }
        }
        String btAddress = settings.getString(KEY_LAST_BT_ADDRESS);
        String networkIp = settings.getString(KEY_NETWORK_ADDRESS);
        MainConnectionState.ReconnectPlan plan = MainConnectionState.planReconnect(
                settings.getString(KEY_LAST_ADAPTER_TYPE), btAddress, networkIp);
        if (plan == MainConnectionState.ReconnectPlan.BLUETOOTH) {
            if (!connectBluetooth(btAddress)) {
                // No attempt was made, so there is nothing for the cooldown to wait out.
                return Reconnect.of(Reconnect.Kind.NOT_STARTED);
            }
            guard.markReconnectAttempt(now);
            return Reconnect.of(Reconnect.Kind.CONNECTING);
        }
        if (plan == MainConnectionState.ReconnectPlan.NETWORK) {
            guard.markReconnectAttempt(now);
            connectNetwork(networkIp, settings.getInt(KEY_NETWORK_PORT, DEFAULT_NETWORK_PORT));
            return Reconnect.of(Reconnect.Kind.CONNECTING);
        }
        boolean addressMissing = plan == MainConnectionState.ReconnectPlan.BLUETOOTH_NO_ADDRESS
                || plan == MainConnectionState.ReconnectPlan.NETWORK_NO_ADDRESS;
        // USB needs the user's permission, and with no usable adapter the user picks one.
        return Reconnect.of(addressMissing ? Reconnect.Kind.MISSING_ADDRESS : Reconnect.Kind.OPEN_PICKER);
    }

    private boolean connectBluetooth(String address) {
        session.startConnection(OperatingMode.ONLINE);
        link.setMedium(ConnectionMedium.BLUETOOTH);
        if (!link.connectBluetooth(address, settings.getBoolean(KEY_BT_SECURE, false))) {
            // No link was opened and no event will follow: the session must not stay ONLINE.
            session.endConnection(false);
            return false;
        }
        return true;
    }

    private boolean connectUsb() {
        session.startConnection(OperatingMode.ONLINE);
        link.setMedium(ConnectionMedium.USB);
        if (!link.connectUsb()) {
            session.endConnection(false);
            return false;
        }
        return true;
    }

    private void connectNetwork(String host, int port) {
        session.startConnection(OperatingMode.ONLINE);
        link.setMedium(ConnectionMedium.NETWORK);
        link.connectNetwork(host, port);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
