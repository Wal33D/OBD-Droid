package com.obddroid.features.fueleconomy.ui;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.obddroid.R;
import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager.HistoricalData;
import com.obddroid.features.fueleconomy.data.FuelEconomyReportExporter;
import com.obddroid.features.fueleconomy.data.FuelUnits;

/**
 * The value views of activity_fuel_economy: what each metric shows, and the same values for range, time
 * to empty and the saved report. Values come in and are kept in US units, as the feature calculates them;
 * only the text is in the units of the Units setting.
 */
final class FuelEconomyViews {

    private final Activity activity;
    private final TextView instantMpgValue;
    private final TextView averageMpgValue;
    private final TextView fuelLevelValue;
    private final TextView rangeValue;
    private final TextView fuelFlowValue;
    private final TextView throttlePositionValue;
    private final TextView timeToEmptyValue;
    private final TextView vehicleStatusText;
    private final TextView vehicleSpeedValue;
    private final View vehicleStatusIndicator;
    private final FuelEconomyChart fuelEconomyChart;
    private final FuelFlowGauge fuelFlowGauge;
    private final TextView instantMpgUnit;
    private final TextView averageMpgUnit;
    private final TextView rangeUnit;
    private final TextView fuelFlowUnit;

    private FuelUnits units;

    // What is shown; NaN: nothing yet, or no value now
    private float instantMpg = Float.NaN;
    private float averageMpg = Float.NaN;
    private float fuelLevelPercent = Float.NaN;
    private float rangeMiles = Float.NaN;
    private float fuelFlowGalH = Float.NaN;
    private float throttlePercent = Float.NaN;
    private float speedMph = 0f;

    FuelEconomyViews(Activity activity, FuelUnits units) {
        this.activity = activity;
        instantMpgValue = activity.findViewById(R.id.instant_mpg_value);
        averageMpgValue = activity.findViewById(R.id.average_mpg_value);
        fuelLevelValue = activity.findViewById(R.id.fuel_level_value);
        rangeValue = activity.findViewById(R.id.range_value);
        fuelFlowValue = activity.findViewById(R.id.fuel_flow_value);
        throttlePositionValue = activity.findViewById(R.id.throttle_position_value);
        timeToEmptyValue = activity.findViewById(R.id.time_to_empty_value);
        vehicleStatusText = activity.findViewById(R.id.vehicle_status_text);
        vehicleSpeedValue = activity.findViewById(R.id.vehicle_speed_value);
        vehicleStatusIndicator = activity.findViewById(R.id.vehicle_status_indicator);
        fuelEconomyChart = activity.findViewById(R.id.fuel_economy_chart);
        fuelFlowGauge = activity.findViewById(R.id.fuel_flow_gauge);
        instantMpgUnit = activity.findViewById(R.id.instant_mpg_unit);
        averageMpgUnit = activity.findViewById(R.id.average_mpg_unit);
        rangeUnit = activity.findViewById(R.id.range_unit);
        fuelFlowUnit = activity.findViewById(R.id.fuel_flow_unit);
        setUnits(units);
    }

    /** Shows everything in these units, what is on screen already included. */
    void setUnits(FuelUnits units) {
        this.units = units;
        boolean metric = units == FuelUnits.METRIC;
        int economyUnit = metric ? R.string.fuel_economy_l_100_km : R.string.fuel_economy_mpg;
        instantMpgUnit.setText(economyUnit);
        averageMpgUnit.setText(economyUnit);
        rangeUnit.setText(metric ? R.string.fuel_economy_km : R.string.fuel_economy_miles);
        fuelFlowUnit.setText(metric ? R.string.fuel_economy_l_h : R.string.fuel_economy_gal_h);
        fuelEconomyChart.setUnits(units);
        fuelFlowGauge.setUnits(units);

        showFuelFlow(fuelFlowGalH);
        showInstantMpg(instantMpg);
        showAverageMpg(averageMpg);
        showRange(rangeMiles);
        showVehicleStatus(speedMph);
    }

    void showFuelLevel(float percent) {
        fuelLevelPercent = percent;
        fuelLevelValue.setText(FuelEconomyFormat.number(percent, 1));
    }

    /** The fuel level shown; NaN before the first reading. */
    float fuelLevel() {
        return fuelLevelPercent;
    }

    /** NaN: no fuel flow to show, as for the MPG values and the range below. */
    void showFuelFlow(float galH) {
        fuelFlowGalH = galH;
        fuelFlowValue.setText(FuelEconomyFormat.number(units.volume(galH), 1));
        fuelFlowGauge.setValue(Float.isNaN(galH) ? 0f : galH);
    }

    /** The fuel flow shown, in gal/h; NaN without one. */
    float fuelFlow() {
        return fuelFlowGalH;
    }

    void showInstantMpg(float mpg) {
        instantMpg = mpg;
        instantMpgValue.setText(FuelEconomyFormat.number(units.economy(mpg), 1));
    }

    void showAverageMpg(float mpg) {
        averageMpg = mpg;
        averageMpgValue.setText(FuelEconomyFormat.number(units.economy(mpg), 1));
    }

    void showRange(float miles) {
        rangeMiles = miles;
        rangeValue.setText(FuelEconomyFormat.number(units.distance(miles), 0));
    }

    void showThrottle(float percent) {
        throttlePercent = percent;
        throttlePositionValue.setText(FuelEconomyFormat.number(percent, 0));
    }

    void showTimeToEmpty(String text) {
        timeToEmptyValue.setText(text);
    }

    /** Stopped (below 1 mph, shown as 0, fuel economy paused) or moving, with the speed and a colored dot. */
    void showVehicleStatus(float mph) {
        boolean stopped = mph < FuelEconomyTracker.MIN_SPEED_MPH;
        speedMph = stopped ? 0f : mph;
        vehicleStatusText.setText(stopped ? R.string.fuel_economy_vehicle_stopped
            : R.string.fuel_economy_vehicle_moving);
        vehicleSpeedValue.setText(FuelEconomyFormat.speed(speedMph, units));
        vehicleStatusIndicator.setBackgroundTintList(ColorStateList.valueOf(
            ContextCompat.getColor(activity, stopped ? R.color.fault_warning : R.color.fault_success)));
    }

    /** The three bars: 0-5 min, 0-30 min and 0-3 h averages. */
    void showHistory(HistoricalData historical) {
        fuelEconomyChart.setData(
            new float[]{historical.recentAverage},
            new float[]{historical.mediumAverage},
            new float[]{historical.longTermAverage});
    }

    /** Some fuel economy is on screen (instant or average). */
    boolean showsMpg() {
        return !Float.isNaN(instantMpg) || !Float.isNaN(averageMpg);
    }

    /** Copies the values shown into the report snapshot (NaN or null where nothing is shown). */
    void fill(FuelEconomyReportExporter.Snapshot snapshot) {
        snapshot.instantMpg = instantMpg;
        snapshot.averageMpg = averageMpg;
        snapshot.fuelLevelPercent = fuelLevelPercent;
        snapshot.estimatedRangeMiles = rangeMiles;
        snapshot.fuelFlowGalPerHour = fuelFlowGalH;
        snapshot.throttlePercent = throttlePercent;
        snapshot.vehicleSpeedMph = speedMph;
        snapshot.timeToEmpty = FuelEconomyFormat.cleanText(timeToEmptyValue.getText());
        snapshot.statusText = FuelEconomyFormat.cleanText(vehicleStatusText.getText());
    }
}
