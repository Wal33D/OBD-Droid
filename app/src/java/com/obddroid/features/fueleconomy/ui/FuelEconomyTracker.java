package com.obddroid.features.fueleconomy.ui;

import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager;
import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager.HistoricalData;

/**
 * What the fuel economy screen shows for the readings of this moment, and the only place that adds
 * them to the averages. Below 1 mph MPG is paused and the fuel flow is the idle flow; without a
 * speed there is neither, as the car may be moving, nor without an engine speed, and without a fuel
 * level no range or time to empty. The averages belong to one car: another one starts empty. No
 * views, so it can be unit tested; used on the main thread.
 */
final class FuelEconomyTracker {

    /** Below this speed the car counts as stopped. */
    static final float MIN_SPEED_MPH = 1.0f;

    /** The fuel rate for an engine state, {@link FuelRateModel#fuelRateGalH}. */
    interface RateSource {
        float fuelRateGalH(float rpm, float loadPercent, float speedMph);
    }

    /** The values to show; NaN where there is nothing to show. */
    static final class Reading {
        final float fuelFlowGalH;
        final float instantMpg;
        final float fuelLevelPercent;
        final HistoricalData history;

        Reading(float fuelFlowGalH, float instantMpg, float fuelLevelPercent, HistoricalData history) {
            this.fuelFlowGalH = fuelFlowGalH;
            this.instantMpg = instantMpg;
            this.fuelLevelPercent = fuelLevelPercent;
            this.history = history;
        }

        /** Average MPG: the last 30 minutes. */
        float averageMpg() {
            return history.mediumAverage > 0 ? history.mediumAverage : Float.NaN;
        }

        /** The MPG to expect of the fuel left: the average, else an older one, else the instant value. */
        float rangeMpg() {
            if (history.mediumAverage > 0) {
                return history.mediumAverage;
            }
            return history.longTermAverage > 0 ? history.longTermAverage : instantMpg;
        }

        /** The miles to go on the fuel left; NaN without a fuel level or MPG. */
        float rangeMiles(float tankGallons) {
            return gallonsLeft(tankGallons) * rangeMpg();
        }

        /** Time to empty as text; "--" without a fuel level or a fuel flow. */
        String timeToEmpty(float tankGallons) {
            return FuelEconomyFormat.timeToEmpty(gallonsLeft(tankGallons), fuelFlowGalH);
        }

        private float gallonsLeft(float tankGallons) {
            return (fuelLevelPercent / 100f) * tankGallons;
        }
    }

    private final FuelObdReader obd;
    private final RateSource rate;
    private final FuelEconomyDataManager averages;

    /** The car the averages belong to, or null when its VIN is not known. */
    private String vin;
    /** The last connection ended and the car on the new one is not known yet. */
    private boolean carUnconfirmed = false;

    /**
     * @param vin the VIN of the connected car, or null
     */
    FuelEconomyTracker(FuelObdReader obd, RateSource rate, FuelEconomyDataManager averages, String vin) {
        this.obd = obd;
        this.rate = rate;
        this.averages = averages;
        this.vin = vin;
    }

    /** Takes the current readings into the averages and returns what to show. */
    Reading update() {
        float speed = obd.speedMph();
        float rpm = obd.rpm();
        float flow = Float.NaN;
        float instantMpg = Float.NaN;

        if (Float.isNaN(speed) || Float.isNaN(rpm)) {
            averages.pause();
        } else if (speed >= MIN_SPEED_MPH) {
            flow = rate.fuelRateGalH(rpm, obd.engineLoad(), speed);
            averages.addReading(obd.speedAtMillis(), speed, flow);
            if (flow > 0.01f) {
                // Cap unrealistic values (sometimes calculations go wild)
                instantMpg = Math.min(Math.max(speed / flow, 5f), 99f);
            }
        } else {
            averages.pause();
            flow = rpm > 0 ? rate.fuelRateGalH(rpm, obd.engineLoad(), speed) : 0f;
        }
        Float fuelLevel = obd.fuelLevelPercent();
        return new Reading(flow, instantMpg, fuelLevel != null ? fuelLevel : Float.NaN,
                averages.getHistoricalData());
    }

    /** The VIN was read: the averages of another car are dropped, those of the same car stay. */
    void onVin(String newVin) {
        if (!newVin.equals(vin)) {
            averages.reset();
        }
        vin = newVin;
        carUnconfirmed = false;
    }

    /** A new VE was saved: averages made with the old one would be corrected for a second time. */
    void onCalibrationSaved() {
        averages.reset();
    }

    /** The vehicle was forgotten: the next connection may be to another car. */
    void onVehicleForgotten() {
        averages.pause();
        carUnconfirmed = true;
    }

    /** The VIN could not be read. On a new connection that may be another car, so start again. */
    void onVinNotRead() {
        if (carUnconfirmed) {
            averages.reset();
            vin = null;
            carUnconfirmed = false;
        }
    }
}
