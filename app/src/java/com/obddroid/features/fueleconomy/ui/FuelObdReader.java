package com.obddroid.features.fueleconomy.ui;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.logging.Logger;

/**
 * The live OBD values the fuel economy screen reads from the app's {@link ValueStore} (Service 01,
 * metric units). Without a value, what the screen shows is NaN or null, and what only goes into the fuel
 * rate has a fallback.
 */
final class FuelObdReader {

    private static final Logger log = Logger.getLogger(FuelObdReader.class.getName());

    /**
     * The Service 01 PIDs read below. The screen asks the link for them when it starts live data,
     * so it has them whatever the setting "Values to read" says (docs/ui-spec.md 3.2).
     */
    static final Set<Integer> PIDS = Collections.unmodifiableSet(new LinkedHashSet<>(
            Arrays.asList(0x0D, 0x0C, 0x04, 0x11, 0x0B, 0x0F, 0x2F)));

    private final ValueStore store;

    FuelObdReader() {
        this(LinkService.get().values());
    }

    FuelObdReader(ValueStore store) {
        this.store = store;
    }

    /** Vehicle speed (PID 0x0D) in mph; NaN without data, 0 only when the car says so. */
    float speedMph() {
        Double kmh = LiveValues.number(store, 0x0D);
        if (kmh == null) {
            log.fine("Speed: no data");
            return Float.NaN;
        }
        float mph = kmh.floatValue() * 0.621371f;
        log.fine("Speed: " + kmh + " km/h = " + mph + " mph");
        return mph;
    }

    /** When the newest vehicle speed (PID 0x0D) arrived, on the store's clock; -1 without data. */
    long speedAtMillis() {
        long newest = -1L;
        for (DecodedValue v : store.values(LiveValues.SERVICE_01, 0x0D)) {
            if (v.hasNumber()) {
                newest = Math.max(newest, store.timestamp(ValueKey.of(v)));
            }
        }
        return newest;
    }

    /** The engine speed (PID 0x0C) has a value. */
    boolean hasRpm() {
        return LiveValues.has(store, 0x0C);
    }

    /** Engine speed (PID 0x0C); 800 (idle) without data. */
    float rpm() {
        Double rpm = LiveValues.number(store, 0x0C);
        if (rpm == null) {
            log.fine("RPM: returning 800 (default idle)");
            return 800f;
        }
        return rpm.floatValue();
    }

    /** Engine load (PID 0x04) in percent; 20 (light load) without data. */
    float engineLoad() {
        Double load = LiveValues.number(store, 0x04);
        if (load == null) {
            log.fine("Engine Load: returning 20 (default)");
            return 20f;
        }
        return load.floatValue();
    }

    /** Throttle position (PID 0x11) in percent; NaN without data. */
    float throttle() {
        Double throttle = LiveValues.number(store, 0x11);
        return throttle != null ? throttle.floatValue() : Float.NaN;
    }

    /**
     * Manifold absolute pressure (PID 0x0B) in kPa when within 10-250; else 101.3 (sea-level
     * atmosphere).
     */
    float manifoldPressureKpa() {
        Double map = LiveValues.number(store, 0x0B);
        if (map != null) {
            float mapKpa = map.floatValue();
            if (mapKpa >= 10f && mapKpa <= 250f) {
                return mapKpa;
            }
            log.warning("MAP value out of range: " + mapKpa + " kPa");
        }
        log.fine("MAP: returning 101.3 kPa (atmospheric pressure fallback)");
        return 101.3f;
    }

    /** Intake air temperature (PID 0x0F) in °C when within -40..120; else 25. */
    float intakeAirTempC() {
        Double iat = LiveValues.number(store, 0x0F);
        if (iat != null) {
            float iatCelsius = iat.floatValue();
            if (iatCelsius >= -40f && iatCelsius <= 120f) {
                return iatCelsius;
            }
            log.warning("IAT value out of range: " + iatCelsius + "°C");
        }
        log.fine("IAT: returning 25°C (room temperature fallback)");
        return 25.0f;
    }

    /** Both MAP (0x0B) and IAT (0x0F) have values, so speed-density can be used. */
    boolean hasMapAndIat() {
        return LiveValues.has(store, 0x0B) && LiveValues.has(store, 0x0F);
    }

    /** The fuel tank level (PID 0x2F) in percent, or null when the PID has no value. */
    Float fuelLevelPercent() {
        Double level = LiveValues.number(store, 0x2F);
        if (level == null) {
            log.fine("Fuel level (PID 2F) has no value");
            return null;
        }
        return level.floatValue();
    }
}
