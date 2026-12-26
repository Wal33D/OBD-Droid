package com.obddroid.features.fueleconomy.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import com.google.android.material.snackbar.Snackbar;
import com.obddroid.features.fueleconomy.data.FuelUnits;
import com.obddroid.services.VehicleManager;
import com.obddroid.utils.VehicleData;
import com.obddroid.utils.VehiclePreferences;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * The fuel tank size used for range and time to empty: the user's value for this VIN, else an estimate
 * from the vehicle class, else 16 gallons, cached until the vehicle changes. Asks the user once per VIN
 * to confirm the estimate.
 */
final class TankCapacity {

    private static final Logger log = Logger.getLogger(TankCapacity.class.getName());

    private static final float MIN_GALLONS = 5f;
    private static final float MAX_GALLONS = 100f;

    /** What the screen does around the prompt. */
    interface Host {
        /** The units the dialog asks in; the capacity itself is kept in gallons. */
        FuelUnits units();

        void showSnackbar(String message, int duration);

        /** Recompute range and time to empty after the capacity changed. */
        void refresh();
    }

    private final Activity activity;
    private final VehicleManager vehicleManager;
    private final VehiclePreferences vehiclePreferences;
    private final Host host;
    private Float cachedGallons;

    TankCapacity(Activity activity, VehicleManager vehicleManager, VehiclePreferences vehiclePreferences, Host host) {
        this.activity = activity;
        this.vehicleManager = vehicleManager;
        this.vehiclePreferences = vehiclePreferences;
        this.host = host;
    }

    /** Capacity in gallons: user-set, else estimated from the vehicle, else 16. */
    float gallons() {
        if (cachedGallons != null) {
            return cachedGallons;
        }

        String vin = vehicleManager.getCurrentVIN();
        if (vin != null && vehiclePreferences != null) {
            Float userCapacity = vehiclePreferences.getTankCapacity(vin);
            if (userCapacity != null) {
                log.info("Using user-set tank capacity: " + userCapacity + " gal");
                cachedGallons = userCapacity;
                return userCapacity;
            }
        }

        VehicleData vehicleData = vehicleManager.getCurrentVehicleData();
        if (vehicleData != null) {
            float estimated = vehicleManager.estimateTankCapacity(vehicleData);
            log.info("Using estimated tank capacity: " + estimated + " gal");
            cachedGallons = estimated;
            return estimated;
        }

        log.info("Using default tank capacity: 16.0 gal");
        cachedGallons = 16.0f;
        return 16.0f;
    }

    /** Forget the cached capacity (the vehicle changed). */
    void clearCache() {
        cachedGallons = null;
        log.fine("Cleared tank capacity cache");
    }

    /** With a decoded vehicle not asked about before, asks for its tank size after half a second. */
    void promptIfNeeded() {
        String vin = vehicleManager.getCurrentVIN();
        VehicleData vehicleData = vehicleManager.getCurrentVehicleData();

        if (vin != null && vehicleData != null &&
            vehiclePreferences != null &&
            !vehiclePreferences.hasPromptedForTankSize(vin)) {

            float estimatedCapacity = vehicleManager.estimateTankCapacity(vehicleData);
            // Let the UI settle first
            new Handler(Looper.getMainLooper()).postDelayed(
                () -> showDialog(estimatedCapacity, vin, vehicleData), 500);
        }
    }

    /** The capacity as the dialog's field shows it, in these units. */
    static String fieldText(float gallons, FuelUnits units) {
        return String.format(Locale.US, "%.1f", units.volume(gallons));
    }

    /**
     * The gallons to store for what was typed in these units, or NaN outside 5-100 gallons.
     *
     * @throws NumberFormatException if it is not a number
     */
    static float typedGallons(String typed, FuelUnits units) {
        float gallons = units.toGallons(Float.parseFloat(typed.trim()));
        return gallons >= MIN_GALLONS && gallons <= MAX_GALLONS ? gallons : Float.NaN;
    }

    /** What to say when {@link #typedGallons} is NaN. */
    static String rangeMessage(FuelUnits units) {
        return String.format(Locale.US, "Please enter a value between %.0f and %.0f %s",
                Math.ceil(units.volume(MIN_GALLONS)), Math.floor(units.volume(MAX_GALLONS)), units.volumeName());
    }

    /** Confirm or adjust the estimate (5-100 gallons), or "Later"; either way it is not asked again. */
    private void showDialog(final float estimatedGallons, final String vin, final VehicleData vehicleData) {
        final FuelUnits units = host.units();
        final EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setText(fieldText(estimatedGallons, units));
        input.setSelectAllOnFocus(true);
        input.setHint("Tank capacity (" + units.volumeName() + ")");

        int padding = (int) (16 * activity.getResources().getDisplayMetrics().density);
        input.setPadding(padding, padding, padding, padding);

        String message = String.format(Locale.US,
                "For accurate range calculations, we need your fuel tank capacity.\n\n" +
                "Vehicle: %s\n" +
                "Estimated: %s %s\n\n" +
                "Is this correct? You can adjust the value below if needed.\n\n" +
                "Note: You can change this later in settings.",
                vehicleData.getDisplayName(), fieldText(estimatedGallons, units), units.volumeName());

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Confirm Fuel Tank Size")
                .setMessage(message)
                .setView(input)
                .setPositiveButton("Confirm", (dialogInterface, which) -> save(input, vin, units))
                .setNegativeButton("Later", (dialogInterface, which) -> {
                    vehiclePreferences.markTankSizePrompted(vin);
                    log.info("User deferred tank capacity confirmation");
                })
                .setCancelable(false) // Force user to make a choice
                .create();

        dialog.show();

        input.requestFocus();
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void save(EditText input, String vin, FuelUnits units) {
        try {
            float capacity = typedGallons(input.getText().toString(), units);

            if (!Float.isNaN(capacity)) {
                if (vehiclePreferences.setTankCapacity(vin, capacity)) {
                    vehiclePreferences.markTankSizePrompted(vin);
                    cachedGallons = capacity;
                    log.info("User confirmed tank capacity: " + capacity + " gal");

                    host.showSnackbar("Tank capacity saved: " + fieldText(capacity, units) + " " + units.volumeUnit(),
                            Snackbar.LENGTH_SHORT);
                    host.refresh();
                } else {
                    log.warning("Failed to save tank capacity");
                }
            } else {
                host.showSnackbar(rangeMessage(units), Snackbar.LENGTH_LONG);
            }
        } catch (NumberFormatException e) {
            log.warning("Invalid tank capacity input: " + input.getText());
            host.showSnackbar("Invalid number format", Snackbar.LENGTH_SHORT);
        }
    }
}
