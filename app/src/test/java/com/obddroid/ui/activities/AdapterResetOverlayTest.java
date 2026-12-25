package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;

import android.app.Activity;

import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.activities.ConnectionOverlayController.State;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.logging.Logger;

/**
 * The connection overlay while the engine sets the adapter up again on an open connection
 * (obd-0sp): "connection required" is only for a connection that is gone.
 */
public class AdapterResetOverlayTest {

    private final VehicleManager vehicles = VehicleManager.getInstance();
    private final ConnectionOverlayController overlay = new ConnectionOverlayController(new Activity(),
            new MainConnectionState(), () -> true, Logger.getAnonymousLogger(), () -> vehicles, Runnable::run);

    @Before
    public void connectToAVehicle() {
        vehicles.onAdapterState(ConnectionState.CONNECTING);
        vehicles.onAdapterState(ConnectionState.CONNECTED);
        engineStates("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED");
        vehicles.setVIN("TESTTESTTESTTESTA"); // made up, not a real vehicle
        overlay.bindViews();
        overlay.setState(State.READY);
    }

    @After
    public void forgetTheVehicle() {
        overlay.release();
        vehicles.clearVehicle();
        vehicles.onAdapterState(ConnectionState.NONE);
        vehicles.setECUConnectionState(VehicleStatus.NONE);
    }

    private void engineStates(String... names) {
        for (String name : names) {
            vehicles.setECUConnectionState(VehicleStatus.of(name));
        }
    }

    @Test
    public void anAdapterResetLeavesTheOverlayAway() {
        engineStates("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED");

        assertEquals(State.READY, overlay.getState());
    }

    @Test
    public void aNewConnectionStillResetsTheOverlay() {
        vehicles.onAdapterState(ConnectionState.OFFLINE);
        vehicles.onAdapterState(ConnectionState.CONNECTING);

        assertEquals(State.OFFLINE, overlay.getState());
    }

    /** Home forgets the vehicle itself and shows CONNECTING before the link reports it. */
    @Test
    public void aConnectionTheScreenAlreadyStartedKeepsItsConnectingOverlay() {
        vehicles.clearVehicle();
        overlay.setState(State.CONNECTING);

        vehicles.onAdapterState(ConnectionState.CONNECTING);
        vehicles.onAdapterState(ConnectionState.CONNECTED);
        engineStates("ADAPTER_INIT");

        assertEquals(State.CONNECTING, overlay.getState());
    }
}
