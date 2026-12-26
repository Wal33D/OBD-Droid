package com.obddroid.ui.activities;

import com.obddroid.R;
import com.obddroid.connection.ConnectionEnd;
import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.ui.model.OperatingMode;

import java.util.EnumMap;
import java.util.Map;

/**
 * The connection line under the main screen's title (docs/ui-spec.md 3.1), from the mode, the
 * adapter connection and the vehicle status the link reports.
 */
final class HomeStatus {

    /** What the subtitle says. */
    enum Line {
        NOT_CONNECTED(R.string.home_status_not_connected),
        CONNECTING(R.string.home_status_connecting),
        ADAPTER_READY(R.string.home_status_adapter_ready),
        VEHICLE_CONNECTED(R.string.home_status_vehicle_connected),
        ECU_SELECTED(R.string.home_status_ecu_selected),
        NO_VEHICLE_DATA(R.string.home_status_no_vehicle_data),
        CONNECT_FAILED(R.string.home_status_connect_failed),
        ADAPTER_SILENT(R.string.home_status_adapter_silent),
        LINK_LOST(R.string.home_status_link_lost);

        final int textRes;

        Line(int textRes) {
            this.textRes = textRes;
        }
    }

    /**
     * What a connection that ends without the user asking is called. The link tells the three
     * apart in the message it shows (unable to connect, the adapter did not respond, connection
     * lost) and in its {@link ConnectionEnd}; the subtitle under that message says the same. From
     * a link that does not tell, the name goes by how far the connection got, in this order.
     */
    enum Drop {
        /** The adapter connection never opened. */
        NEVER_OPENED(Line.CONNECT_FAILED),
        /** It opened, and the adapter did not answer its setup. */
        ADAPTER_SILENT(Line.ADAPTER_SILENT),
        /** A connection that was open is gone. */
        LOST(Line.LINK_LOST);

        final Line line;

        Drop(Line line) {
            this.line = line;
        }
    }

    /**
     * The line for each vehicle status once the adapter is connected. A status missing here
     * (stopped, error) keeps the line already shown; DISCONNECTED is a drop, named by how far the
     * connection got.
     */
    private static final Map<VehicleStatus, Line> BY_VEHICLE = new EnumMap<>(VehicleStatus.class);

    static {
        BY_VEHICLE.put(VehicleStatus.NONE, Line.CONNECTING);
        BY_VEHICLE.put(VehicleStatus.INITIALIZING, Line.CONNECTING);
        BY_VEHICLE.put(VehicleStatus.ADAPTER_READY, Line.ADAPTER_READY);
        BY_VEHICLE.put(VehicleStatus.SEARCHING, Line.ADAPTER_READY);
        BY_VEHICLE.put(VehicleStatus.ECUS_DETECTED, Line.VEHICLE_CONNECTED);
        BY_VEHICLE.put(VehicleStatus.CONNECTED, Line.VEHICLE_CONNECTED);
        BY_VEHICLE.put(VehicleStatus.ECU_SELECTED, Line.ECU_SELECTED);
        BY_VEHICLE.put(VehicleStatus.NO_DATA, Line.NO_VEHICLE_DATA);
    }

    private HomeStatus() {
    }

    /**
     * The subtitle for the current situation.
     *
     * @param mode            where data comes from
     * @param adapter         the adapter connection, or null when no link exists
     * @param vehicle         the vehicle status reported on this connection
     * @param ecuUserSelected true once the user chose one ECU
     * @param linkLost        true when the last connection dropped without the user asking
     * @param drop            what a drop of this connection is called: of the last one when none runs
     * @return the line to show, or null to keep the line already shown
     */
    static Line line(OperatingMode mode, ConnectionState adapter, VehicleStatus vehicle,
                     boolean ecuUserSelected, boolean linkLost, Drop drop) {
        if (mode == OperatingMode.DEMO || mode == OperatingMode.FILE) {
            // No adapter here: its states are never shown.
            return Line.VEHICLE_CONNECTED;
        }
        if (mode != OperatingMode.ONLINE) {
            return linkLost ? drop.line : Line.NOT_CONNECTED;
        }
        if (adapter == ConnectionState.OFFLINE) {
            return drop.line;
        }
        if (adapter != ConnectionState.CONNECTED) {
            return Line.CONNECTING;
        }
        if (vehicle == VehicleStatus.DISCONNECTED) {
            // The link's end, heard before the adapter connection reports it.
            return drop.line;
        }
        Line line = BY_VEHICLE.get(vehicle != null ? vehicle : VehicleStatus.NONE);
        if (line == Line.VEHICLE_CONNECTED && ecuUserSelected) {
            // A chosen ECU stays on screen when the vehicle reports in again.
            return Line.ECU_SELECTED;
        }
        return line;
    }

    /**
     * How far a connection has got once the link reports this vehicle status.
     *
     * @return what a drop from here is called, or null when the status does not tell: none yet,
     *         or the end itself
     */
    static Drop reached(VehicleStatus status) {
        if (status == null || status == VehicleStatus.NONE || status == VehicleStatus.DISCONNECTED) {
            return null;
        }
        // Being set up, the adapter has not answered for good yet; every later status needs it ready.
        return status == VehicleStatus.INITIALIZING ? Drop.ADAPTER_SILENT : Drop.LOST;
    }

    /**
     * What the link's own account of a connection's end is called here.
     *
     * @return null when the link has nothing to tell
     */
    static Drop dropOf(ConnectionEnd end) {
        switch (end) {
            case NEVER_OPENED:
                return Drop.NEVER_OPENED;
            case ADAPTER_SILENT:
                return Drop.ADAPTER_SILENT;
            case LOST:
                return Drop.LOST;
            default:
                return null;
        }
    }
}
