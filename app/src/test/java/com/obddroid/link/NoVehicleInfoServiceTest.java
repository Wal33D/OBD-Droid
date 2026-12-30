package com.obddroid.link;

import static com.obddroid.link.TestSupport.assertNumber;
import static com.obddroid.link.TestSupport.connectedCan;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.OldCarAdapter.Mode9;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.transport.ScriptedTransport.Reply;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Spec section 8: a car without Service 09 works like any other (obd-ymbi). */
public class NoVehicleInfoServiceTest {

    private static ObdClient client(OldCarAdapter car) {
        return new ObdClient(car, car.clock(), LinkOptions.defaults(), TestSupport.table(), LinkLogger.NONE);
    }

    /**
     * Connects, asks for the vehicle information as the app does, and uses the car in between.
     *
     * @param asked the Service 09 requests the adapter may see, none if they do not matter
     */
    private static void assertWorksWithoutAVin(Mode9 mode9, String... asked) {
        for (char protocol : new char[] {'3', '4', '5'}) {
            for (long delay : new long[] {100, 300}) {
                String at = mode9 + ", protocol " + protocol + ", " + delay + " ms";
                OldCarAdapter car = new OldCarAdapter(protocol, mode9, delay);
                ObdClient client = client(car);

                InitResult connected = client.initialize();
                assertTrue(at + ": " + connected.error(), connected.vehicleConnected());

                for (int i = 0; i < 3; i++) {
                    assertFalse(at, client.readVehicleInfo(VehicleInfo.VIN, true).isOk());
                    assertFalse(at, client.discoverSupported(0x09).isOk());
                }
                for (int i = 0; i < 3; i++) {
                    assertNumber("1726.00", client.readCurrent(0x0C).value().get(0));
                    ObdResult<List<Dtc>> codes = client.readDtcs(Dtc.Kind.STORED);
                    assertTrue(at + ": " + codes.error(), codes.isOk());
                    assertEquals(at, 1, codes.value().size());
                    assertFalse(at, client.readVehicleInfo(VehicleInfo.VIN, true).isOk());
                }
                assertEquals(at, LinkState.VEHICLE_CONNECTED, client.state());
                if (asked.length > 0) {
                    assertEquals(at, Arrays.asList(asked), car.service09Requests());
                }
            }
        }
    }

    @Test
    public void noData() {
        assertWorksWithoutAVin(Mode9.NO_DATA);
    }

    @Test
    public void questionMark() {
        assertWorksWithoutAVin(Mode9.QUESTION_MARK, "0902", "0900");
    }

    @Test
    public void serviceNotSupported() {
        assertWorksWithoutAVin(Mode9.REFUSED, "0902");
    }

    @Test
    public void noReplyAtAll() {
        assertWorksWithoutAVin(Mode9.SILENT, "0902");
    }

    /** Five messages 300 ms apart take longer than an ordinary request may. */
    @Test
    public void aSlowCarsVinIsReadWithOneRequest() {
        OldCarAdapter car = new OldCarAdapter('3', Mode9.VIN, 300);
        InitResult connected = client(car).initialize();
        assertEquals("1HGBH41JXMN109186", connected.vin().get(0).text());
        assertEquals(Collections.singletonList("0902"), car.service09Requests());
    }

    /** It may be the ignition, so the VIN is asked for again. */
    @Test
    public void noDataIsNotKept() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient client = connectedCan(t);
        t.expect("0902", "NO DATA\r\r>").expect("0902", "NO DATA\r\r>");
        client.readVehicleInfo(VehicleInfo.VIN);
        client.readVehicleInfo(VehicleInfo.VIN);
        assertEquals(0, t.remainingExpectations());
    }

    /** One selected ECU speaks for itself only. */
    @Test
    public void aRefusalOfOneSelectedEcuIsNotKept() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient client = connectedCan(t);
        t.on("ATSH7E1", "OK\r\r>").on("ATCRA7E9", "OK\r\r>").on("0902", "7F 09 11\r\r>");
        assertTrue(client.selectEcu(0x7E9).isOk());
        client.readVehicleInfo(VehicleInfo.VIN);
        int before = t.sent().size();
        client.readVehicleInfo(VehicleInfo.VIN);
        assertEquals("0902", t.sent().get(before));
    }

    /** When nothing answered before it either, the link itself is in doubt and is given up as usual. */
    @Test
    public void aDeadLinkIsStillLostDuringVehicleInfoRequests() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient client = connectedCan(t);
        for (int i = 0; i < 6; i++) {
            t.expect(i < 2 ? "010C" : "0902", Reply.silence());
        }
        assertEquals(ObdError.TIMEOUT, client.readCurrent(0x0C).error());
        assertEquals(ObdError.TIMEOUT, client.readVehicleInfo(VehicleInfo.VIN).error());
        assertEquals(ObdError.LINK_LOST, client.readVehicleInfo(VehicleInfo.VIN).error());
        assertEquals(LinkState.LINK_LOST, client.state());
        assertEquals(0, t.remainingExpectations());
    }
}
