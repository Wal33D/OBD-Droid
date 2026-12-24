package com.obddroid.telemetry;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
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
 * Streams device motion sensor data (accelerometer) into the app's {@link ValueStore} as
 * phone-sensor values (reserved PIDs F120-F122, spec 6.4), so it can be graphed, logged, and
 * exported alongside standard OBD telemetry.
 */
public class SensorTelemetryManager implements SensorEventListener {

    private static final String TAG = "SensorTelemetry";
    private static final int CUSTOM_PID_BASE = 0xF120;

    /** Acceleration along the phone's X axis, in m/s². */
    public static final ValueKey ACC_X = DataField.ACC_X.key();
    /** Acceleration along the phone's Y axis, in m/s². */
    public static final ValueKey ACC_Y = DataField.ACC_Y.key();

    /** Settings key: true once the motion values were added to a saved "Values to read" selection. */
    static final String PREF_VALUES_OFFERED = "sensor_telemetry_values_offered";

    /** The keys of every motion value. */
    static List<ValueKey> valueKeys() {
        List<ValueKey> keys = new ArrayList<>();
        for (DataField field : DataField.values()) {
            keys.add(field.key());
        }
        return keys;
    }

    /**
     * Adds the motion values to a saved "Values to read" selection the first time the motion
     * sensor is switched on with one, so they show in Live Data ({@link LiveSelection#offerOnce}).
     *
     * @return true if this call added them
     */
    static boolean offerValues(SharedPreferences preferences) {
        return LiveSelection.offerOnce(preferences, PREF_VALUES_OFFERED, valueKeys());
    }

    /** True for the reserved PIDs of the motion values. */
    public static boolean isMotionPid(int pid) {
        return pid >= CUSTOM_PID_BASE && pid < CUSTOM_PID_BASE + DataField.values().length;
    }

    private final Context appContext;
    private final SensorManager sensorManager;
    private final ValueStore store;
    private final Map<DataField, ValueDefinition> definitions = new EnumMap<>(DataField.class);
    private final Map<String, TelemetryFieldLoader.FieldDefinition> customFields;

    private Sensor accelerometer;
    private boolean active = false;

    public SensorTelemetryManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.sensorManager = (SensorManager) appContext.getSystemService(Context.SENSOR_SERVICE);
        this.store = LinkService.get().values();

        // Load custom field definitions from CSV if available
        this.customFields = TelemetryFieldLoader.loadMotionFields(context);
    }

    public boolean isActive() {
        return active;
    }

    @MainThread
    public void start() {
        if (active) {
            return;
        }
        if (sensorManager == null) {
            Log.w(TAG, "SensorManager unavailable");
            return;
        }
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accelerometer == null) {
            Log.w(TAG, "Accelerometer sensor not available on this device");
            return;
        }

        registerDataItems();
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI);
        active = true;
        offerValues(PreferenceManager.getDefaultSharedPreferences(appContext));
    }

    @MainThread
    public void stop() {
        if (!active || sensorManager == null) {
            return;
        }
        sensorManager.unregisterListener(this);
        active = false;

        // Unregister the sensor fields so they disappear from Live Data
        unregisterDataItems();
    }

    private void unregisterDataItems() {
        DebugLog.d(TAG, "Unregistering " + definitions.size() + " sensor fields");
        for (ValueDefinition definition : definitions.values()) {
            store.unregister(definition.key());
        }
        definitions.clear();
    }

    private void registerDataItems() {
        for (DataField field : DataField.values()) {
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
        }
        DebugLog.d(TAG, "Sensor fields registered: " + definitions.size());
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!active || event.sensor == null || event.values == null || event.values.length < 3) {
            return;
        }
        updateField(DataField.ACC_X, event.values[0]);
        updateField(DataField.ACC_Y, event.values[1]);
        updateField(DataField.ACC_Z, event.values[2]);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No-op
    }

    private void updateField(DataField field, float value) {
        if (!definitions.containsKey(field)) {
            return;
        }
        double clipped = clamp(value, field.min, field.max);
        store.publish(ValueStore.RESERVED_SERVICE, field.pid(), field.field(), clipped, null);
    }

    private double clamp(double value, double min, double max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    private enum DataField {
        ACC_X("ACC_X", R.string.sensor_field_acc_x, "m/s²", -9.81d, 9.81d, 2),
        ACC_Y("ACC_Y", R.string.sensor_field_acc_y, "m/s²", -9.81d, 9.81d, 2),
        ACC_Z("ACC_Z", R.string.sensor_field_acc_z, "m/s²", -9.81d, 9.81d, 2);

        final String mnemonic;
        final int labelResId;
        final String units;
        final double min;
        final double max;
        final int decimals;

        DataField(String mnemonic, int labelResId, String units, double min, double max, int decimals) {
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
