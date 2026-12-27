package com.obddroid.connection;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.preference.PreferenceManager;

import com.obddroid.BuildConfig;
import com.obddroid.R;
import com.obddroid.legacybridge.LegacyEngineLink;
import com.obddroid.legacybridge.LinkSettings;
import com.obddroid.link.Clock;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.ObdServiceCoordinator;
import com.obddroid.ui.picker.PickerSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.logging.Logger;

/**
 * Holds the app's active {@link ObdLink} for the whole process, so a connection outlives the
 * activity that opened it. The engine is {@link ProtocolEngine#NEW}; debug builds can pick the
 * old one with the setting {@link ProtocolEngine#PREF_KEY}, and a change takes effect at the
 * next connection, never in the middle of one. Release builds never build the old engine.
 *
 * <p>Screens register their listeners here rather than on a link: the service forwards the
 * active link's events, so listeners survive an engine switch. Events arrive on the main thread.
 */
public final class LinkService {

    private static final Logger log = Logger.getLogger("LinkService");

    private static final LinkService INSTANCE = new LinkService();

    /** Mutual exclusion for features that take the adapter over (formerly CommService.coordinator). */
    private final ObdServiceCoordinator coordinator = new ObdServiceCoordinator();

    private final LiveDataUsers liveDataUsers = new LiveDataUsers(this::current);

    private final List<ObdLink.Listener> listeners = new CopyOnWriteArrayList<>();

    private Context appContext;
    private Executor mainThread;
    private AbstractObdLink active;
    private volatile ConnectionMedium medium = ConnectionMedium.BLUETOOTH;
    private List<ObdLink.CustomValue> customValues = Collections.emptyList();
    private volatile VehicleStatus vehicleStatus = VehicleStatus.NONE;
    private volatile String connectionId;

    /**
     * The app's one value store, shared by every link the process creates, so observers keep
     * their subscriptions across an engine switch.
     */
    private final ValueStore values = new ValueStore(PidTable.standard(), Clock.SYSTEM);

    /** Forwards the active link's events to the service's listeners. */
    private final ObdLink.Listener forwarder = new ObdLink.Listener() {
        @Override
        public void onConnectionState(ConnectionState state) {
            if (state == ConnectionState.OFFLINE) {
                vehicleStatus = VehicleStatus.DISCONNECTED;
            }
            markConnection(state);
            for (ObdLink.Listener l : listeners) {
                l.onConnectionState(state);
            }
        }

        @Override
        public void onDeviceName(String name) {
            for (ObdLink.Listener l : listeners) {
                l.onDeviceName(name);
            }
        }

        @Override
        public void onMessage(String text) {
            for (ObdLink.Listener l : listeners) {
                l.onMessage(text);
            }
        }

        @Override
        public void onStatus(String status) {
            vehicleStatus = VehicleStatus.of(status);
            for (ObdLink.Listener l : listeners) {
                l.onStatus(status);
            }
        }

        @Override
        public void onEcuAddresses(Set<Integer> addresses) {
            for (ObdLink.Listener l : listeners) {
                l.onEcuAddresses(addresses);
            }
        }
    };

    /** The app uses {@link #get()}; tests make their own. */
    LinkService() {
    }

    public static LinkService get() {
        return INSTANCE;
    }

    /** Called once from the Application; the link itself is created on first use. */
    public synchronized void init(Context context) {
        if (appContext == null) {
            appContext = context.getApplicationContext();
            Handler main = new Handler(Looper.getMainLooper());
            mainThread = main::post;
        }
    }

    public ObdServiceCoordinator coordinator() {
        return coordinator;
    }

    /** The screens and the recording that need the live data polling. */
    public LiveDataUsers liveDataUsers() {
        return liveDataUsers;
    }

    /** The medium chosen in settings or by the adapter screen (formerly CommService.medium). */
    public ConnectionMedium medium() {
        return medium;
    }

    public void setMedium(ConnectionMedium medium) {
        if (medium != null) {
            this.medium = medium;
        }
    }

    /** The engine the setting asks for now. */
    public ProtocolEngine selectedEngine() {
        if (appContext == null) {
            return ProtocolEngine.NEW;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(appContext);
        return ProtocolEngine.fromPreference(prefs.getString(ProtocolEngine.PREF_KEY, null), BuildConfig.DEBUG);
    }

    /**
     * The active link. When the engine setting changed and the current link is idle (no
     * connection, no demo), it is replaced by one on the selected engine.
     */
    public synchronized ObdLink link() {
        if (appContext == null) {
            throw new IllegalStateException("LinkService.init was not called");
        }
        ProtocolEngine wanted = selectedEngine();
        if (active == null) {
            adopt(create(wanted));
        } else if (active.engine() != wanted && isIdle(active)) {
            log.info("protocol engine: " + active.engine() + " -> " + wanted);
            active.removeListener(forwarder);
            active.dispose();
            adopt(create(wanted));
        }
        return active;
    }

    /** The active link if one was created, without creating or switching. */
    public synchronized ObdLink current() {
        return active;
    }

    /** The app's value store, shared by every link. Usable before {@link #init}. */
    public ValueStore values() {
        return values;
    }

    /**
     * Replaces the user's custom values: their definitions go into the value store, and the
     * active link (and any link created later) is asked to read them. Creates no link: the custom
     * values are set at app start, before one is needed.
     *
     * <p>The whole list is set at app start and again after each change in the custom PID manager,
     * so only what changed is touched: a value that is still there and read the same way keeps its
     * reading. One that is gone, or has another request, formula or unit, loses it
     * ({@link ValueStore#register}). Setting the same values again does nothing; after a change,
     * values left alone as unavailable are tried again.
     *
     * <p>Any thread may call this, but one call at a time: of two that overlap, the store could keep
     * one list and the link the other.
     */
    public void setCustomValues(List<ObdLink.CustomValue> newValues) {
        List<ObdLink.CustomValue> copy = Collections.unmodifiableList(new ArrayList<>(newValues));
        ValueStore store = values;
        AbstractObdLink link;
        synchronized (this) {
            if (sameValues(customValues, copy)) {
                return;
            }
            Map<ValueKey, String> requests = new HashMap<>();
            for (ObdLink.CustomValue v : copy) {
                requests.put(v.definition().key(), v.request());
            }
            for (ObdLink.CustomValue old : customValues) {
                // The store does not know the requests, so another request is a removal to it
                ValueKey key = old.definition().key();
                if (!old.request().equals(requests.get(key))) {
                    store.unregister(key);
                }
            }
            // Unchanged ones too: the poller publishes only under the definition the store holds
            for (ObdLink.CustomValue v : copy) {
                store.register(v.definition());
            }
            customValues = copy;
            link = active;
        }
        if (link != null) {
            link.setCustomValues(copy);
        }
    }

    /** True if both lists hold the same values, read and shown the same way, in the same order. */
    private static boolean sameValues(List<ObdLink.CustomValue> a, List<ObdLink.CustomValue> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).request().equals(b.get(i).request())
                    || !sameDefinition(a.get(i).definition(), b.get(i).definition())) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameDefinition(ValueDefinition a, ValueDefinition b) {
        return a.source() == b.source()
                && a.key().equals(b.key())
                && Objects.equals(a.label(), b.label())
                && Objects.equals(a.description(), b.description())
                && Objects.equals(a.mnemonic(), b.mnemonic())
                && Objects.equals(a.unitMetric(), b.unitMetric())
                && Objects.equals(a.unitImperial(), b.unitImperial())
                && a.decimals() == b.decimals()
                && Double.compare(a.min(), b.min()) == 0
                && Double.compare(a.max(), b.max()) == 0
                && a.pollPeriodMillis() == b.pollPeriodMillis()
                && Objects.equals(a.formula(), b.formula());
    }

    /** The custom values last set. */
    public synchronized List<ObdLink.CustomValue> customValues() {
        return customValues;
    }

    /** The definitions of the custom values last set. */
    public synchronized List<ValueDefinition> customDefinitions() {
        List<ValueDefinition> out = new ArrayList<>(customValues.size());
        for (ObdLink.CustomValue v : customValues) {
            out.add(v.definition());
        }
        return out;
    }

    /** The vehicle side of the active link, from the engine's last reported status. */
    public VehicleStatus vehicleStatus() {
        return vehicleStatus;
    }

    /**
     * How the active link's last connection ended ({@link ObdLink#connectionEnd()}), whether or
     * not anyone listened then; NONE before any link exists.
     */
    public ConnectionEnd connectionEnd() {
        ObdLink l = current();
        return l != null ? l.connectionEnd() : ConnectionEnd.NONE;
    }

    /**
     * Names the adapter connection that is open or opening now, or null without one; the demo has
     * none. No two connections share a name, also not across app starts, so what was read on one can
     * be told from what was read on another, for a car that reports no VIN (obd-dw35).
     */
    public String connectionId() {
        return connectionId;
    }

    /** Runs before the service's listeners hear of the state, so they see the new connection's name. */
    private void markConnection(ConnectionState state) {
        if (state == ConnectionState.CONNECTING
                || (state == ConnectionState.CONNECTED && connectionId == null)) {
            connectionId = UUID.randomUUID().toString();
        } else if (state != ConnectionState.CONNECTED) {
            connectionId = null;
        }
    }

    /** True when requests can reach a vehicle: it answers, or the demo runs. */
    public boolean isVehicleReachable() {
        ObdLink l = current();
        return (l != null && l.isDemoRunning()) || vehicleStatus.isVehicleConnected();
    }

    /** The current link state, NONE before any link exists. */
    public ConnectionState state() {
        ObdLink l = current();
        return l != null ? l.state() : ConnectionState.NONE;
    }

    private static boolean isIdle(ObdLink link) {
        ConnectionState s = link.state();
        return !link.isDemoRunning() && s != ConnectionState.CONNECTED && s != ConnectionState.CONNECTING;
    }

    private AbstractObdLink create(ProtocolEngine engine) {
        AbstractObdLink link;
        // BuildConfig.DEBUG is false in release, so R8 drops the legacy branch there.
        if (BuildConfig.DEBUG && engine == ProtocolEngine.LEGACY) {
            link = new LegacyEngineLink(appContext, mainThread, values);
        } else {
            link = new NewEngineLink(appContext, mainThread, values, new NewEngineLink.Messages() {
                @Override
                public String unableToConnect() {
                    return appContext.getString(R.string.unabletoconnect);
                }

                @Override
                public String connectionLost() {
                    return appContext.getString(R.string.connectionlost);
                }

                @Override
                public String adapterNotResponding() {
                    return appContext.getString(R.string.adapter_not_responding);
                }
            });
            ((NewEngineLink) link).setOptions(() -> LinkSettings.fromPreferences(
                    PreferenceManager.getDefaultSharedPreferences(appContext)));
            ((NewEngineLink) link).setLiveSelection(() -> LiveSelection.load(
                    PreferenceManager.getDefaultSharedPreferences(appContext), values));
            ((NewEngineLink) link).setUsbSpeed(() -> PickerSettings.over(
                    PreferenceManager.getDefaultSharedPreferences(appContext)).baudRate());
        }
        return link;
    }

    /** Makes a new link the active one: its events are forwarded and it reads the custom values. */
    synchronized void adopt(AbstractObdLink link) {
        link.addListener(forwarder);
        if (!customValues.isEmpty()) {
            link.setCustomValues(customValues);
        }
        active = link;
    }

    public void addListener(ObdLink.Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(ObdLink.Listener listener) {
        listeners.remove(listener);
    }
}
