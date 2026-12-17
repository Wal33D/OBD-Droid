package com.obddroid.ui.activities;

import com.obddroid.R;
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
        LINK_LOST(R.string.home_status_link_lost);

        final int textRes;

        Line(int textRes) {
            this.textRes = textRes;
        }
    }

    /**
     * The line for each vehicle status once the adapter is connected. A status missing here
     * (stopped, error) keeps the line already shown.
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
        BY_VEHICLE.put(VehicleStatus.DISCONNECTED, Line.LINK_LOST);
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
     * @return the line to show, or null to keep the line already shown
     */
    static Line line(OperatingMode mode, ConnectionState adapter, VehicleStatus vehicle,
                     boolean ecuUserSelected, boolean linkLost) {
        if (mode == OperatingMode.DEMO || mode == OperatingMode.FILE) {
            // No adapter here: its states are never shown.
            return Line.VEHICLE_CONNECTED;
        }
        if (mode != OperatingMode.ONLINE) {
            return linkLost ? Line.LINK_LOST : Line.NOT_CONNECTED;
        }
        if (adapter == ConnectionState.OFFLINE) {
            return Line.LINK_LOST;
        }
        if (adapter != ConnectionState.CONNECTED) {
            return Line.CONNECTING;
        }
        Line line = BY_VEHICLE.get(vehicle != null ? vehicle : VehicleStatus.NONE);
        if (line == Line.VEHICLE_CONNECTED && ecuUserSelected) {
            // A chosen ECU stays on screen when the vehicle reports in again.
            return Line.ECU_SELECTED;
        }
        return line;
    }
}
