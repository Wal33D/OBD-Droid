package com.obddroid.ui.activities;

import com.obddroid.connection.VehicleStatus;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.model.OperatingMode;

/**
 * What the main screen knows about the connection, kept for the whole process so a recreated
 * screen (rotation, a notification) finds it again. The link itself lives in LinkService.
 * <p>
 * Holds one {@link MainConnectionState} for its reconnect cooldown, disconnect guard, ECU
 * selection and the once-per-process auto-reconnect check, and how the overlay's wait for the
 * vehicle ended on this connection.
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
    private HomeStatus.Drop drop = HomeStatus.Drop.NEVER_OPENED;
    private boolean vehicleInfoRequested;
    private boolean linkSeenUp;
    private boolean adapterStartRequested;
    /** Written from whichever thread the vehicle events arrive on. */
    private volatile VehicleWait vehicleWait = VehicleWait.OPEN;

    /** Where the wait for the vehicle's VIN and data, which the overlay shows, stands. */
    private enum VehicleWait {
        /** Not over: nothing has ended it yet, or a new decode runs. */
        OPEN,
        /** It failed, and the failure is still on screen. */
        FAILED,
        /** Over: the vehicle is shown, or the user dismissed the failure. */
        OVER
    }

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

    /**
     * The overlay entered a state. What it says about the wait for the vehicle is kept for the
     * next screen: FAILED, READY (the vehicle is shown, or the user tapped the failure away), or
     * waiting again (a decode started). OFFLINE and CONNECTING say nothing about the wait; every
     * new screen passes through OFFLINE while it binds its views.
     */
    void noteOverlay(ConnectionOverlayController.State state) {
        if (state == ConnectionOverlayController.State.FAILED) {
            vehicleWait = VehicleWait.FAILED;
        } else if (state == ConnectionOverlayController.State.READY) {
            vehicleWait = VehicleWait.OVER;
        } else if (ConnectionOverlayController.isWaitingForVehicle(state)) {
            vehicleWait = VehicleWait.OPEN;
        }
    }

    /**
     * The overlay a newly created screen starts with (ui-spec 3.1): the one its connection is at.
     * A wait for the vehicle that already ended on this connection is not started again, so a
     * vehicle without a VIN does not bring the overlay back each time the screen is recreated.
     *
     * @param footerHasVehicleData true when the footer already shows a decoded vehicle
     */
    ConnectionOverlayController.State startingOverlay(boolean footerHasVehicleData) {
        if (mode == OperatingMode.OFFLINE) {
            return ConnectionOverlayController.State.OFFLINE;
        }
        if (mode != OperatingMode.ONLINE || footerHasVehicleData) {
            return ConnectionOverlayController.State.READY;
        }
        if (vehicleWait == VehicleWait.FAILED) {
            return ConnectionOverlayController.State.FAILED;
        }
        if (vehicleWait == VehicleWait.OVER) {
            return ConnectionOverlayController.State.READY;
        }
        return vehicleStatus.isVehicleConnected()
                ? ConnectionOverlayController.State.DECODING
                : ConnectionOverlayController.State.CONNECTING;
    }

    /** True after the link dropped without the user asking, until the next connect. */
    boolean isLinkLost() {
        return linkLost;
    }

    void setLinkLost(boolean lost) {
        linkLost = lost;
    }

    /**
     * What a drop of this connection is called: what the link said of its end, or else by how far
     * the screen saw it get. It stays after the connection ended, so a lost link keeps its name.
     */
    HomeStatus.Drop drop() {
        return drop;
    }

    /** This connection got far enough for a drop to be called {@code to}; it never goes back. */
    void raiseDrop(HomeStatus.Drop to) {
        if (to.compareTo(drop) > 0) {
            drop = to;
        }
    }

    /** The link said how this connection ended: that replaces what the screen saw, either way. */
    void setDrop(HomeStatus.Drop told) {
        drop = told;
    }

    /**
     * Claims the vehicle information request (VIN and Service 09) of this connection. The demo is
     * never asked: its answers would replace "Demo car" in the footer.
     *
     * @return true the first time after {@link #startConnection}, except in the demo
     */
    boolean claimVehicleInfoRequest() {
        if (mode == OperatingMode.DEMO || vehicleInfoRequested) {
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
     * A new connection starts: forget the vehicle, its status, the ECU, the lost mark, how far the
     * last connection got and how the wait for the last vehicle ended. After a lost link the last
     * vehicle stays known until here; the adapter may be in another car now, so the VIN has to be
     * read again.
     */
    void startConnection(OperatingMode newMode) {
        mode = newMode;
        vehicleStatus = VehicleStatus.NONE;
        linkLost = false;
        drop = HomeStatus.Drop.NEVER_OPENED;
        vehicleInfoRequested = false;
        linkSeenUp = false;
        adapterStartRequested = false;
        vehicleWait = VehicleWait.OPEN;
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
        vehicleWait = VehicleWait.OPEN;
        connection.resetEcu();
    }
}
