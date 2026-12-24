package com.obddroid.ui.activities;

import com.obddroid.connection.VehicleStatus;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.model.OperatingMode;

/**
 * What the main screen knows about the connection, kept for the whole process so a recreated
 * screen (rotation, a notification) finds it again. The link itself lives in LinkService.
 * <p>
 * Holds one {@link MainConnectionState} for its reconnect cooldown, disconnect guard, ECU
 * selection and the once-per-process auto-reconnect check.
 */
final class HomeSession {

    private static final HomeSession PROCESS =
            new HomeSession(() -> VehicleManager.getInstance().clearVehicle());

    final MainConnectionState connection = new MainConnectionState();

    /** Drops the VIN, the decoded vehicle and the Service 09 answers of the last connection. */
    private final Runnable forgetVehicle;

    private OperatingMode mode = OperatingMode.OFFLINE;
    private VehicleStatus vehicleStatus = VehicleStatus.NONE;
    private boolean linkLost;
    private boolean vehicleInfoRequested;
    private boolean linkSeenUp;
    private boolean adapterStartRequested;

    HomeSession(Runnable forgetVehicle) {
        this.forgetVehicle = forgetVehicle;
    }

    /** The process-wide session. */
    static HomeSession get() {
        return PROCESS;
    }

    OperatingMode mode() {
        return mode;
    }

    void setMode(OperatingMode mode) {
        this.mode = mode;
    }

    /** The last vehicle status the link reported on this connection; NONE before any. */
    VehicleStatus vehicleStatus() {
        return vehicleStatus;
    }

    void setVehicleStatus(VehicleStatus status) {
        vehicleStatus = status != null ? status : VehicleStatus.NONE;
    }

    /** True after the link dropped without the user asking, until the next connect. */
    boolean isLinkLost() {
        return linkLost;
    }

    void setLinkLost(boolean lost) {
        linkLost = lost;
    }

    /**
     * Claims the vehicle information request (VIN and Service 09) of this connection.
     *
     * @return true the first time after {@link #startConnection}
     */
    boolean claimVehicleInfoRequest() {
        if (vehicleInfoRequested) {
            return false;
        }
        vehicleInfoRequested = true;
        return true;
    }

    /** True once the screen saw this connection's adapter link opening or open. */
    boolean wasLinkSeenUp() {
        return linkSeenUp;
    }

    void markLinkSeenUp() {
        linkSeenUp = true;
    }

    /**
     * Claims the start of the adapter session (ObdLink.initialize) of this connection.
     *
     * @return true the first time after {@link #startConnection}
     */
    boolean claimAdapterStart() {
        if (adapterStartRequested) {
            return false;
        }
        adapterStartRequested = true;
        return true;
    }

    /**
     * A new connection starts: forget the vehicle, its status, the ECU and the lost mark. After a
     * lost link the last vehicle stays known until here; the adapter may be in another car now, so
     * the VIN has to be read again.
     */
    void startConnection(OperatingMode newMode) {
        mode = newMode;
        vehicleStatus = VehicleStatus.NONE;
        linkLost = false;
        vehicleInfoRequested = false;
        linkSeenUp = false;
        adapterStartRequested = false;
        connection.resetEcu();
        forgetVehicle.run();
    }

    /** The connection ended; {@code lost} when the user did not ask for it. */
    void endConnection(boolean lost) {
        mode = OperatingMode.OFFLINE;
        vehicleStatus = VehicleStatus.NONE;
        linkLost = lost;
        vehicleInfoRequested = false;
        linkSeenUp = false;
        adapterStartRequested = false;
        connection.resetEcu();
    }
}
