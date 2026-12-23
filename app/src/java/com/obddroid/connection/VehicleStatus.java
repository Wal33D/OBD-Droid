package com.obddroid.connection;

/**
 * The vehicle side of a connection as the app's screens see it, whichever {@link ProtocolEngine}
 * runs. {@link ObdLink.Listener#onStatus(String)} reports the engine's own state name;
 * {@link #of(String)} turns either engine's name into one of these.
 */
public enum VehicleStatus {
    /** Nothing known yet. */
    NONE,
    /** The adapter is being set up. */
    INITIALIZING,
    /** The adapter is ready; no vehicle protocol yet. */
    ADAPTER_READY,
    /** Looking for the vehicle's protocol or its ECUs. */
    SEARCHING,
    /** ECUs answered; none chosen yet. */
    ECUS_DETECTED,
    /** One ECU is addressed. */
    ECU_SELECTED,
    /** The vehicle answers. */
    CONNECTED,
    /** The vehicle did not answer. */
    NO_DATA,
    /** Polling stopped; the link is still open and the vehicle still takes requests (spec 10). */
    STOPPED,
    /** No adapter connection. */
    DISCONNECTED,
    /** A bus, data or receive error. */
    ERROR;

    /** True while the vehicle answers requests, polled or not. */
    public boolean isVehicleConnected() {
        return this == CONNECTED || this == ECU_SELECTED || this == ECUS_DETECTED || this == STOPPED;
    }

    /**
     * The status for an engine's state name: a {@link com.obddroid.link.LinkState} name from the
     * new engine, or a state name from the old one. Unknown names give {@link #NONE}.
     */
    public static VehicleStatus of(String engineStatus) {
        if (engineStatus == null) {
            return NONE;
        }
        switch (engineStatus) {
            case "INITIALIZING":
            case "ADAPTER_INIT":
                return INITIALIZING;
            case "INITIALIZED":
            case "ADAPTER_READY":
                return ADAPTER_READY;
            case "CONNECTING":
            case "ECU_DETECT":
            case "SEARCHING":
                return SEARCHING;
            case "ECU_DETECTED":
                return ECUS_DETECTED;
            case "ECU_SELECTED":
                return ECU_SELECTED;
            case "CONNECTED":
            case "VEHICLE_CONNECTED":
                return CONNECTED;
            case "NODATA":
            case "NO_VEHICLE_DATA":
                return NO_DATA;
            case "STOPPED":
                return STOPPED;
            case "DISCONNECTED":
            case "LINK_LOST":
                return DISCONNECTED;
            case "BUSERROR":
            case "DATAERROR":
            case "RXERROR":
            case "ERROR":
                return ERROR;
            default:
                return NONE;
        }
    }
}
