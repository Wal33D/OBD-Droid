package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.obddroid.connection.ConnectionEnd;
import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.ui.activities.HomeStatus.Drop;
import com.obddroid.ui.activities.HomeStatus.Line;
import com.obddroid.ui.model.OperatingMode;

import org.junit.Test;

/**
 * UI-MAIN-02: each link state maps to its subtitle; demo shows no adapter states; ECU rules; a
 * connection that ended by itself is named for how far it got (obd-6po).
 */
public class HomeStatusTest {

    private static Line online(VehicleStatus status) {
        return HomeStatus.line(OperatingMode.ONLINE, ConnectionState.CONNECTED, status, false, false,
                Drop.LOST);
    }

    /** The three places a connection that ended by itself shows, for one way of ending. */
    private static void assertDropShows(Line expected, Drop drop) {
        assertEquals("after the end", expected, HomeStatus.line(OperatingMode.OFFLINE,
                ConnectionState.OFFLINE, VehicleStatus.NONE, false, true, drop));
        assertEquals("the adapter connection is gone, the session not ended yet", expected,
                HomeStatus.line(OperatingMode.ONLINE, ConnectionState.OFFLINE, VehicleStatus.INITIALIZING,
                        false, false, drop));
        assertEquals("the link's end is heard before the adapter connection reports it", expected,
                HomeStatus.line(OperatingMode.ONLINE, ConnectionState.CONNECTED, VehicleStatus.DISCONNECTED,
                        false, false, drop));
    }

    // ---- obd-6po: the subtitle says what the link's message says ------------------------------

    @Test
    public void anAdapterThatNeverAnsweredIsNotCalledALostConnection() {
        assertDropShows(Line.ADAPTER_SILENT, Drop.ADAPTER_SILENT);
    }

    @Test
    public void aConnectThatNeverOpenedIsNotCalledALostConnection() {
        assertDropShows(Line.CONNECT_FAILED, Drop.NEVER_OPENED);
    }

    @Test
    public void aLinkThatWasUpAndDroppedIsStillALostConnection() {
        assertDropShows(Line.LINK_LOST, Drop.LOST);
    }

    @Test
    public void theVehicleStatusTellsHowFarTheConnectionGot() {
        assertNull(HomeStatus.reached(null));
        assertNull(HomeStatus.reached(VehicleStatus.NONE));
        assertNull("the end itself does not tell", HomeStatus.reached(VehicleStatus.DISCONNECTED));
        assertEquals(Drop.ADAPTER_SILENT, HomeStatus.reached(VehicleStatus.INITIALIZING));
        for (VehicleStatus status : VehicleStatus.values()) {
            if (status != VehicleStatus.NONE && status != VehicleStatus.DISCONNECTED
                    && status != VehicleStatus.INITIALIZING) {
                assertEquals(status.name(), Drop.LOST, HomeStatus.reached(status));
            }
        }
    }

    @Test
    public void aDropIsOnlyNamedWhenTheLinkWasLost() {
        for (Drop drop : Drop.values()) {
            assertEquals(Line.NOT_CONNECTED, HomeStatus.line(OperatingMode.OFFLINE,
                    ConnectionState.OFFLINE, VehicleStatus.NONE, false, false, drop));
            assertEquals(Line.CONNECTING, HomeStatus.line(OperatingMode.ONLINE,
                    ConnectionState.CONNECTING, VehicleStatus.NONE, false, false, drop));
            assertEquals(Line.CONNECTING, HomeStatus.line(OperatingMode.ONLINE,
                    ConnectionState.CONNECTED, VehicleStatus.INITIALIZING, false, false, drop));
        }
    }

    @Test
    public void offlineSaysNotConnectedOrLost() {
        assertEquals(Line.NOT_CONNECTED,
                HomeStatus.line(OperatingMode.OFFLINE, null, VehicleStatus.NONE, false, false, Drop.LOST));
        assertEquals(Line.NOT_CONNECTED, HomeStatus.line(OperatingMode.OFFLINE,
                ConnectionState.OFFLINE, VehicleStatus.DISCONNECTED, false, false, Drop.LOST));
        assertEquals(Line.LINK_LOST, HomeStatus.line(OperatingMode.OFFLINE, ConnectionState.OFFLINE,
                VehicleStatus.NONE, false, true, Drop.LOST));
    }

    @Test
    public void adapterStatesWhileOnline() {
        assertEquals(Line.CONNECTING, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.CONNECTING, VehicleStatus.NONE, false, false, Drop.NEVER_OPENED));
        assertEquals(Line.CONNECTING, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.NONE, VehicleStatus.NONE, false, false, Drop.NEVER_OPENED));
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
                ConnectionState.OFFLINE, VehicleStatus.CONNECTED, false, false, Drop.LOST));
    }

    @Test
    public void theLinksOwnAccountOfAnEndHasTheSameNameHere() {
        assertEquals(Drop.NEVER_OPENED, HomeStatus.dropOf(ConnectionEnd.NEVER_OPENED));
        assertEquals(Drop.ADAPTER_SILENT, HomeStatus.dropOf(ConnectionEnd.ADAPTER_SILENT));
        assertEquals(Drop.LOST, HomeStatus.dropOf(ConnectionEnd.LOST));
        assertNull(HomeStatus.dropOf(ConnectionEnd.NONE));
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
                    ConnectionState.NONE, status, false, false, Drop.NEVER_OPENED));
            assertEquals(Line.VEHICLE_CONNECTED, HomeStatus.line(OperatingMode.FILE,
                    ConnectionState.OFFLINE, status, true, false, Drop.LOST));
        }
    }

    @Test
    public void aChosenEcuStaysOnScreen() {
        assertEquals(Line.ECU_SELECTED, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.CONNECTED, VehicleStatus.CONNECTED, true, false, Drop.LOST));
        assertEquals(Line.ECU_SELECTED, HomeStatus.line(OperatingMode.ONLINE,
                ConnectionState.CONNECTED, VehicleStatus.ECUS_DETECTED, true, false, Drop.LOST));
    }
}
