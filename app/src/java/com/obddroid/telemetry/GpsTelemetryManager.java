package com.obddroid.telemetry;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.os.Looper;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Captures device GPS telemetry and publishes it as phone-sensor values in the app's
 * {@link ValueStore} (reserved PIDs F100-F104, spec 6.4), so the rest of the app (live data,
 * CSV logging, remote telemetry) can consume it just like vehicle data.
 */
public class GpsTelemetryManager implements LocationListenerCompat {

    private static final String TAG = "GpsTelemetry";

    private static final int CUSTOM_PID_BASE = 0xF100;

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

    private boolean active = false;

    public GpsTelemetryManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.locationManager = (LocationManager) appContext.getSystemService(Context.LOCATION_SERVICE);
        this.store = LinkService.get().values();

        // Load custom field definitions from CSV if available
        this.customFields = TelemetryFieldLoader.loadGpsFields(context);
    }

    public boolean isActive() {
        return active;
    }

    @MainThread
    public void start() {
        if (active) {
            return;
        }
        if (locationManager == null) {
            Log.w(TAG, "LocationManager unavailable");
            return;
        }

        registerDataItems();
        requestLocationUpdates();
        if (active) {
            offerValues(PreferenceManager.getDefaultSharedPreferences(appContext));
        }
    }

    @MainThread
    public void stop() {
        if (!active || locationManager == null) {
            return;
        }
        locationManager.removeUpdates(this);
        active = false;

        // Unregister the GPS fields so they disappear from Live Data
        unregisterDataItems();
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
        if (!active) {
            return;
        }
        DebugLog.d(TAG, "GPS location update: lat=" + location.getLatitude() + ", lon=" + location.getLongitude());
        updateField(GpsField.LATITUDE, location.getLatitude());
        updateField(GpsField.LONGITUDE, location.getLongitude());
        updateField(GpsField.ALTITUDE, location.hasAltitude() ? location.getAltitude() : null);
        updateField(GpsField.BEARING, location.hasBearing() ? (double) normaliseBearing(location.getBearing()) : null);
        double speedKmh = location.hasSpeed() ? location.getSpeed() * 3.6 : Double.NaN;
        updateField(GpsField.SPEED, Double.isNaN(speedKmh) ? null : speedKmh);
    }

    @Override public void onProviderEnabled(@NonNull String provider) { }
    @Override public void onProviderDisabled(@NonNull String provider) { }

    private double normaliseBearing(float bearing) {
        if (bearing < 0f) {
            return (bearing % 360f) + 360f;
        }
        return bearing % 360f;
    }

    private void updateField(GpsField field, @Nullable Double value) {
        if (value == null || !definitions.containsKey(field)) {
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
