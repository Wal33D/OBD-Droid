package com.obddroid.features.fueleconomy.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.snackbar.Snackbar;
import com.obddroid.R;
import com.obddroid.features.fueleconomy.data.FuelEconomyPreferences;
import com.obddroid.features.fueleconomy.data.FuelUnits;
import com.obddroid.services.VehicleManager;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * Calibrates the speed-density VE from a real fill-up: the distance driven and the fuel added give the actual MPG,
 * the VE is scaled by app/actual MPG ({@link FuelEconomyFormat#calibratedVE}) and saved for the VIN.
 */
final class FuelCalibrationDialog {

    private static final Logger log = Logger.getLogger(FuelCalibrationDialog.class.getName());

    static final String NO_READINGS = "No fuel economy readings yet. Drive with this screen open before calibrating.";

    /** The screen's side of the calibration. */
    interface Host {
        /** The units the dialog asks and answers in. */
        FuelUnits units();

        /** The app's MPG to compare with: the long-term average, 0 with no readings yet. */
        float appMpg();

        /** A new VE was saved: the MPG readings so far were made with the old one. */
        void onCalibrationSaved();

        void showSnackbar(String message, int duration);
    }

    private static final float MAX_MILES = 1000f;
    private static final float MAX_GALLONS = 50f;

    /** A fill-up as typed, in miles and US gallons. */
    static final class FillUp {
        final float miles;
        final float gallons;
        /** Why the fill-up cannot be used, or null. */
        final String problem;

        /** @throws NumberFormatException if either text is not a number */
        FillUp(String distance, String fuel, FuelUnits units) {
            miles = units.toMiles(Float.parseFloat(distance));
            gallons = units.toGallons(Float.parseFloat(fuel));
            if (!(miles > 0 && miles <= MAX_MILES)) {
                problem = String.format(Locale.US, "Distance driven must be between 0 and %.0f %s",
                        Math.floor(units.distance(MAX_MILES)), units.distanceUnit());
            } else if (!(gallons > 0 && gallons <= MAX_GALLONS)) {
                problem = String.format(Locale.US, "Fuel added must be between 0 and %.0f %s",
                        Math.floor(units.volume(MAX_GALLONS)), units.volumeName());
            } else {
                problem = null;
            }
        }

        float mpg() {
            return miles / gallons;
        }
    }

    private final Activity activity;
    private final FuelEconomyPreferences preferences;
    private final VehicleManager vehicleManager;
    private final Host host;

    FuelCalibrationDialog(Activity activity, FuelEconomyPreferences preferences, VehicleManager vehicleManager,
                          Host host) {
        this.activity = activity;
        this.preferences = preferences;
        this.vehicleManager = vehicleManager;
        this.host = host;
    }

    /**
     * Opens the dialog, or says why not while the app has no MPG readings to compare with.
     *
     * @param calibratedVE the VE saved for this vehicle, or null to start from {@link FuelRateModel#DEFAULT_VE}
     */
    void show(Float calibratedVE) {
        if (!(host.appMpg() > 0)) {
            host.showSnackbar(NO_READINGS, Snackbar.LENGTH_LONG);
            return;
        }

        log.info("Showing calibration dialog");

        View dialogView = activity.getLayoutInflater().inflate(R.layout.dialog_fuel_calibration, null);

        EditText inputMilesDriven = dialogView.findViewById(R.id.input_miles_driven);
        EditText inputGallonsAdded = dialogView.findViewById(R.id.input_gallons_added);
        LinearLayout calibrationResults = dialogView.findViewById(R.id.calibration_results);
        TextView actualMpgValue = dialogView.findViewById(R.id.actual_mpg_value);
        TextView appMpgValue = dialogView.findViewById(R.id.app_mpg_value);
        TextView currentVeValue = dialogView.findViewById(R.id.current_ve_value);
        TextView newVeValue = dialogView.findViewById(R.id.new_ve_value);
        Button btnCalculate = dialogView.findViewById(R.id.btn_calculate);
        Button btnApply = dialogView.findViewById(R.id.btn_apply);
        Button btnCancel = dialogView.findViewById(R.id.btn_cancel);

        final FuelUnits units = host.units();
        if (units == FuelUnits.METRIC) {
            TextView distanceLabel = dialogView.findViewById(R.id.label_miles_driven);
            distanceLabel.setText(R.string.fuel_calibration_kilometers_driven_since_last_fill_up);
            inputMilesDriven.setHint(R.string.fuel_calibration_input_kilometers_driven);
            TextView fuelLabel = dialogView.findViewById(R.id.label_gallons_added);
            fuelLabel.setText(R.string.fuel_calibration_liters_added_at_pump);
            inputGallonsAdded.setHint(R.string.fuel_calibration_input_liters_added);
            TextView actualLabel = dialogView.findViewById(R.id.label_actual_mpg);
            actualLabel.setText(R.string.fuel_calibration_actual_l_100_km);
        }

        final float currentVE = (calibratedVE != null) ? calibratedVE : FuelRateModel.DEFAULT_VE;
        currentVeValue.setText(String.format(Locale.getDefault(), "%.1f%%", currentVE));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(dialogView)
                .setCancelable(true)
                .create();

        final float[] calculatedNewVE = {currentVE};

        btnCalculate.setOnClickListener(v -> {
            try {
                String milesStr = inputMilesDriven.getText().toString().trim();
                String gallonsStr = inputGallonsAdded.getText().toString().trim();

                if (milesStr.isEmpty() || gallonsStr.isEmpty()) {
                    Snackbar.make(dialogView, "Please enter both the distance driven and the fuel added",
                            Snackbar.LENGTH_SHORT).show();
                    return;
                }

                FillUp fillUp = new FillUp(milesStr, gallonsStr, units);
                if (fillUp.problem != null) {
                    Snackbar.make(dialogView, fillUp.problem, Snackbar.LENGTH_SHORT).show();
                    return;
                }

                float actualMPG = fillUp.mpg();
                float appMPG = host.appMpg();
                if (!(appMPG > 0)) {
                    Snackbar.make(dialogView, NO_READINGS, Snackbar.LENGTH_LONG).show();
                    return;
                }
                float newVE = FuelEconomyFormat.calibratedVE(currentVE, actualMPG, appMPG);
                calculatedNewVE[0] = newVE;

                actualMpgValue.setText(FuelEconomyFormat.number(units.economy(actualMPG), 1));
                appMpgValue.setText(FuelEconomyFormat.number(units.economy(appMPG), 1));
                newVeValue.setText(String.format(Locale.getDefault(), "%.1f%%", newVE));

                calibrationResults.setVisibility(View.VISIBLE);
                btnApply.setVisibility(View.VISIBLE);

                log.info(String.format(Locale.ROOT, "Calibration calculated: Actual MPG=%.1f, App MPG=%.1f, " +
                        "Current VE=%.1f%%, New VE=%.1f%%",
                        actualMPG, appMPG, currentVE, newVE));

            } catch (NumberFormatException e) {
                Snackbar.make(dialogView, "Invalid number format", Snackbar.LENGTH_SHORT).show();
                log.warning("Invalid number in calibration: " + e.getMessage());
            }
        });

        btnApply.setOnClickListener(v -> {
            try {
                String vin = vehicleManager.getCurrentVIN();
                if (vin == null || vin.isEmpty()) {
                    Snackbar.make(dialogView, "No VIN available - cannot save calibration",
                            Snackbar.LENGTH_LONG).show();
                    return;
                }

                if (save(vin, calculatedNewVE[0])) {
                    log.info("Calibration saved successfully: VE=" + calculatedNewVE[0] + "%");
                    host.showSnackbar(String.format(Locale.getDefault(), "✅ Calibration saved! VE adjusted to %.1f%%", calculatedNewVE[0]),
                            Snackbar.LENGTH_LONG);
                    dialog.dismiss();
                } else {
                    Snackbar.make(dialogView, "Failed to save calibration", Snackbar.LENGTH_SHORT).show();
                }

            } catch (Exception e) {
                log.warning("Error saving calibration: " + e.getMessage());
                Snackbar.make(dialogView, "Error saving calibration: " + e.getMessage(),
                        Snackbar.LENGTH_LONG).show();
            }
        });

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
    }

    /** Saves the VE for the VIN and tells the host, so the next calibration does not correct for the old VE again. */
    boolean save(String vin, float newVE) {
        if (!preferences.setCalibratedVE(vin, newVE)) {
            return false;
        }
        host.onCalibrationSaved();
        return true;
    }
}
