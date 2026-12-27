package com.obddroid.services;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.connection.ObdLink;
import com.obddroid.connection.ProtocolEngine;
import com.obddroid.ecu.EcuManager;
import com.obddroid.obd.ObdProt;

import java.util.logging.Logger;

/**
 * Centralized state manager for OBD-II protocol and adapter state.
 *
 * PURPOSE:
 * - Provides a single source of truth for state cleanup
 * - Ensures all state is properly reset when returning to main screen
 * - Prevents state corruption from affecting multiple activities
 *
 * DESIGN PRINCIPLES:
 * - Defensive: Assume every mode can corrupt state
 * - Atomic: All cleanup happens in one operation
 * - Logged: Every cleanup step is logged for debugging
 * - Fail-safe: Errors don't prevent partial cleanup
 *
 * USAGE:
 * When returning to MainActivity from any OBD service mode:
 *   StateManager.cleanupState(previousServiceMode);
 *
 * This will:
 * 1. Stop the current service, but not the live data polling that a recording or a screen needs
 * 2. Clear all OBD data collections (PidPvs, VidPvs, TidPvs, etc.)
 * 3. Address all ECUs again (after Test Control); the old engine also forgets their addresses
 * 4. Reset ELM327 adapter state if needed (old engine only, see {@link #resetsAdapter})
 * 5. Clear application-level caches
 * 6. Validate that cleanup succeeded
 */
public class StateManager {

    private static final Logger log = Logger.getLogger("StateManager");

    /**
     * State cleanup levels - progressively more aggressive
     */
    public enum CleanupLevel {
        SOFT,       // Clear data only, keep adapter state
        NORMAL,     // Clear data + reset service mode
        HARD,       // Clear data + reset adapter state
        FULL        // Nuclear option: full ELM reset
    }

    /**
     * Track which service we're coming FROM to determine cleanup needs
     */
    public enum StateRisk {
        SAFE,       // OBD_SVC_NONE, OBD_SVC_DATA - safe modes
        MODERATE,   // OBD_SVC_VEH_INFO, OBD_SVC_FREEZEFRAME - might accumulate state
        HIGH,       // OBD_SVC_READ_CODES, OBD_SVC_PENDINGCODES - can leave filters set
        CRITICAL    // OBD_SVC_CTRL_MODE - can corrupt everything
    }

    // Track the last active service mode
    private static int lastServiceMode = ObdProt.OBD_SVC_NONE;
    private static long lastServiceChangeTime = 0;

    /**
     * Determine state risk level based on service mode
     */
    public static StateRisk assessRisk(int serviceMode) {
        switch (serviceMode) {
            case ObdProt.OBD_SVC_NONE:
            case ObdProt.OBD_SVC_DATA:
                return StateRisk.SAFE;

            case ObdProt.OBD_SVC_VEH_INFO:
            case ObdProt.OBD_SVC_FREEZEFRAME:
                return StateRisk.MODERATE;

            case ObdProt.OBD_SVC_READ_CODES:
            case ObdProt.OBD_SVC_PENDINGCODES:
            case ObdProt.OBD_SVC_PERMACODES:
                return StateRisk.HIGH;

            case ObdProt.OBD_SVC_CTRL_MODE:
                return StateRisk.CRITICAL;

            default:
                return StateRisk.HIGH; // Unknown modes are risky
        }
    }

    /**
     * Determine required cleanup level based on previous service
     */
    public static CleanupLevel determineCleanupLevel(int previousService) {
        StateRisk risk = assessRisk(previousService);

        switch (risk) {
            case SAFE:
                return CleanupLevel.SOFT;
            case MODERATE:
                return CleanupLevel.NORMAL;
            case HIGH:
                return CleanupLevel.HARD;
            case CRITICAL:
                return CleanupLevel.FULL;
            default:
                return CleanupLevel.NORMAL;
        }
    }

    /**
     * Main cleanup method - called when returning to MainActivity
     *
     * @param fromService The service mode we're coming FROM
     * @return true if cleanup succeeded, false if errors occurred
     */
    public static boolean cleanupState(int fromService) {
        return cleanupState(fromService, LinkService.get().current());
    }

    /** As {@link #cleanupState(int)}, for {@code link}; null when the app holds no link. */
    public static boolean cleanupState(int fromService, ObdLink link) {
        CleanupLevel level = determineCleanupLevel(fromService);

        log.info("════════════════════════════════════════════════════");
        log.info("STATE CLEANUP INITIATED");
        log.info("From Service: " + ObdProt.getServiceName(fromService));
        log.info("Risk Level: " + assessRisk(fromService));
        log.info("Cleanup Level: " + level);
        log.info("════════════════════════════════════════════════════");

        boolean success = true;

        // Step 1: Stop current service immediately
        success &= stopCurrentService(link);

        // Step 2: Clear data collections based on cleanup level
        success &= clearDataCollections(level);

        // Step 3: Address all ECUs again (ONLY for FULL cleanup - Test Control)
        // Preserving ECU addresses for normal navigation allows ECU Modules to work correctly
        if (level == CleanupLevel.FULL) {
            success &= clearEcuAddresses(link);
        }

        // Step 4: Reset ELM adapter state if needed
        if (level == CleanupLevel.HARD || level == CleanupLevel.FULL) {
            success &= resetAdapterState(link, level);
        }

        // Step 5: Clear application-level state
        success &= clearApplicationState();

        // Step 6: Validate cleanup succeeded
        success &= validateCleanState(link);

        log.info("════════════════════════════════════════════════════");
        log.info("STATE CLEANUP COMPLETE: " + (success ? "SUCCESS" : "ERRORS OCCURRED"));
        log.info("════════════════════════════════════════════════════");

        return success;
    }

    /**
     * Step 1: Stop the current OBD service
     */
    private static boolean stopCurrentService(ObdLink link) {
        try {
            log.info("[1/6] Stopping current service...");

            if (link != null && link.isActive()) {
                if (!mayKeepPolling(link)) {
                    link.stopActivity();
                    log.info("  ✓ Service stopped");
                } else if (LinkService.get().liveDataUsers().stopUnlessNeeded(link)) {
                    log.info("  ✓ Live data polling stopped");
                } else {
                    log.info("  ✓ Live data polling goes on: it is still needed");
                }
            }

            return true;
        } catch (Exception e) {
            log.severe("  ✗ Failed to stop service: " + e.getMessage());
            return false;
        }
    }

    /**
     * True on the new engine, where the only thing that stays active is the live data polling, so
     * {@link LiveDataUsers} says whether it may be stopped. The old engine runs one service at a
     * time: active there is the service that was left, which has replaced the polling.
     */
    private static boolean mayKeepPolling(ObdLink link) {
        return link.engine() == ProtocolEngine.NEW;
    }

    /**
     * Step 2: Clear OBD data collections
     */
    private static boolean clearDataCollections(CleanupLevel level) {
        try {
            log.info("[2/6] Clearing data collections (level: " + level + ")...");

            int clearedCount = 0;

            // Always clear PidPvs (Mode 1 live data)
            if (ObdProt.PidPvs != null && !ObdProt.PidPvs.isEmpty()) {
                log.info("  → Clearing PidPvs: " + ObdProt.PidPvs.size() + " items");
                ObdProt.PidPvs.clear();
                clearedCount++;
            }

            // Clear VidPvs (Mode 9 vehicle info) for NORMAL+ cleanup
            if (level != CleanupLevel.SOFT && ObdProt.VidPvs != null && !ObdProt.VidPvs.isEmpty()) {
                log.info("  → Clearing VidPvs: " + ObdProt.VidPvs.size() + " items");
                ObdProt.VidPvs.clear();
                clearedCount++;
            }

            // Clear TidPvs (Mode 8 test control) for NORMAL+ cleanup
            if (level != CleanupLevel.SOFT && ObdProt.TidPvs != null && !ObdProt.TidPvs.isEmpty()) {
                log.info("  → Clearing TidPvs: " + ObdProt.TidPvs.size() + " items");
                ObdProt.TidPvs.clear();
                clearedCount++;
            }

            // Clear fault codes for HARD+ cleanup
            if ((level == CleanupLevel.HARD || level == CleanupLevel.FULL) &&
                ObdProt.tCodes != null && !ObdProt.tCodes.isEmpty()) {
                log.info("  → Clearing tCodes: " + ObdProt.tCodes.size() + " items");
                ObdProt.tCodes.clear();
                clearedCount++;
            }

            log.info("  ✓ Cleared " + clearedCount + " data collections");
            return true;
        } catch (Exception e) {
            log.severe("  ✗ Failed to clear data: " + e.getMessage());
            return false;
        }
    }

    /**
     * Step 3: Address all ECUs again. The old engine also forgets the addresses it learned; the
     * new one keeps them ({@link ObdLink#clearEcuSelection}).
     */
    private static boolean clearEcuAddresses(ObdLink link) {
        try {
            log.info("[3/6] Clearing ECU selection...");

            if (link != null) {
                link.clearEcuSelection();
                log.info("  → ECU addresses still known: " + link.ecuAddresses().size());
            }

            // Also clear EcuManager
            EcuManager.getInstance().clear();

            log.info("  ✓ ECU selection cleared");
            return true;
        } catch (RuntimeException e) {
            log.severe("  ✗ Failed to clear ECU selection: " + e.getMessage());
            return false;
        }
    }

    /**
     * True when the cleanup at {@code level} sends reset commands to an adapter that
     * {@code engine} drives.
     *
     * <p>On the new engine it never does. That engine sets the adapter up while it connects
     * (protocol spec 4.2) and turns headers off again itself after every request that needed
     * them (4.5), so its screens leave nothing behind to reset. A reset sent past it would turn
     * echo back on and drop the timing mode and the user's own init commands, and the engine,
     * not knowing, would send none of them again before the next connection.
     */
    public static boolean resetsAdapter(CleanupLevel level, ProtocolEngine engine) {
        return engine != ProtocolEngine.NEW && (level == CleanupLevel.HARD || level == CleanupLevel.FULL);
    }

    /** As {@link #resetsAdapter(CleanupLevel, ProtocolEngine)}, for the adapter link the app holds now. */
    public static boolean resetsAdapter(CleanupLevel level) {
        ObdLink link = LinkService.get().current();
        return link != null && resetsAdapter(level, link.engine());
    }

    /**
     * Step 4: Reset ELM327 adapter state
     */
    private static boolean resetAdapterState(ObdLink link, CleanupLevel level) {
        try {
            log.info("[4/6] Resetting adapter state (level: " + level + ")...");

            if (link == null) {
                log.warning("  ! No adapter link, skipping adapter reset");
                return true;
            }

            resetAdapter(link, level);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.severe("  ✗ Failed to reset adapter: " + e.getMessage());
            return false;
        }
    }

    /**
     * Sends the reset commands of step 4 over {@code link}, or nothing where
     * {@link #resetsAdapter(CleanupLevel, ProtocolEngine)} says the cleanup sends none.
     * Blocks while the adapter restarts.
     */
    public static void resetAdapter(ObdLink link, CleanupLevel level) throws InterruptedException {
        if (!resetsAdapter(level, link.engine())) {
            log.info("  → No reset sent: the engine keeps the adapter's settings itself");
            return;
        }

        if (level == CleanupLevel.FULL) {
            // FULL reset: ATZ (complete adapter reboot)
            log.info("  → Sending ATZ (full reset)");
            link.sendRaw("ATZ");
            Thread.sleep(2000); // Wait for adapter to restart

            log.info("  → Sending ATD (reset to defaults)");
            link.sendRaw("ATD");
            Thread.sleep(500);

        } else if (level == CleanupLevel.HARD) {
            // HARD reset: ATD (reset to defaults)
            log.info("  → Sending ATD (reset to defaults)");
            link.sendRaw("ATD");
            Thread.sleep(500);
        }

        // Always ensure headers are disabled
        log.info("  → Disabling headers (ATH0)");
        link.sendRaw("ATH0");
        Thread.sleep(200);

        log.info("  ✓ Adapter state reset");
    }

    /**
     * Step 5: Clear application-level state
     */
    private static boolean clearApplicationState() {
        try {
            log.info("[5/6] Clearing application state...");

            // Clear ECU manager (redundant with step 3, but ensures it's clean)
            EcuManager.getInstance().clear();

            // Note: Don't clear VehicleManager - VIN should persist across mode switches

            log.info("  ✓ Application state cleared");
            return true;
        } catch (Exception e) {
            log.severe("  ✗ Failed to clear application state: " + e.getMessage());
            return false;
        }
    }

    /**
     * Step 6: Validate that state is actually clean
     */
    private static boolean validateCleanState(ObdLink link) {
        try {
            log.info("[6/6] Validating clean state...");

            boolean isClean = true;

            // Check service is NONE, or only the polling that step 1 left on
            if (link != null && link.isActive()
                    && !(mayKeepPolling(link) && LinkService.get().liveDataUsers().isNeeded())) {
                log.warning("  ! The engine is still running a service");
                isClean = false;
            }

            // Check PidPvs is empty
            if (ObdProt.PidPvs != null && !ObdProt.PidPvs.isEmpty()) {
                log.warning("  ! PidPvs not empty: " + ObdProt.PidPvs.size() + " items remain");
                isClean = false;
            }

            // Check ecuAddresses is empty: old engine only, the new one keeps them by design
            if (link != null && link.engine() != ProtocolEngine.NEW && !link.ecuAddresses().isEmpty()) {
                log.warning("  ! ecuAddresses not empty: " + link.ecuAddresses().size() + " addresses remain");
                isClean = false;
            }

            if (isClean) {
                log.info("  ✓ State validation PASSED");
            } else {
                log.warning("  ✗ State validation FAILED - residual state detected");
            }

            return isClean;
        } catch (Exception e) {
            log.severe("  ✗ Failed to validate state: " + e.getMessage());
            return false;
        }
    }

    /**
     * Track service mode changes for cleanup decision making
     */
    public static void onServiceChanged(int newService) {
        lastServiceMode = newService;
        lastServiceChangeTime = System.currentTimeMillis();
        log.fine("Service changed to: " + ObdProt.getServiceName(newService));
    }

    /**
     * Get the last service mode (for cleanup decisions)
     */
    public static int getLastServiceMode() {
        return lastServiceMode;
    }

    /**
     * Get time since last service change (milliseconds)
     */
    public static long getTimeSinceLastServiceChange() {
        return System.currentTimeMillis() - lastServiceChangeTime;
    }
}
