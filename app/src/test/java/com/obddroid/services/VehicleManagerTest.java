package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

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

    private final VehicleManager vm = VehicleManager.getInstance();
    private final List<VehicleStatus> notified = new ArrayList<>();
    private final VehicleManager.VehicleChangeListener listener =
            new VehicleManager.SimpleVehicleChangeListener() {
                @Override
                public void onECUConnectionChanged(VehicleStatus state) {
                    notified.add(state);
                }
            };

    private static List<VehicleInfo> answer(int ecu, int infoType, int... payload) {
        return VehicleInfoDecoder.decode(infoType,
                Collections.singletonList(EcuMessage.of(ecu, payload)), true);
    }

    @Before
    public void setUp() {
        vm.clearVehicleInfo();
        vm.setECUConnectionState(VehicleStatus.NONE);
        vm.addListener(listener);
    }

    @After
    public void tearDown() {
        vm.removeListener(listener);
        vm.clearVehicleInfo();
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
        String carA = "TESTTESTTESTTESTA"; // made up, not real vehicles
        String carB = "TESTTESTTESTTESTB";
        try {
            vm.setVIN(carA);
            vm.clearVehicle();
            vm.handleDecodedVehicle(carA, new VehicleData());
            assertNull(vm.getCurrentVehicleData());

            vm.setVIN(carB);
            vm.handleDecodedVehicle(carA, new VehicleData());
            assertNull(vm.getCurrentVehicleData());

            VehicleData decodedB = new VehicleData();
            vm.handleDecodedVehicle(carB, decodedB);
            vm.handleDecodingError(carA, "late");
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
}
