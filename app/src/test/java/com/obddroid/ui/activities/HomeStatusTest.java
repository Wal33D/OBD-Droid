package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.ui.activities.HomeStatus.Line;
import com.obddroid.ui.model.OperatingMode;

import org.junit.Test;

/** UI-MAIN-02: each link state maps to its subtitle; demo shows no adapter states; ECU rules. */
public class HomeStatusTest {

    private static Line online(VehicleStatus status) {
        return HomeStatus.line(OperatingMode.ONLINE, ConnectionState.CONNECTED, status, false, false);
    }

    @Test
    public void offlineSaysNotConnectedOrLost() {
        assertEquals(Line.NOT_CONNECTED,
                HomeStatus.line(OperatingMode.OFFLINE, null, VehicleStatus.NONE, false, false));
        assertEquals(Line.NOT_CONNECTED, HomeStatus.line(OperatingMode.OFFLINE,
                ConnectionState.OFFLINE, VehicleStatus.DISCONNECTED, false, false));
        assertEquals(Line.LINK_LOST,
                HomeStatus.line(OperatingMode.OFFLINE, ConnectionState.OFFLINE, VehicleStatus.NONE, false, true));
    }

    @Test
    public void adapterStatesWhileOnline() {
        assertEquals(Line.CONNECTING, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.CONNECTING, VehicleStatus.NONE, false, false));
        assertEquals(Line.CONNECTING, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.NONE, VehicleStatus.NONE, false, false));
        assertEquals(Line.CONNECTING, online(VehicleStatus.NONE));
        assertEquals(Line.CONNECTING, online(VehicleStatus.INITIALIZING));
        assertEquals(Line.ADAPTER_READY, online(VehicleStatus.ADAPTER_READY));
        assertEquals(Line.ADAPTER_READY, online(VehicleStatus.SEARCHING));
    }

    @Test
    public void vehicleStatesWhileOnline() {
        assertEquals(Line.VEHICLE_CONNECTED, online(VehicleStatus.CONNECTED));
        assertEquals(Line.VEHICLE_CONNECTED, online(VehicleStatus.ECUS_DETECTED));
        assertEquals(Line.ECU_SELECTED, online(VehicleStatus.ECU_SELECTED));
        assertEquals(Line.NO_VEHICLE_DATA, online(VehicleStatus.NO_DATA));
        assertEquals(Line.LINK_LOST, online(VehicleStatus.DISCONNECTED));
        assertEquals(Line.LINK_LOST, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.OFFLINE, VehicleStatus.CONNECTED, false, false));
    }

    @Test
    public void stoppedAndErrorKeepTheLineShown() {
        assertNull(online(VehicleStatus.STOPPED));
        assertNull(online(VehicleStatus.ERROR));
    }

    @Test
    public void demoAndFileShowNoAdapterStates() {
        for (VehicleStatus status : VehicleStatus.values()) {
            assertEquals(Line.VEHICLE_CONNECTED, HomeStatus.line(OperatingMode.DEMO,
                    ConnectionState.NONE, status, false, false));
            assertEquals(Line.VEHICLE_CONNECTED, HomeStatus.line(OperatingMode.FILE,
                    ConnectionState.OFFLINE, status, true, false));
        }
    }

    @Test
    public void aChosenEcuStaysOnScreen() {
        assertEquals(Line.ECU_SELECTED, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.CONNECTED, VehicleStatus.CONNECTED, true, false));
        assertEquals(Line.ECU_SELECTED, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.CONNECTED, VehicleStatus.ECUS_DETECTED, true, false));
    }
}
