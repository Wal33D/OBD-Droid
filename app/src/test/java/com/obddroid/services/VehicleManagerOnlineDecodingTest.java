package com.obddroid.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.utils.FakeVinWeb;
import com.obddroid.utils.OnlineVinDecoding;
import com.obddroid.utils.VehicleData;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** obd-78m3: every way a VIN gets to the decoder by itself, with "Decode VIN online" on and off. */
public class VehicleManagerOnlineDecodingTest {

    private static final String CAR_A = "TESTTESTTESTTESTA"; // made up, not real vehicles
    private static final String CAR_B = "TESTTESTTESTTESTB";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final VehicleManager vm = VehicleManager.getInstance();
    private final List<String> errors = new ArrayList<>();
    private final List<String> changes = new ArrayList<>();
    private int started;
    private final VehicleManager.VehicleChangeListener listener =
            new VehicleManager.SimpleVehicleChangeListener() {
                @Override
                public void onVINChanged(String vin) {
                    changes.add(vin);
                }

                @Override
                public void onDecodingStarted() {
                    started++;
                }

                @Override
                public void onDecodingError(String error) {
                    errors.add(error);
                }
            };
    private FakeVinWeb web;

    @Before
    public void setUp() throws Exception {
        web = new FakeVinWeb(folder.newFile());
        vm.clearVehicle();
        vm.setDecoder(web.newDecoder());
        vm.addListener(listener);
    }

    @After
    public void tearDown() {
        vm.removeListener(listener);
        vm.setDecoder(null);
        vm.clearVehicle();
        vm.onAdapterState(ConnectionState.NONE);
        vm.setECUConnectionState(VehicleStatus.NONE);
    }

    /** What the manager does when the phone alone could not decode {@code vin}. */
    public static void failWithTheSwitchOff(VehicleManager manager, String vin) {
        manager.setVIN(vin);
        manager.handleDecodingError(vin, OnlineVinDecoding.OFF_MESSAGE);
    }

    private void connectTo(String vin) throws InterruptedException {
        vm.onAdapterState(ConnectionState.CONNECTING);
        vm.onAdapterState(ConnectionState.CONNECTED);
        vm.setVIN(vin);
        web.awaitDecode();
    }

    /** Six decodes: a connection, a new one, another car, a retry after a failure, a refresh, a start after an update. */
    private void everyWay() throws InterruptedException {
        connectTo(CAR_A);
        connectTo(CAR_A);

        vm.setVIN(CAR_B); // on the same connection
        web.awaitDecode();

        vm.handleDecodingError(CAR_B, "no answer");
        connectTo(CAR_B);

        vm.clearVINCache();
        vm.setVIN(CAR_B);
        web.awaitDecode();

        vm.reloadVinDatabase();
        vm.setDecoder(web.newDecoder());
        connectTo(CAR_A);
    }

    @Test
    public void offNoWaySendsAVin() throws Exception {
        web.turn(false);
        everyWay();
        assertEquals(Collections.emptyList(), web.requests);
    }

    @Test
    public void onEveryWayAsksNhtsaAsBefore() throws Exception {
        everyWay();
        assertEquals(Arrays.asList(CAR_A, CAR_A, CAR_B, CAR_B, CAR_B, CAR_A), web.requests);
    }

    @Test
    public void theScreensAreToldThatOnlineDecodingIsOff() throws Exception {
        web.turn(false);
        connectTo(CAR_A);
        vm.handleDecodingError(CAR_A, OnlineVinDecoding.OFF_MESSAGE);
        assertTrue(vm.isMissingOnlineDecoding());
        assertEquals(Collections.singletonList(OnlineVinDecoding.OFF_MESSAGE), errors);

        vm.onAdapterState(ConnectionState.CONNECTING);
        assertFalse(vm.isMissingOnlineDecoding());
    }

    /** obd-foih: for example when the VIN database was not ready in time. */
    @Test
    public void theSameVinIsDecodedAgainOnlyAfterItsDecodeFailed() throws Exception {
        connectTo(CAR_A);
        vm.setVIN(CAR_A);
        assertEquals("while it is being decoded", 1, started);

        vm.handleDecodingError(CAR_A, "the VIN database is not ready yet");
        vm.setVIN(CAR_A);
        web.awaitDecode();
        assertEquals(2, started);
        assertEquals("still the same car", Collections.singletonList(CAR_A), changes);

        vm.handleDecodedVehicle(CAR_A, new VehicleData());
        vm.setVIN(CAR_A);
        assertEquals("once it is decoded", 2, started);
    }

    @Test
    public void anyOtherFailureReadsAsBefore() throws Exception {
        connectTo(CAR_A);
        vm.handleDecodingError(CAR_A, "7 - Not registered");
        assertFalse(vm.isMissingOnlineDecoding());
        assertEquals(Collections.singletonList("Unable to decode VIN: 7 - Not registered"), errors);
    }
}
