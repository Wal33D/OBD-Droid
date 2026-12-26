package com.obddroid.features.emissions.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import org.json.JSONException;
import org.junit.Test;

import java.util.Collections;

/** The data belongs to one car and carries the time it was read. VINs are invented. */
public class EmissionsCarChangeTest {

    private static final String CAR_A = "TESTVIN000000000A";
    private static final String CAR_B = "TESTVIN000000000B";

    private long clock = 1_000_000L;

    private final EmissionsDataManager data = new EmissionsDataManager() {
        @Override
        long now() {
            return clock;
        }
    };

    private void readReadiness() {
        data.setReadiness(Collections.singletonList(
            MonitorStatus.decode(new int[]{0x00, 0x07, 0x01, 0x00}, false)));
    }

    private void readCarA() {
        readReadiness();
        data.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());
    }

    @Test
    public void anotherCarDropsTheDataOfTheFirst() {
        data.setVehicle(CAR_A);
        readCarA();

        assertTrue(data.setVehicle(CAR_B));

        assertFalse(data.hasReadiness());
        assertFalse(data.hasIumpr());
        assertEquals(0, data.getReadAt());

        // Car B has readiness but no counters
        readReadiness();
        assertTrue(data.applyIumprResult(ObdResult.failure(ObdError.NO_DATA)));
        assertFalse(data.hasIumpr());
        assertEquals(0, data.getMonitor("CATALYST").conditions);
    }

    @Test
    public void theVinOfTheSameCarKeepsItsData() {
        readCarA(); // read before the VIN was known
        assertFalse(data.setVehicle(CAR_A));
        assertFalse(data.setVehicle(CAR_A));
        assertFalse(data.setVehicle(null));
        assertTrue(data.hasReadiness());
        assertTrue(data.hasIumpr());
    }

    @Test
    public void aResetForgetsTheCarToo() {
        data.setVehicle(CAR_A);
        readCarA();
        data.reset();
        readReadiness(); // the next car, before its VIN
        assertFalse(data.setVehicle(CAR_B));
        assertTrue(data.hasReadiness());
    }

    @Test
    public void countersGoWhenTheVehicleHasNoneAndStayWhenTheReadFailed() {
        for (ObdError error : new ObdError[]{ObdError.NO_DATA, ObdError.NEGATIVE_RESPONSE, ObdError.NOT_SUPPORTED}) {
            readCarA();
            assertTrue(data.applyIumprResult(ObdResult.failure(error)));
            assertFalse(error.toString(), data.hasIumpr());
        }
        for (ObdError error : new ObdError[]{ObdError.LINK_LOST, ObdError.TIMEOUT, ObdError.BUS_ERROR}) {
            readCarA();
            assertFalse(data.applyIumprResult(ObdResult.failure(error)));
            assertTrue(error.toString(), data.hasIumpr());
        }
    }

    @Test
    public void theTimeMovesOnlyWhenAnAnswerArrives() throws JSONException {
        assertEquals(0, data.getReadAt());
        assertEquals("", EmissionsReportGenerator.generateJSON(data).getString("data_read_at"));
        readCarA();
        String readAt = EmissionsReportGenerator.formatReadAt(data);

        clock += 3_600_000L; // not connected for an hour: only failed reads
        data.applyIumprResult(ObdResult.failure(ObdError.LINK_LOST));
        assertEquals(1_000_000L, data.getReadAt());
        assertEquals(readAt, EmissionsReportGenerator.generateJSON(data).getString("data_read_at"));
        assertTrue(EmissionsReportGenerator.generateCSV(data).contains("\nData Read," + readAt + "\n"));

        readReadiness();
        assertEquals(clock, data.getReadAt());
    }
}
