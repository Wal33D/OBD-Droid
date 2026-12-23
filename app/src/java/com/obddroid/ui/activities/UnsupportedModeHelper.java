package com.obddroid.ui.activities;

import androidx.appcompat.app.AlertDialog;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.VehicleStatus;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * Handles detection of unsupported diagnostic modes and user notifications.
 */
final class UnsupportedModeHelper {
    private static final int MAX_CYCLES_BEFORE_ALERT = 3;
    private static final long CYCLE_RESET_TIMEOUT_MS = 5000; // milliseconds

    /** OBD services, as MainActivity numbers them. */
    static final int SERVICE_NONE = 0x00;
    static final int SERVICE_MONITOR_RESULTS = 0x06;
    static final int SERVICE_TEST_CONTROL = 0x08;

    private final MainActivity activity;
    private final Logger log;

    private VehicleStatus lastConnectionState = VehicleStatus.NONE;
    private VehicleStatus savedEcuState = VehicleStatus.NONE;
    private int connectionCycleCount = 0;
    private int serviceWhenCycleStarted = SERVICE_NONE;
    private long lastCycleTimestamp = 0;
    private AlertDialog unsupportedModeDialog;

    UnsupportedModeHelper(MainActivity activity, Logger log) {
        this.activity = activity;
        this.log = log;
    }

    void recordPreUnsupportedState(VehicleStatus state) {
        savedEcuState = state;
        log.info("Saved ECU state before entering potential unsupported mode: " + savedEcuState);
    }

    VehicleStatus getSavedEcuState() {
        return savedEcuState;
    }

    void clearSavedEcuState() {
        savedEcuState = VehicleStatus.NONE;
    }

    /**
     * Follows the vehicle status while a service view is open.
     * @param currentService the OBD service MainActivity shows (0 for none)
     */
    void onStateChanged(VehicleStatus newState, VehicleStatus ecuConnectionState, int currentService) {
        log.info(String.format(Locale.ROOT,
            "detectConnectionCycles: service=%s (%d), newState=%s, lastState=%s",
            serviceName(currentService),
            currentService,
            newState,
            lastConnectionState
        ));

        if (currentService != SERVICE_TEST_CONTROL &&
            currentService != SERVICE_MONITOR_RESULTS) {
            log.info("detectConnectionCycles: Not Mode 8 or 6, resetting");
            reset();
            lastConnectionState = newState;
            return;
        }

        log.info("detectConnectionCycles: Tracking cycles for this service");

        long currentTime = System.currentTimeMillis();
        if (lastCycleTimestamp > 0 && (currentTime - lastCycleTimestamp) > CYCLE_RESET_TIMEOUT_MS) {
            log.info("Cycle detection timeout - resetting");
            reset();
        }

        boolean isCycle =
            (lastConnectionState == VehicleStatus.SEARCHING && newState == VehicleStatus.NO_DATA) ||
            (lastConnectionState == VehicleStatus.NO_DATA && newState == VehicleStatus.SEARCHING);

        if (isCycle) {
            log.info("detectConnectionCycles: *** CYCLE DETECTED ***");

            if (serviceWhenCycleStarted == SERVICE_NONE) {
                serviceWhenCycleStarted = currentService;
                if (savedEcuState == VehicleStatus.NONE) {
                    if (lastConnectionState == VehicleStatus.CONNECTED ||
                        lastConnectionState == VehicleStatus.ECUS_DETECTED ||
                        lastConnectionState == VehicleStatus.ECU_SELECTED) {
                        savedEcuState = lastConnectionState;
                        log.info("Backup: Saved ECU state from lastConnectionState: " + savedEcuState);
                    } else if (ecuConnectionState == VehicleStatus.CONNECTED ||
                               ecuConnectionState == VehicleStatus.ECUS_DETECTED ||
                               ecuConnectionState == VehicleStatus.ECU_SELECTED) {
                        savedEcuState = ecuConnectionState;
                        log.info("Backup: Saved ECU state from ecuConnectionState: " + savedEcuState);
                    } else {
                        log.info("No good ECU state available to save");
                    }
                } else {
                    log.info("ECU state already saved: " + savedEcuState);
                }
            }

            if (serviceWhenCycleStarted == currentService) {
                connectionCycleCount++;
                lastCycleTimestamp = currentTime;
                log.info(String.format(Locale.ROOT,
                    "Connection cycle detected for service %s: count=%d",
                    serviceName(currentService),
                    connectionCycleCount
                ));

                if (connectionCycleCount >= MAX_CYCLES_BEFORE_ALERT && unsupportedModeDialog == null) {
                    showUnsupportedModeDialog(currentService);
                }
            }
        } else {
            log.info("detectConnectionCycles: No cycle detected in this transition");
        }

        lastConnectionState = newState;
    }

    void reset() {
        connectionCycleCount = 0;
        serviceWhenCycleStarted = SERVICE_NONE;
        lastCycleTimestamp = 0;
        lastConnectionState = VehicleStatus.NONE;
        savedEcuState = VehicleStatus.NONE;
    }

    void onDestroy() {
        if (unsupportedModeDialog != null) {
            unsupportedModeDialog.dismiss();
            unsupportedModeDialog = null;
        }
    }

    private static String serviceName(int service) {
        switch (service) {
            case SERVICE_NONE:
                return "None";
            case SERVICE_MONITOR_RESULTS:
                return "Monitor Test Results (Mode 6)";
            case SERVICE_TEST_CONTROL:
                return "Test Control (Mode 8)";
            default:
                return String.format("OBD service %02X", service);
        }
    }

    private void showUnsupportedModeDialog(int obdService) {
        if (unsupportedModeDialog != null && unsupportedModeDialog.isShowing()) {
            return;
        }

        String serviceName = serviceName(obdService);
        String message;

        switch (obdService) {
            case SERVICE_TEST_CONTROL:
                message = "Test Control (Mode 8) is not supported by this vehicle.\n\n" +
                          "This mode is used for specialized diagnostic tests like evaporative system leak tests " +
                          "and is rarely supported by consumer vehicles or OBD emulators.\n\n" +
                          "This is completely normal.";
                break;
            case SERVICE_MONITOR_RESULTS:
                message = "Monitor Test Results (Mode 6) is not supported by this vehicle.\n\n" +
                          "This mode provides detailed emissions monitoring test results and is not supported " +
                          "by all vehicles.\n\n" +
                          "This is normal for many vehicles.";
                break;
            default:
                message = String.format(
                    "%s is not responding.\n\nThis feature may not be supported by your vehicle.",
                    serviceName
                );
                break;
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Mode Not Supported")
               .setMessage(message)
               .setCancelable(false)
               .setNegativeButton("Keep Trying", (dialog, which) -> {
                   reset();
                   dialog.dismiss();
                   unsupportedModeDialog = null;
               })
               .setPositiveButton("Go Back", (dialog, which) -> {
                   log.info("Go Back button clicked - returning to dashboard");

                   reset();
                   dialog.dismiss();
                   unsupportedModeDialog = null;

                   log.info("Restarting the adapter session after unsupported mode");
                   LinkService.get().link().initialize();

                   activity.setObdService(SERVICE_NONE, null);
               });

        unsupportedModeDialog = builder.create();
        unsupportedModeDialog.show();

        log.info(String.format(Locale.ROOT,
            "Showed unsupported mode dialog for %s after %d cycles",
            serviceName,
            connectionCycleCount
        ));
    }
}
