package com.obddroid.telemetry;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationListenerCompat;
import androidx.preference.PreferenceManager;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveSelection;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.utils.DebugLog;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Captures device GPS telemetry and publishes it as phone-sensor values in the app's
 * {@link ValueStore} (reserved PIDs F100-F104, spec 6.4), so the rest of the app (live data,
 * CSV logging, remote telemetry) can consume it just like vehicle data.
 *
 * <p>There is one for the whole app ({@link #get}), because its values are shared. A screen that
 * shows them calls {@link #start} and, when it closes, {@link #release}. A CSV recording and
 * Remote Telemetry go on after the screen closes: they call {@link #keepOn}, so the values they
 * take do not stop with the screen. With the last of all these the phone is no longer listened to.
 */
public class GpsTelemetryManager implements LocationListenerCompat {

    private static final String TAG = "GpsTelemetry";

    private static final int CUSTOM_PID_BASE = 0xF100;

    /**
     * How long after a GPS fix a network one is not needed. GPS is asked for a fix every second;
     * the network's are rougher and come without speed and bearing.
     */
    private static final long GPS_FIX_CURRENT_NANOS = 5_000_000_000L;

    /**
     * How long the readings stay after the last fix when no other comes, as in a tunnel: ten fixes
     * of the GPS missed. Longer than {@link #GPS_FIX_CURRENT_NANOS} and a few of the network's
     * two-second intervals, so where there is no GPS the network's position can take over first.
     * Track Mode's recorder drops its last fix after the same time.
     */
    public static final long READINGS_CURRENT_NANOS = 10_000_000_000L;

    /** How often the age of the last fix is looked at while there are readings from it. */
    static final long AGE_CHECK_MILLIS = 1000L;

    /** The time and the timer, both of the main thread; a test has its own. */
    interface Clock {
        /** Time that also passes while the phone sleeps. */
        long elapsedNanos();

        void postDelayed(Runnable task, long delayMillis);

        void remove(Runnable task);
    }

    /** Latitude, in degrees. */
    public static final ValueKey LATITUDE = GpsField.LATITUDE.key();
    /** Longitude, in degrees. */
    public static final ValueKey LONGITUDE = GpsField.LONGITUDE.key();

    /** Settings key: true once the GPS values were added to a saved "Values to read" selection. */
    static final String PREF_VALUES_OFFERED = "gps_telemetry_values_offered";

    /** The keys of every GPS value. */
    static List<ValueKey> valueKeys() {
        List<ValueKey> keys = new ArrayList<>();
        for (GpsField field : GpsField.values()) {
            keys.add(field.key());
        }
        return keys;
    }

    /**
     * Adds the GPS values to a saved "Values to read" selection the first time GPS is switched
     * on with one, so they show in Live Data ({@link LiveSelection#offerOnce}).
     *
     * @return true if this call added them
     */
    static boolean offerValues(SharedPreferences preferences) {
        return LiveSelection.offerOnce(preferences, PREF_VALUES_OFFERED, valueKeys());
    }

    /** True for the reserved PIDs of the GPS values. */
    public static boolean isGpsPid(int pid) {
        return pid >= CUSTOM_PID_BASE && pid < CUSTOM_PID_BASE + GpsField.values().length;
    }

    private final Context appContext;
    private final LocationManager locationManager;
    private final ValueStore store;
    private final Map<GpsField, ValueDefinition> definitions = new EnumMap<>(GpsField.class);
    private final Map<String, TelemetryFieldLoader.FieldDefinition> customFields;

    /** The screens that switched it on; empty when not active. */
    private final Set<Object> users = new HashSet<>();
    /** What runs without a screen and takes the values if there are any; also while not active. */
    private final Set<Object> keepers = new HashSet<>();
    private boolean active = false;
    /** The fix the values are from, or null. */
    private Location shownFix;
    /** When {@link #shownFix} came, on the {@link #clock}. */
    private long shownFixNanos;
    private Clock clock = new PhoneClock();
    private final Runnable ageCheck = this::dropReadingsOfAnOldFix;

    private static GpsTelemetryManager instance;

    /** The app's one manager, made on first use. */
    @MainThread
    public static GpsTelemetryManager get(@NonNull Context context) {
        if (instance == null) {
            instance = new GpsTelemetryManager(context);
        }
        return instance;
    }

    private GpsTelemetryManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.locationManager = (LocationManager) appContext.getSystemService(Context.LOCATION_SERVICE);
        this.store = LinkService.get().values();

        // Load custom field definitions from CSV if available
        this.customFields = TelemetryFieldLoader.loadGpsFields(context);
    }

    /** For tests, while GPS is off; null for the phone's own clock again. */
    void setClock(@Nullable Clock clock) {
        this.clock = clock != null ? clock : new PhoneClock();
    }

    public boolean isActive() {
        return active;
    }

    /**
     * Switches GPS on for a user, if it is not on yet. Without the location permission it stays
     * off; call this again once it is granted.
     *
     * @param user who needs the values, the screen; to be given to {@link #release}
     */
    @MainThread
    public void start(@NonNull Object user) {
        if (!active) {
            if (locationManager == null) {
                Log.w(TAG, "LocationManager unavailable");
                return;
            }

            registerDataItems();
            requestLocationUpdates();
            if (!active) {
                return;
            }
            offerValues(PreferenceManager.getDefaultSharedPreferences(appContext));
        }
        users.add(user);
    }

    /**
     * Keeps GPS on after the screens close, for something that runs without one. Does not
     * switch it on, now or later: only the person does that, in Live Data.
     *
     * @param keeper the recording or the like; to be given to {@link #release} when it ends
     */
    @MainThread
    public void keepOn(@NonNull Object keeper) {
        keepers.add(keeper);
    }

    /**
     * A user or keeper is gone. With the last one GPS goes off and the readings are dropped,
     * so an old one is not taken for the current one. The definitions stay: the values can still
     * be chosen in Settings, which only lists what is registered.
     */
    @MainThread
    public void release(@NonNull Object userOrKeeper) {
        users.remove(userOrKeeper);
        keepers.remove(userOrKeeper);
        if (!active || !users.isEmpty() || !keepers.isEmpty()) {
            return;
        }
        stopListening();
        dropReadings();
    }

    /** Switches GPS off whoever uses it, because the person asked for it. */
    @MainThread
    public void stop() {
        users.clear();
        stopListening();

        // Unregister the GPS fields so they disappear from Live Data
        unregisterDataItems();
    }

    private void stopListening() {
        if (active) {
            locationManager.removeUpdates(this);
            active = false;
            forgetFix();
        }
    }

    private void forgetFix() {
        shownFix = null;
        clock.remove(ageCheck);
    }

    /**
     * Fixes can stop without a word while the provider stays on: in a tunnel, or with the app in
     * the background. The last one is then not where the phone is any more. Looked at every second
     * and not once after the whole time, because a posted task waits while the phone sleeps.
     */
    private void dropReadingsOfAnOldFix() {
        if (shownFix == null) {
            return;
        }
        if (clock.elapsedNanos() - shownFixNanos < READINGS_CURRENT_NANOS) {
            clock.postDelayed(ageCheck, AGE_CHECK_MILLIS);
            return;
        }
        forgetFix();
        dropReadings();
    }

    private void dropReadings() {
        for (GpsField field : definitions.keySet()) {
            dropReading(field);
        }
    }

    /** Takes a value's reading away, if it has one; what shows, records or shares it is told. */
    private void dropReading(GpsField field) {
        ValueDefinition definition = definitions.get(field);
        if (definition != null && store.get(definition.key()) != null) {
            store.unregister(definition.key());
            store.register(definition);
        }
    }

    private void unregisterDataItems() {
        DebugLog.d(TAG, "Unregistering " + definitions.size() + " GPS fields");
        for (ValueDefinition definition : definitions.values()) {
            store.unregister(definition.key());
        }
        definitions.clear();
    }

    private void registerDataItems() {
        for (GpsField field : GpsField.values()) {
            if (definitions.containsKey(field)) {
                continue;
            }

            // Use custom CSV label if available, otherwise fall back to string resource
            String description;
            TelemetryFieldLoader.FieldDefinition customField = customFields.get(field.mnemonic.toLowerCase(Locale.ROOT));
            if (customField != null) {
                description = customField.label;
                DebugLog.d(TAG, "Using custom label for " + field.mnemonic + ": " + description);
            } else {
                description = appContext.getString(field.labelResId);
            }

            ValueDefinition definition = SensorValues.define(field.pid(), field.mnemonic, description,
                    field.units, field.decimals, field.min, field.max);
            store.register(definition);
            definitions.put(field, definition);

            DebugLog.d(TAG, "Registered GPS field: " + field.mnemonic + " as " + definition.key());
        }
        DebugLog.d(TAG, "Total GPS fields registered: " + definitions.size());
    }

    @SuppressLint("MissingPermission")
    private void requestLocationUpdates() {
        boolean fineGranted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean coarseGranted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;

        if (!fineGranted && !coarseGranted) {
            Log.w(TAG, "Location permission not granted");
            return;
        }

        active = true;

        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                1000L,
                0f,
                this,
                Looper.getMainLooper()
            );
        } catch (IllegalArgumentException ignored) {
            // This phone has no GPS provider; the network one may do.
        } catch (SecurityException ex) {
            Log.e(TAG, "Unable to request GPS provider updates", ex);
        }

        try {
            locationManager.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                2000L,
                0f,
                this,
                Looper.getMainLooper()
            );
        } catch (IllegalArgumentException ignored) {
            // Network provider not available, ignore.
        } catch (SecurityException ex) {
            Log.e(TAG, "Unable to request network provider updates", ex);
        }
    }

    @Override
    public void onLocationChanged(@NonNull Location location) {
        if (!active || isNetworkFixNotNeeded(location)) {
            return;
        }
        shownFix = location;
        shownFixNanos = clock.elapsedNanos();
        clock.remove(ageCheck);
        clock.postDelayed(ageCheck, AGE_CHECK_MILLIS);
        DebugLog.d(TAG, "GPS location update: lat=" + location.getLatitude() + ", lon=" + location.getLongitude());
        updateField(GpsField.LATITUDE, location.getLatitude());
        updateField(GpsField.LONGITUDE, location.getLongitude());
        updateField(GpsField.ALTITUDE, location.hasAltitude() ? location.getAltitude() : null);
        updateField(GpsField.BEARING, location.hasBearing() ? (double) normaliseBearing(location.getBearing()) : null);
        double speedKmh = location.hasSpeed() ? location.getSpeed() * 3.6 : Double.NaN;
        updateField(GpsField.SPEED, Double.isNaN(speedKmh) ? null : speedKmh);
    }

    @Override public void onProviderEnabled(@NonNull String provider) { }

    /** The provider the values are from was switched off: they are not current any more. */
    @Override
    public void onProviderDisabled(@NonNull String provider) {
        if (shownFix != null && provider.equals(shownFix.getProvider())) {
            forgetFix();
            dropReadings();
        }
    }

    /** True for a network fix that would only take away the speed of a GPS fix just before it. */
    private boolean isNetworkFixNotNeeded(Location location) {
        return shownFix != null
                && LocationManager.NETWORK_PROVIDER.equals(location.getProvider())
                && LocationManager.GPS_PROVIDER.equals(shownFix.getProvider())
                && location.getElapsedRealtimeNanos() - shownFix.getElapsedRealtimeNanos() < GPS_FIX_CURRENT_NANOS;
    }

    private double normaliseBearing(float bearing) {
        if (bearing < 0f) {
            return (bearing % 360f) + 360f;
        }
        return bearing % 360f;
    }

    /** @param value null if the fix has none: the reading of an earlier fix then goes */
    private void updateField(GpsField field, @Nullable Double value) {
        if (!definitions.containsKey(field)) {
            return;
        }
        if (value == null) {
            dropReading(field);
            return;
        }
        double clipped = clamp(value, field.min, field.max);
        store.publish(ValueStore.RESERVED_SERVICE, field.pid(), field.field(), clipped, null);
    }

    private double clamp(double value, double min, double max) {
        if (min != Double.NEGATIVE_INFINITY && value < min) {
            return min;
        }
        if (max != Double.POSITIVE_INFINITY && value > max) {
            return max;
        }
        return value;
    }

    private static final class PhoneClock implements Clock {
        private final Handler handler = new Handler(Looper.getMainLooper());

        @Override
        public long elapsedNanos() {
            return SystemClock.elapsedRealtimeNanos();
        }

        @Override
        public void postDelayed(Runnable task, long delayMillis) {
            handler.postDelayed(task, delayMillis);
        }

        @Override
        public void remove(Runnable task) {
            handler.removeCallbacks(task);
        }
    }

    private enum GpsField {
        LATITUDE("GPS_LATITUDE", R.string.gps_field_latitude, "°", -90d, 90d, 6),
        LONGITUDE("GPS_LONGITUDE", R.string.gps_field_longitude, "°", -180d, 180d, 6),
        ALTITUDE("GPS_ALTITUDE", R.string.gps_field_altitude, "m", -500d, 10000d, 1),
        BEARING("GPS_BEARING", R.string.gps_field_bearing, "°", 0d, 360d, 1),
        SPEED("GPS_SPEED", R.string.gps_field_speed, "km/h", 0d, 300d, 1);

        final String mnemonic;
        final int labelResId;
        final String units;
        final double min;
        final double max;
        final int decimals;

        GpsField(String mnemonic, int labelResId, String units, double min, double max, int decimals) {
            this.mnemonic = mnemonic;
            this.labelResId = labelResId;
            this.units = units;
            this.min = min;
            this.max = max;
            this.decimals = decimals;
        }

        int pid() {
            return CUSTOM_PID_BASE + ordinal();
        }

        String field() {
            return SensorValues.field(mnemonic);
        }

        ValueKey key() {
            return ValueKey.of(ValueStore.RESERVED_SERVICE, pid(), field());
        }
    }
}
