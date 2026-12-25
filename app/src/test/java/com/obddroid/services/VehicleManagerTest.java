package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.utils.VehicleData;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class VehicleManagerTest {

    private static final String CAR_A = "TESTTESTTESTTESTA"; // made up, not real vehicles
    private static final String CAR_B = "TESTTESTTESTTESTB";

    private final VehicleManager vm = VehicleManager.getInstance();
    private final List<VehicleStatus> notified = new ArrayList<>();
    private int disconnects;
    private final VehicleManager.VehicleChangeListener listener =
            new VehicleManager.SimpleVehicleChangeListener() {
                @Override
                public void onECUConnectionChanged(VehicleStatus state) {
                    notified.add(state);
                }

                @Override
                public void onVehicleDisconnected() {
                    disconnects++;
                }
            };

    private static List<VehicleInfo> answer(int ecu, int infoType, int... payload) {
        return VehicleInfoDecoder.decode(infoType,
                Collections.singletonList(EcuMessage.of(ecu, payload)), true);
    }

    @Before
    public void setUp() {
        vm.clearVehicle();
        vm.onAdapterState(ConnectionState.NONE);
        vm.setECUConnectionState(VehicleStatus.NONE);
        vm.addListener(listener);
    }

    @After
    public void tearDown() {
        vm.removeListener(listener);
        vm.clearVehicle();
        vm.onAdapterState(ConnectionState.NONE);
        vm.setECUConnectionState(VehicleStatus.NONE);
    }

    @Test
    public void vehicleInfoReplacesTheSameInfoTypeFromTheSameEcu() {
        assertFalse(vm.hasVehicleInfo());

        vm.addVehicleInfo(answer(0x7E8, VehicleInfo.IPT_SPARK, 0x49, 0x08, 0x02, 0x00, 0x01, 0x00, 0x02));
        vm.addVehicleInfo(answer(0x7E9, VehicleInfo.IPT_SPARK, 0x49, 0x08, 0x02, 0x00, 0x03, 0x00, 0x04));
        vm.addVehicleInfo(answer(0x7E8, VehicleInfo.IPT_SPARK, 0x49, 0x08, 0x02, 0x00, 0x05, 0x00, 0x06));

        List<VehicleInfo> stored = vm.getVehicleInfo();
        assertTrue(vm.hasVehicleInfo());
        assertEquals(2, stored.size());
        assertEquals(0x7E9, stored.get(0).ecu());
        assertEquals(0x7E8, stored.get(1).ecu());
        assertEquals(5, stored.get(1).numbers()[0]);

        vm.clearVehicleInfo();
        assertFalse(vm.hasVehicleInfo());
    }

    @Test
    public void ecusDetectedIsNotAnnouncedButOtherStatesAre() {
        vm.setECUConnectionState(VehicleStatus.ECUS_DETECTED);
        vm.setECUConnectionState(VehicleStatus.CONNECTED);

        assertEquals(Collections.singletonList(VehicleStatus.CONNECTED), notified);
        assertEquals(VehicleStatus.CONNECTED, vm.getECUConnectionState());
    }

    @Test
    public void aLateDecodeOfThePreviousCarIsIgnored() {
        try {
            vm.setVIN(CAR_A);
            vm.clearVehicle();
            vm.handleDecodedVehicle(CAR_A, new VehicleData());
            assertNull(vm.getCurrentVehicleData());

            vm.setVIN(CAR_B);
            vm.handleDecodedVehicle(CAR_A, new VehicleData());
            assertNull(vm.getCurrentVehicleData());

            VehicleData decodedB = new VehicleData();
            vm.handleDecodedVehicle(CAR_B, decodedB);
            vm.handleDecodingError(CAR_A, "late");
            assertSame(decodedB, vm.getCurrentVehicleData());
        } finally {
            vm.clearVehicle();
        }
    }

    @Test
    public void ecuCountsAsConnectedOnlyOnceSelected() {
        vm.setECUConnectionState(VehicleStatus.CONNECTED);
        assertFalse(vm.isECUConnected());

        vm.setECUSelected(true);
        assertTrue(vm.isECUConnected());

        vm.setECUConnectionState(VehicleStatus.NO_DATA);
        assertFalse(vm.isECUConnected());
    }

    @Test
    public void stoppingPollingKeepsTheSelectedEcu() {
        vm.setECUConnectionState(VehicleStatus.CONNECTED);
        vm.setECUSelected(true);

        vm.setECUConnectionState(VehicleStatus.STOPPED);
        assertTrue(vm.isECUConnected());

        vm.setECUConnectionState(VehicleStatus.CONNECTED);
        assertTrue(vm.isECUConnected());
    }

    /** Opens an adapter connection to {@code vin}, up to its decoded data and a Service 09 answer. */
    private VehicleData connectTo(String vin) {
        vm.onAdapterState(ConnectionState.CONNECTING);
        vm.onAdapterState(ConnectionState.CONNECTED);
        engineStates("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED");
        vm.setVIN(vin);
        VehicleData data = new VehicleData();
        vm.handleDecodedVehicle(vin, data);
        vm.addVehicleInfo(answer(0x7E8, VehicleInfo.IPT_SPARK, 0x49, 0x08, 0x02, 0x00, 0x01, 0x00, 0x02));
        return data;
    }

    private void engineStates(String... names) {
        for (String name : names) {
            vm.setECUConnectionState(VehicleStatus.of(name));
        }
    }

    private void assertForgotten() {
        assertNull(vm.getCurrentVIN());
        assertNull(vm.getCurrentVehicleData());
        assertFalse(vm.hasVehicleInfo());
    }

    @Test
    public void anAdapterResetOnAnOpenConnectionKeepsTheVehicle() {
        VehicleData data = connectTo(CAR_A);

        engineStates("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED");
        // Another reset before the vehicle was found again
        engineStates("ADAPTER_INIT", "ADAPTER_READY", "ADAPTER_INIT", "ADAPTER_READY", "VEHICLE_CONNECTED");

        assertEquals(CAR_A, vm.getCurrentVIN());
        assertSame(data, vm.getCurrentVehicleData());
        assertTrue(vm.hasVehicleInfo());
        assertEquals(0, disconnects);
    }

    @Test
    public void anotherVinAfterAnAdapterResetReplacesTheVehicle() {
        connectTo(CAR_A);
        engineStates("ADAPTER_INIT", "ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED");

        vm.setVIN(CAR_B);

        assertEquals(CAR_B, vm.getCurrentVIN());
        assertNull("the data of the first car", vm.getCurrentVehicleData());
    }

    @Test
    public void aReconnectAfterALostLinkForgetsTheVehicle() {
        connectTo(CAR_A);

        engineStates("LINK_LOST");
        vm.onAdapterState(ConnectionState.OFFLINE);
        assertEquals("known until the next connection", CAR_A, vm.getCurrentVIN());

        vm.onAdapterState(ConnectionState.CONNECTING);
        assertForgotten();
        assertEquals(1, disconnects);
    }

    @Test
    public void switchingAdaptersForgetsTheVehicleOnce() {
        connectTo(CAR_A);

        vm.onAdapterState(ConnectionState.CONNECTING);
        assertForgotten();
        // The engine's first state may be heard before the connection is reported open
        engineStates("ADAPTER_INIT");
        vm.onAdapterState(ConnectionState.CONNECTED);
        engineStates("ADAPTER_READY", "SEARCHING", "VEHICLE_CONNECTED");

        assertEquals(1, disconnects);
    }

    @Test
    public void aNewConnectionWithNoVehicleKnownAnnouncesNoDisconnect() {
        vm.onAdapterState(ConnectionState.CONNECTING);
        vm.onAdapterState(ConnectionState.CONNECTED);
        engineStates("ADAPTER_INIT");

        assertEquals(0, disconnects);
    }

    @Test
    public void aSessionWithoutAnAdapterConnectionStartsWithoutTheLastVehicle() {
        engineStates("VEHICLE_CONNECTED");
        vm.setVIN(CAR_A);

        engineStates("ADAPTER_INIT");

        assertForgotten();
        assertEquals(1, disconnects);
    }
}
