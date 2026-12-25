package com.obddroid.link.value;

import com.obddroid.link.Clock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidDefinition;
import com.obddroid.link.decode.PidField;
import com.obddroid.link.decode.PidTable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The latest value of everything the app shows, keyed by service, PID, field and ECU (spec 2.2,
 * C18, C19). Polling and one-shot reads put decoded values in; custom formulas and phone sensors
 * publish theirs under registered definitions in the reserved range. UI and features observe.
 *
 * <p>Thread-safe. Observers are called on the thread that changed the store (for vehicle values,
 * the link's I/O thread), never while the store's lock is held; UI code must post to the main
 * thread. An observer that throws does not stop the others.
 */
public final class ValueStore {

    /** Wildcard for {@link #observe} and {@link #clear(int)}. */
    public static final int ANY = -1;
    /** The service that custom and sensor values use (OBD-Droid's {@code custom/} tables). */
    public static final int RESERVED_SERVICE = 0x01;
    /** First PID of the range reserved for custom and sensor values (spec 6.4). */
    public static final int RESERVED_PID_FIRST = 0xF100;
    /** Last PID of the reserved range. */
    public static final int RESERVED_PID_LAST = 0xF1FF;

    /** Receives changes. Every method has an empty default. */
    public interface Observer {

        /** A value arrived. {@code atMillis} is the store's clock reading. */
        default void onValue(ValueKey key, DecodedValue value, long atMillis) {
        }

        /** The PID stopped answering and is no longer polled (spec 5.2, {@code data_disable_max}). */
        default void onUnavailable(int service, int pid) {
        }

        /** Values of a service were cleared ({@link #ANY}: all). */
        default void onCleared(int service) {
        }

        /**
         * The connection to the vehicle ended or was replaced, and something this observer
         * watches went with it ({@link #clearVehicleValues()}). Ask the store what is left.
         */
        default void onVehicleValuesCleared() {
        }

        /**
         * The reading or the unavailable mark of one custom or sensor value was dropped, because
         * its definition was removed or now stands for something else ({@link #register},
         * {@link #unregister}). There is nothing to show until a new reading arrives, so an
         * observer that does not tell the two apart hears {@link #onUnavailable}.
         */
        default void onDropped(ValueKey key) {
            onUnavailable(key.service(), key.pid());
        }
    }

    /** Stops an observation. */
    public interface Subscription {
        void cancel();
    }

    private static final class Entry {
        final DecodedValue value;
        final long at;

        Entry(DecodedValue value, long at) {
            this.value = value;
            this.at = at;
        }
    }

    private static final class Watch {
        final int service;
        final int pid;
        final Observer observer;

        Watch(int service, int pid, Observer observer) {
            this.service = service;
            this.pid = pid;
            this.observer = observer;
        }

        boolean matches(int s, int p) {
            return (service == ANY || service == s) && (pid == ANY || pid == p);
        }
    }

    private final PidTable table;
    private final Clock clock;
    private final Map<ValueKey, Entry> values = new LinkedHashMap<>();
    private final Map<ValueKey, ValueDefinition> registered = new LinkedHashMap<>();
    private final Map<ValueKey, ValueDefinition> standard = new HashMap<>();
    private final Set<Long> unavailable = new HashSet<>();
    private final List<Watch> watches = new CopyOnWriteArrayList<>();

    /**
     * @param table definitions of the standard PIDs, or null to know only registered ones
     * @param clock the source of value timestamps
     */
    public ValueStore(PidTable table, Clock clock) {
        this.table = table;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** True for the service/PID range of custom and sensor values, which is never sent (spec 6.4). */
    public static boolean isReserved(int service, int pid) {
        return service == RESERVED_SERVICE && pid >= RESERVED_PID_FIRST && pid <= RESERVED_PID_LAST;
    }

    // ---- definitions -------------------------------------------------------------------------

    /**
     * Registers a custom or sensor definition (C19), or overrides the metadata of a standard one.
     * Custom and sensor values must use the reserved range; standard ones must not.
     *
     * <p>A custom or sensor value registered again as the same value keeps its reading and its
     * unavailable mark. If the key now stands for another value (another source, formula, metric
     * unit or mnemonic), both are dropped and observers are told ({@link Observer#onDropped}).
     * The request that reads a custom value is not part of its definition: a caller that changes
     * only the request must give the definition another mnemonic, or unregister it first.
     */
    public void register(ValueDefinition definition) {
        boolean reserved = isReserved(definition.service(), definition.pid());
        if (definition.source() == ValueDefinition.Source.STANDARD) {
            if (reserved || definition.pid() < 0 || definition.pid() > 0xFF) {
                throw new IllegalArgumentException("standard values use PIDs 00-FF: " + definition);
            }
        } else if (!reserved) {
            throw new IllegalArgumentException(String.format(java.util.Locale.ROOT,
                    "custom and sensor values use service %02X, PIDs %04X-%04X: %s",
                    RESERVED_SERVICE, RESERVED_PID_FIRST, RESERVED_PID_LAST, definition));
        }
        ValueKey key = definition.key();
        boolean dropped;
        synchronized (this) {
            ValueDefinition old = registered.put(key, definition);
            dropped = reserved && !sameValue(old, definition) && drop(key);
        }
        if (dropped) {
            tellDropped(key);
        }
    }

    /**
     * Removes a registered definition. A custom or sensor value loses its reading and its
     * unavailable mark with it, and observers are told ({@link Observer#onDropped}); a standard
     * value goes back to the PID table's definition and keeps what the vehicle answered.
     */
    public void unregister(ValueKey key) {
        ValueKey plain = ValueKey.of(key.service(), key.pid(), key.field());
        boolean dropped;
        synchronized (this) {
            ValueDefinition old = registered.remove(plain);
            dropped = old != null && old.source() != ValueDefinition.Source.STANDARD && drop(plain);
        }
        if (dropped) {
            tellDropped(plain);
        }
    }

    /** True if a reading taken under {@code old} (may be null) is also one of {@code now}. */
    private static boolean sameValue(ValueDefinition old, ValueDefinition now) {
        return old != null
                && old.source() == now.source()
                && Objects.equals(old.formula(), now.formula())
                && Objects.equals(old.unitMetric(), now.unitMetric())
                && Objects.equals(old.mnemonic(), now.mnemonic());
    }

    /** Drops a field's readings from every ECU and its PID's mark; true if there was one. Hold the lock. */
    private boolean drop(ValueKey key) {
        boolean hadReading = values.keySet().removeIf(k -> k.service() == key.service() && k.pid() == key.pid()
                && k.field().equals(key.field()));
        boolean hadMark = unavailable.remove(pidKey(key.service(), key.pid()));
        return hadReading || hadMark;
    }

    /** Call without the lock. */
    private void tellDropped(ValueKey key) {
        for (Watch w : watches) {
            if (w.matches(key.service(), key.pid())) {
                safely(() -> w.observer.onDropped(key));
            }
        }
    }

    /** Registered definitions, in registration order. */
    public synchronized List<ValueDefinition> registeredDefinitions() {
        return Collections.unmodifiableList(new ArrayList<>(registered.values()));
    }

    /**
     * Every value one service can hold, for pickers: for Services 01 and 02 the standard table's
     * fields in PID order (supported-PID bitmaps left out; a registered override takes the
     * place of the standard field it overrides), then the service's other registered
     * definitions in registration order.
     */
    public synchronized List<ValueDefinition> definitions(int service) {
        Map<ValueKey, ValueDefinition> out = new LinkedHashMap<>();
        if (table != null && (service == 0x01 || service == 0x02)) {
            for (int pid : table.pids()) {
                if (pid < 0 || pid > 0xFF) {
                    continue;
                }
                for (PidField f : table.definition(pid).fields()) {
                    if (f.kind() != PidField.Kind.BITMAP) {
                        ValueDefinition d = definition(service, pid, f.key());
                        out.put(d.key(), d);
                    }
                }
            }
        }
        for (ValueDefinition d : registered.values()) {
            if (d.service() == service) {
                out.putIfAbsent(d.key(), d);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(out.values()));
    }

    /**
     * The definition of a value: a registered one, else the standard table's (Services 01 and
     * 02); null if unknown.
     */
    public synchronized ValueDefinition definition(int service, int pid, String field) {
        ValueKey key = ValueKey.of(service, pid, field);
        ValueDefinition d = registered.get(key);
        if (d != null) {
            return d;
        }
        d = standard.get(key);
        if (d == null && table != null && (service == 0x01 || service == 0x02) && pid >= 0 && pid <= 0xFF) {
            PidDefinition pd = table.definition(pid);
            PidField f = pd == null ? null : pd.field(field);
            if (f != null) {
                d = ValueDefinition.fromField(service, f);
                standard.put(key, d);
            }
        }
        return d;
    }

    // ---- values ------------------------------------------------------------------------------

    /** Stores a decoded value and tells observers. */
    public void put(DecodedValue value) {
        putAll(Collections.singletonList(value));
    }

    /** Stores decoded values and tells observers, in order. */
    public void putAll(Collection<DecodedValue> decoded) {
        List<Object[]> events = new ArrayList<>(decoded.size());
        synchronized (this) {
            long now = clock.nowMillis();
            for (DecodedValue v : decoded) {
                ValueKey key = ValueKey.of(v);
                values.put(key, new Entry(v, now));
                unavailable.remove(pidKey(v.service(), v.pid()));
                events.add(new Object[] {key, v, now});
            }
        }
        for (Object[] e : events) {
            ValueKey key = (ValueKey) e[0];
            for (Watch w : watches) {
                if (w.matches(key.service(), key.pid())) {
                    safely(() -> w.observer.onValue(key, (DecodedValue) e[1], (Long) e[2]));
                }
            }
        }
    }

    /**
     * Publishes a custom or sensor value under its registered definition (spec 6.4). Nothing is
     * sent to the vehicle.
     *
     * @param value the number in metric units, or NaN with {@code text} for a text value
     * @throws IllegalArgumentException if no custom or sensor definition is registered for the key
     */
    public void publish(int service, int pid, String field, double value, String text) {
        ValueDefinition d;
        synchronized (this) {
            d = registered.get(ValueKey.of(service, pid, field));
        }
        if (d == null || d.source() == ValueDefinition.Source.STANDARD) {
            throw new IllegalArgumentException("no custom or sensor definition registered for "
                    + ValueKey.of(service, pid, field));
        }
        put(DecodedValue.computed(service, pid, field, d.label(), d.unitMetric(), d.decimals(), value, text));
    }

    /** Marks a PID unavailable (spec 5.2) and tells observers; cleared when a value arrives. */
    public void markUnavailable(int service, int pid) {
        synchronized (this) {
            if (!unavailable.add(pidKey(service, pid))) {
                return;
            }
        }
        for (Watch w : watches) {
            if (w.matches(service, pid)) {
                safely(() -> w.observer.onUnavailable(service, pid));
            }
        }
    }

    /** Re-enables a PID marked unavailable (a user action, spec 5.2). */
    public synchronized void clearUnavailable(int service, int pid) {
        unavailable.remove(pidKey(service, pid));
    }

    public synchronized boolean isUnavailable(int service, int pid) {
        return unavailable.contains(pidKey(service, pid));
    }

    /** The value stored under the key, or null. */
    public synchronized DecodedValue get(ValueKey key) {
        Entry e = values.get(key);
        return e == null ? null : e.value;
    }

    /** When the value under the key arrived (store clock), or -1. */
    public synchronized long timestamp(ValueKey key) {
        Entry e = values.get(key);
        return e == null ? -1L : e.at;
    }

    /** The newest value of a field from any ECU, or null. */
    public synchronized DecodedValue latest(int service, int pid, String field) {
        Entry best = null;
        for (Map.Entry<ValueKey, Entry> e : values.entrySet()) {
            ValueKey k = e.getKey();
            if (k.service() == service && k.pid() == pid && k.field().equals(field)
                    && (best == null || e.getValue().at >= best.at)) {
                best = e.getValue();
            }
        }
        return best == null ? null : best.value;
    }

    /** Every stored value of a service and PID ({@link #ANY} allowed for either), all fields and ECUs. */
    public synchronized List<DecodedValue> values(int service, int pid) {
        List<DecodedValue> out = new ArrayList<>();
        for (Map.Entry<ValueKey, Entry> e : values.entrySet()) {
            ValueKey k = e.getKey();
            if ((service == ANY || k.service() == service) && (pid == ANY || k.pid() == pid)) {
                out.add(e.getValue().value);
            }
        }
        return out;
    }

    /** Removes the values of a service ({@link #ANY}: all) and tells observers. Definitions stay. */
    public void clear(int service) {
        synchronized (this) {
            values.keySet().removeIf(k -> service == ANY || k.service() == service);
            unavailable.removeIf(k -> service == ANY || (int) (k >>> 32) == service);
        }
        for (Watch w : watches) {
            if (w.service == ANY || service == ANY || w.service == service) {
                safely(() -> w.observer.onCleared(service));
            }
        }
    }

    /**
     * Removes what was read from the vehicle, for a connection that ended or is replaced, so that
     * nothing of the previous connection or vehicle is given as current: every value and every
     * unavailable mark, except those of registered phone sensor values, which the vehicle has no
     * part in. Definitions stay. Observers that watch something removed are told.
     */
    public void clearVehicleValues() {
        Set<Long> removed = new HashSet<>();
        synchronized (this) {
            Set<Long> sensors = new HashSet<>();
            for (ValueDefinition d : registered.values()) {
                if (d.source() == ValueDefinition.Source.SENSOR) {
                    sensors.add(pidKey(d.service(), d.pid()));
                }
            }
            for (ValueKey k : values.keySet()) {
                removed.add(pidKey(k.service(), k.pid()));
            }
            removed.addAll(unavailable);
            removed.removeAll(sensors);
            values.keySet().removeIf(k -> removed.contains(pidKey(k.service(), k.pid())));
            unavailable.removeAll(removed);
        }
        if (removed.isEmpty()) {
            return;
        }
        for (Watch w : watches) {
            for (long pid : removed) {
                if (w.matches((int) (pid >>> 32), (int) pid)) {
                    safely(w.observer::onVehicleValuesCleared);
                    break;
                }
            }
        }
    }

    // ---- observation -------------------------------------------------------------------------

    /** Observes values of a service and PID; {@link #ANY} matches every service or PID. */
    public Subscription observe(int service, int pid, Observer observer) {
        final Watch w = new Watch(service, pid, Objects.requireNonNull(observer, "observer"));
        watches.add(w);
        return () -> watches.remove(w);
    }

    /** Observes everything. */
    public Subscription observeAll(Observer observer) {
        return observe(ANY, ANY, observer);
    }

    /** One failing observer must not keep the others, or the I/O thread, from running. */
    private static void safely(Runnable call) {
        try {
            call.run();
        } catch (RuntimeException e) {
            // ignored: observers own their errors
        }
    }

    private static long pidKey(int service, int pid) {
        return ((long) service << 32) | (pid & 0xFFFFFFFFL);
    }
}
