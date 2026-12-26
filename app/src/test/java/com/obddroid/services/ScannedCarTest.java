package com.obddroid.services;

import static com.obddroid.services.FakeDtcLink.NONE;
import static com.obddroid.services.FakeDtcLink.STORED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import com.obddroid.connection.ObdLink;
import com.obddroid.services.ScannedCar.Connected;
import com.obddroid.utils.VehicleData;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Date;
import java.util.concurrent.TimeUnit;

/** obd-89wd: a fault code scan keeps the car it read. The VINs are invented. */
public class ScannedCarTest {

    private static final String CAR_A = "TESTVINCARA000001";
    private static final String CAR_B = "TESTVINCARB000002";

    private final VehicleManager vm = VehicleManager.getInstance();

    @Before
    public void setUp() {
        vm.clearVehicle();
    }

    @After
    public void tearDown() {
        vm.clearVehicle();
    }

    @Test
    public void aScanKeepsTheCarAndTheTimeItStartedWith() throws Exception {
        connect(CAR_A, "Test A");
        Date before = new Date();
        FaultCodeScan scan = scan(() -> connect(CAR_B, "Test B"));
        Date after = new Date();
        connect(CAR_B, "Test B");

        assertEquals(CAR_A, scan.car().vin());
        assertEquals("Test A", scan.car().name());
        assertFalse(scan.car().readAt().before(before));
        assertFalse(scan.car().readAt().after(after));
    }

    @Test
    public void aVinReadDuringTheScanIsUsed() throws Exception {
        FaultCodeScan scan = scan(() -> connect(CAR_A, "Test A"));
        assertEquals(CAR_A, scan.car().vin());
        assertEquals("Test A", scan.car().name());
    }

    @Test
    public void aCarWithoutAVinStaysUnknown() throws Exception {
        FaultCodeScan scan = scan(() -> { });
        connect(CAR_B, "Test B");
        assertNull(scan.car().vin());
        assertNull(scan.car().namedBy(ScannedCar.connectedNow()).name());
    }

    @Test
    public void onlyTheSameCarGivesANameDecodedLater() {
        ScannedCar car = new ScannedCar(CAR_A, null, new Date(1000));
        assertNull(car.namedBy(new ScannedCar(CAR_B, "Test B", new Date(2000))).name());

        ScannedCar named = car.namedBy(new ScannedCar(CAR_A, "Test A", new Date(2000)));
        assertEquals("Test A", named.name());
        assertEquals(new Date(1000), named.readAt());
    }

    @Test
    public void theVinTellsWhetherItIsTheSameCar() {
        ScannedCar scanned = car(CAR_A, "c1");
        assertEquals(Connected.THIS_CAR, scanned.connected(true, car(CAR_A, "c1")));
        assertEquals(Connected.THIS_CAR, scanned.connected(true, car(CAR_A, "c2")));
        assertEquals(Connected.OTHER_CAR, scanned.connected(true, car(CAR_B, "c2")));
        // The adapter was moved without the app losing its connection to it
        assertEquals(Connected.OTHER_CAR, scanned.connected(true, car(CAR_B, "c1")));
    }

    @Test
    public void withoutAVinOnlyTheSameConnectionIsTheSameCar() {
        assertEquals(Connected.THIS_CAR, car(null, "c1").connected(true, car(null, "c1")));
        assertEquals(Connected.THIS_CAR, car(null, "c1").connected(true, car(CAR_A, "c1")));
        assertEquals(Connected.OTHER_CAR, car(null, "c1").connected(true, car(null, "c2")));
        assertEquals(Connected.OTHER_CAR, car(null, "c1").connected(true, car(CAR_B, "c2")));
        assertEquals(Connected.OTHER_CAR, car(CAR_A, "c1").connected(true, car(null, "c2")));
        assertEquals(Connected.OTHER_CAR, car(null, null).connected(true, car(null, null)));
    }

    @Test
    public void withoutAVehicleNoCarIsConnected() {
        assertEquals(Connected.NONE, car(CAR_A, "c1").connected(false, car(CAR_A, null)));
        assertEquals(Connected.NONE, car(null, "c1").connected(false, car(null, null)));
    }

    @Test
    public void theVinOfAnotherConnectionIsNotTakenAtTheEndOfAScan() {
        assertNull(car(null, "c1").atEnd(car(CAR_B, "c2")).vin());

        ScannedCar sameConnection = car(null, "c1").atEnd(car(CAR_A, "c1"));
        assertEquals(CAR_A, sameConnection.vin());
        assertEquals(Connected.THIS_CAR, sameConnection.connected(true, car(null, "c1")));
    }

    private static ScannedCar car(String vin, String connectionId) {
        return new ScannedCar(vin, null, new Date(1000), connectionId);
    }

    private void connect(String vin, String model) {
        vm.setVIN(vin);
        VehicleData data = new VehicleData();
        data.model = model;
        vm.handleDecodedVehicle(vin, data);
    }

    /** A scan during which something else happens, after its start and before its first answer. */
    private static FaultCodeScan scan(Runnable meanwhile) throws Exception {
        ObdLink link = new FakeDtcLink().lists(STORED, NONE, NONE).link();
        boolean[] done = new boolean[1];
        return new FaultCodeService(() -> true, () -> {
            if (!done[0]) {
                done[0] = true;
                meanwhile.run();
            }
            return link;
        }).scanAllCodes().get(10, TimeUnit.SECONDS);
    }
}
