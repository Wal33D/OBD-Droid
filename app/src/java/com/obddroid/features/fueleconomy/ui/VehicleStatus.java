package com.obddroid.features.fueleconomy.ui;

import androidx.annotation.ColorRes;
import androidx.annotation.StringRes;

import com.obddroid.R;

/** What the fuel economy screen says about the car, from its speed. */
enum VehicleStatus {

    /** The speed is not known, so neither is whether the car moves. */
    NO_SPEED(R.string.fuel_economy_no_speed_reading, R.color.text_secondary_dark),
    STOPPED(R.string.fuel_economy_vehicle_stopped, R.color.fault_warning),
    MOVING(R.string.fuel_economy_vehicle_moving, R.color.fault_success);

    @StringRes
    final int text;
    @ColorRes
    final int color;

    VehicleStatus(@StringRes int text, @ColorRes int color) {
        this.text = text;
        this.color = color;
    }

    /** The status for a speed in mph; NaN: no reading. */
    static VehicleStatus of(float mph) {
        if (Float.isNaN(mph)) {
            return NO_SPEED;
        }
        return mph < FuelEconomyTracker.MIN_SPEED_MPH ? STOPPED : MOVING;
    }
}
