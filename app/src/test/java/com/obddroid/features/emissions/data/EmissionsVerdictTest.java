package com.obddroid.features.emissions.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;

/** The screen's banner and every export show one verdict, and a check engine light decides it. */
public class EmissionsVerdictTest {

    /** Misfire, fuel system, components and catalyst supported and complete. */
    private static final int[] COMPLETE = {0x00, 0x07, 0x01, 0x00};
    /** The same with the check engine light on and three fault codes. */
    private static final int[] COMPLETE_MIL_ON = {0x83, 0x07, 0x01, 0x00};
    /** Catalyst incomplete. */
    private static final int[] ONE_INCOMPLETE = {0x00, 0x07, 0x01, 0x01};
    /** Catalyst and fuel system incomplete. */
    private static final int[] TWO_INCOMPLETE = {0x00, 0x27, 0x01, 0x01};

    private static EmissionsDataManager car(int[] pid01) {
        EmissionsDataManager data = new EmissionsDataManager();
        data.setReadiness(Collections.singletonList(MonitorStatus.decode(pid01, false)));
        return data;
    }

    private static void assertVerdict(EmissionsCalculator.Verdict expected, EmissionsDataManager data)
            throws JSONException {
        EmissionsCalculator.ReadinessStatus screen = EmissionsCalculator.calculateReadiness(data);
        boolean ready = expected == EmissionsCalculator.Verdict.READY;
        assertEquals(expected, screen.verdict);
        assertEquals(ready, screen.isReady);

        JSONObject summary = EmissionsReportGenerator.generateJSON(data).getJSONObject("summary");
        assertEquals(ready, summary.getBoolean("is_ready_for_test"));
        assertEquals(screen.getStatusText(), summary.getString("status"));

        String csv = EmissionsReportGenerator.generateCSV(data);
        assertTrue(csv, csv.contains("\nStatus," + screen.getStatusText() + "\n"));
    }

    @Test
    public void completeMonitorsWithTheLightOnAreNotReady() throws JSONException {
        EmissionsDataManager data = car(COMPLETE_MIL_ON);
        assertVerdict(EmissionsCalculator.Verdict.MIL_ON, data);

        EmissionsCalculator.ReadinessStatus status = EmissionsCalculator.calculateReadiness(data);
        assertEquals("CHECK ENGINE LIGHT ON - WILL NOT PASS", status.getStatusText());
        assertEquals("3 fault code(s) stored • 4 of 4 monitors complete", status.getSubtext());

        JSONObject summary = EmissionsReportGenerator.generateJSON(data).getJSONObject("summary");
        assertTrue(summary.getBoolean("mil_on"));
        assertEquals(3, summary.getInt("emission_dtc_count"));
    }

    @Test
    public void lightOnDecidesEvenWithoutMonitors() throws JSONException {
        assertVerdict(EmissionsCalculator.Verdict.MIL_ON, car(new int[]{0x81, 0x00, 0x00, 0x00}));
    }

    @Test
    public void oneIncompleteMonitorIsReadyOnScreenAndInTheExports() throws JSONException {
        assertVerdict(EmissionsCalculator.Verdict.READY, car(COMPLETE));
        assertVerdict(EmissionsCalculator.Verdict.READY, car(ONE_INCOMPLETE));
        assertVerdict(EmissionsCalculator.Verdict.NOT_READY, car(TWO_INCOMPLETE));
        assertVerdict(EmissionsCalculator.Verdict.NO_DATA, new EmissionsDataManager());
    }

    @Test
    public void readyClaimsReadinessOnly() throws JSONException {
        EmissionsDataManager data = car(COMPLETE);
        assertEquals("4 of 4 monitors complete • Meets the EPA readiness guideline",
            EmissionsCalculator.calculateReadiness(data).getSubtext());
        assertFalse(EmissionsReportGenerator.generateJSON(data).getJSONObject("summary").has("passes_epa_standards"));
    }

    /** INFOTYPE 08 counters, no general conditions counted yet, every fitted monitor completed. */
    private static final int[] COMPLETED_COUNTERS = {0, 200, 10, 50, 5, 50, 20, 40, 0, 0, 0, 0, 0, 0, 3, 30};

    private static void assertLightNotRead(EmissionsDataManager data) throws JSONException {
        EmissionsCalculator.ReadinessStatus screen = EmissionsCalculator.calculateReadiness(data);
        assertFalse(screen.isReady);
        assertEquals("CHECK ENGINE LIGHT NOT READ", screen.getStatusText());
        assertEquals("?", screen.getSymbol());

        JSONObject summary = EmissionsReportGenerator.generateJSON(data).getJSONObject("summary");
        assertFalse(summary.getBoolean("is_ready_for_test"));
        assertEquals("CHECK ENGINE LIGHT NOT READ", summary.getString("status"));
        assertFalse(summary.has("mil_on"));

        String csv = EmissionsReportGenerator.generateCSV(data);
        assertTrue(csv, csv.contains("\nStatus,CHECK ENGINE LIGHT NOT READ\n"));
    }

    @Test
    public void countersWithoutPid01AreNeverReady() throws JSONException {
        EmissionsDataManager data = new EmissionsDataManager();
        data.setIumprCounters(VehicleInfo.IPT_SPARK, COMPLETED_COUNTERS);
        assertLightNotRead(data);

        // An answer to PID 01 decides again.
        data.setReadiness(Collections.singletonList(MonitorStatus.decode(COMPLETE, false)));
        assertVerdict(EmissionsCalculator.Verdict.READY, data);

        // And one without any status takes the verdict away.
        data.setReadiness(Collections.emptyList());
        assertLightNotRead(data);
    }

    @Test
    public void countersWithoutPid01DoNotAskForADriveCycleEither() throws JSONException {
        EmissionsDataManager data = new EmissionsDataManager();
        data.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());
        assertLightNotRead(data);
    }
}
