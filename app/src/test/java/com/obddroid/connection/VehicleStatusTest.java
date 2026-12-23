package com.obddroid.connection;

import static org.junit.Assert.assertEquals;

import com.obddroid.link.LinkState;

import org.junit.Test;

import java.util.EnumSet;

public class VehicleStatusTest {

    /** Spec 10: STOPPED keeps the link open, so a request still reaches the vehicle. */
    @Test
    public void theVehicleIsConnectedInTheseEngineStatesOnly() {
        EnumSet<LinkState> connected =
                EnumSet.of(LinkState.VEHICLE_CONNECTED, LinkState.ECU_SELECTED, LinkState.STOPPED);
        for (LinkState state : LinkState.values()) {
            assertEquals(state.name(), connected.contains(state),
                    VehicleStatus.of(state.name()).isVehicleConnected());
        }
    }
}
