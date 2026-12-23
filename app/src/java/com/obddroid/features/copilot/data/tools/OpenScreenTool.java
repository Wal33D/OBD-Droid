package com.obddroid.features.copilot.data.tools;

import android.content.Context;
import android.content.Intent;

import com.obddroid.features.copilot.ui.CoPilotActivity;
import com.obddroid.features.emissions.ui.EmissionsActivity;
import com.obddroid.features.fueleconomy.ui.FuelEconomyActivity;
import com.obddroid.features.vehiclehistory.data.VehicleHistoryConfig;
import com.obddroid.features.vehiclehistory.ui.AutoCheckActivity;
import com.obddroid.ui.activities.FaultCodesActivity;
import com.obddroid.ui.activities.LiveDataActivity;
import com.obddroid.ui.activities.SettingsActivity;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Tool handler for open_screen.
 * Navigates to a specific screen in the OBD-Droid app.
 * <p>
 * vehicle_history is offered only in builds with a vehicle history proxy
 * ({@link VehicleHistoryConfig}); elsewhere the model is told it is unknown (review P-6).
 */
public class OpenScreenTool implements AgentTool {

    @Override
    public String getName() {
        return "open_screen";
    }

    @Override
    public String execute(Context context, JSONObject parameters) throws Exception {
        String screen = parameters.optString("screen", "");
        boolean historyAvailable = VehicleHistoryConfig.isAvailable();

        if (screen.isEmpty()) {
            throw new Exception("Screen parameter is required. Available: " + availableScreens(historyAvailable));
        }
        if (!isScreenOffered(screen, historyAvailable)) {
            throw new Exception("Unknown screen: " + screen + ". Available: " + availableScreens(historyAvailable));
        }

        Intent intent;
        String screenName;

        switch (screen.toLowerCase(Locale.ROOT)) {
            case "emissions":
                intent = new Intent(context, EmissionsActivity.class);
                screenName = "Emissions Monitor";
                break;
            case "fault_codes":
                intent = new Intent(context, FaultCodesActivity.class);
                screenName = "Fault Codes";
                break;
            case "fuel_economy":
                intent = new Intent(context, FuelEconomyActivity.class);
                screenName = "Fuel Economy";
                break;
            case "live_data":
                intent = new Intent(context, LiveDataActivity.class);
                screenName = "Live Data";
                break;
            case "settings":
                intent = new Intent(context, SettingsActivity.class);
                screenName = "Settings";
                break;
            case "vehicle_history":
                intent = new Intent(context, AutoCheckActivity.class);
                screenName = "Vehicle History";
                break;
            case "copilot":
                intent = new Intent(context, CoPilotActivity.class);
                screenName = "CoPilot";
                break;
            default:
                throw new Exception("Unknown screen: " + screen + ". Available: " + availableScreens(historyAvailable));
        }

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);

        return "Navigated to " + screenName + " screen.";
    }

    /** The screen names the model may ask for, comma separated. */
    static String availableScreens(boolean historyAvailable) {
        return historyAvailable
                ? "emissions, fault_codes, fuel_economy, live_data, settings, vehicle_history, copilot"
                : "emissions, fault_codes, fuel_economy, live_data, settings, copilot";
    }

    /** False for vehicle_history in a build without a proxy; the switch below decides the rest. */
    static boolean isScreenOffered(String screen, boolean historyAvailable) {
        return historyAvailable || !"vehicle_history".equalsIgnoreCase(screen);
    }

    @Override
    public boolean requiresConfirmation() {
        return false; // Screen navigation is safe
    }
}
