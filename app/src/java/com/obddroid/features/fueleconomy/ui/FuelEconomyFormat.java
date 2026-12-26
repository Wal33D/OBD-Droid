package com.obddroid.features.fueleconomy.ui;

import com.obddroid.features.fueleconomy.data.FuelEconomyCalculator;
import com.obddroid.features.fueleconomy.data.FuelUnits;

import java.util.Locale;

/**
 * The fuel economy screen's plain-Java rules: numbers and speed as text,
 * the time-to-empty text, the calibration VE and the info dialog text. No views, so they can be unit tested.
 */
final class FuelEconomyFormat {

    private FuelEconomyFormat() {
    }

    /** The number with that many decimals, or "--" for NaN (nothing to show). */
    static String number(float value, int decimals) {
        if (Float.isNaN(value)) {
            return "--";
        }
        return String.format(Locale.getDefault(), "%." + decimals + "f", value);
    }

    /** The speed with its unit: "62 mph" or "100 km/h". */
    static String speed(float mph, FuelUnits units) {
        return number(units.speed(mph), 0) + " " + units.speedUnit();
    }

    /** The trimmed text, or null for empty or "--". */
    static String cleanText(CharSequence displayed) {
        if (displayed == null) {
            return null;
        }
        String text = displayed.toString().trim();
        if (text.isEmpty() || "--".equals(text)) {
            return null;
        }
        return text;
    }

    /**
     * Time to empty: "h:mm" under 10 hours, decimal hours above, "--" without a fuel level (NaN) or
     * meaningful fuel flow (0.05 gal/h or less).
     */
    static String timeToEmpty(float remainingGallons, float fuelFlowGalH) {
        if (Float.isNaN(remainingGallons) || !(fuelFlowGalH > 0.05f)) {
            return "--";
        }
        float hoursToEmpty = remainingGallons / fuelFlowGalH;
        if (hoursToEmpty < 10f) {
            int hours = (int) hoursToEmpty;
            int minutes = (int) ((hoursToEmpty - hours) * 60);
            return String.format(Locale.getDefault(), "%d:%02d", hours, minutes);
        }
        return String.format(Locale.getDefault(), "%.1f", hoursToEmpty);
    }

    /** VE scaled by app/actual MPG, kept within 50-130 %. */
    static float calibratedVE(float currentVE, float actualMpg, float appMpg) {
        return FuelEconomyCalculator.calculateCalibratedVE(currentVE, actualMpg, appMpg);
    }

    /** The info dialog: what the screen shows and which calculation method is in use. */
    static String infoMessage(boolean mapAvailable, boolean calibrated, FuelUnits units) {
        String calcMethod;
        String calcAccuracy;
        if (mapAvailable) {
            calcMethod = "MAP-based Speed-Density";
            calcAccuracy = calibrated ? "~95% (calibrated)" : "~88% (uncalibrated)";
        } else {
            calcMethod = "RPM/Load Estimation";
            calcAccuracy = "~65%";
        }

        return "This page provides comprehensive fuel economy tracking and analysis for your vehicle.\n\n" +
                "REAL-TIME METRICS:\n" +
                "• Instant " + units.economyUnit() + " - Current fuel efficiency\n" +
                "• Average " + units.economyUnit() + " - Overall fuel economy\n" +
                "• Fuel Level - Percentage remaining\n" +
                "• Range - Estimated " + (units == FuelUnits.METRIC ? "kilometers" : "miles") + " to empty\n" +
                "• Fuel Flow - Current consumption rate (" + units.flowUnit() + ")\n" +
                "• Throttle Position - Current throttle %\n" +
                "• Time to Empty - Estimated time remaining\n\n" +
                "HISTORICAL CHART:\n" +
                "The bar chart shows fuel economy trends over three time periods:\n" +
                "• 0-5 min (Recent) - Last few minutes\n" +
                "• 0-30 min (Medium) - Last half hour\n" +
                "• 0-3 hours (Long) - Extended driving session\n\n" +
                "CALCULATION METHOD:\n" +
                "Method: " + calcMethod + "\n" +
                "Accuracy: " + calcAccuracy + "\n" +
                "Calibrated: " + (calibrated ? "Yes ✓" : "No") + "\n\n" +
                (mapAvailable ?
                "MAP-based Speed-Density uses:\n" +
                "• Manifold Absolute Pressure (MAP sensor)\n" +
                "• Intake Air Temperature (IAT sensor)\n" +
                "• Engine Speed (RPM)\n" +
                "• Volumetric Efficiency (VE)\n" +
                "• Stoichiometric ratio (14.7:1)\n\n" +
                "This is the same professional method used by Torque Pro and OBDLink.\n\n" +
                (calibrated ? "" : "TIP: Use the calibration tool (⚙️ icon) after your next fill-up to improve accuracy to 95%+!\n\n")
                :
                "Your vehicle doesn't have MAP/IAT sensors, so we use RPM and Load estimation. This is less accurate but still provides useful data.\n\n"
                ) +
                "NOTE: Ensure your vehicle is connected and Live Data is active for accurate readings.";
    }
}
