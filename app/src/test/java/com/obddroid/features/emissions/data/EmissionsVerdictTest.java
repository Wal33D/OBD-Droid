package com.obddroid.features.emissions.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import org.json.JSONArray;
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

    /** The cards show the state; nothing in it may claim a readiness that was not read. */
    @Test
    public void countersOnlyLeaveEveryCardUnknown() {
        EmissionsDataManager data = new EmissionsDataManager();
        data.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());
        for (MonitorData monitor : data.getMonitorDataMap().values()) {
            assertEquals(monitor.name, MonitorData.State.UNKNOWN, monitor.getState());
        }

        data.setReadiness(Collections.singletonList(MonitorStatus.decode(ONE_INCOMPLETE, false)));
        assertEquals(MonitorData.State.READY, data.getMonitor("MISFIRE").getState());
        assertEquals(MonitorData.State.NOT_READY, data.getMonitor("CATALYST").getState());
        assertEquals(MonitorData.State.NOT_EQUIPPED, data.getMonitor("EVAP").getState());

        data.setReadiness(Collections.emptyList());
        assertEquals(MonitorData.State.UNKNOWN, data.getMonitor("CATALYST").getState());
        assertEquals(MonitorData.State.UNKNOWN, data.getMonitor("EVAP").getState());
    }

    @Test
    public void countersOnlyLeaveTheCsvRowsAndCountsUnknown() {
        EmissionsDataManager data = new EmissionsDataManager();
        data.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());

        String csv = EmissionsReportGenerator.generateCSV(data);
        assertTrue(csv, csv.contains("\nAvailable Monitors,Unknown\nReady Monitors,Unknown\n"
            + "Monitors Needing Drive Cycle,Unknown\n"));
        // Counts show that the catalyst monitor is there; without any, EGR may be there or not.
        assertTrue(csv, csv.contains("\"Misfire Detection\",Yes,Unknown,100,100,"));
        assertTrue(csv, csv.contains("\"Catalyst Efficiency\",Yes,Unknown,15,100,"));
        assertTrue(csv, csv.contains("\"EGR System\",Unknown,Unknown,0,0,,\n"));

        data.setReadiness(Collections.singletonList(MonitorStatus.decode(ONE_INCOMPLETE, false)));
        csv = EmissionsReportGenerator.generateCSV(data);
        assertTrue(csv, csv.contains("\nAvailable Monitors,4\nReady Monitors,3\nMonitors Needing Drive Cycle,1\n"));
        assertTrue(csv, csv.contains("\"Misfire Detection\",Yes,Yes,"));
        assertTrue(csv, csv.contains("\"Catalyst Efficiency\",Yes,No,"));
        assertTrue(csv, csv.contains("\"EGR System\",No,No,"));
    }

    @Test
    public void countersOnlyLeaveTheJsonRowsAndCountsNull() throws JSONException {
        EmissionsDataManager data = new EmissionsDataManager();
        data.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());

        JSONObject root = EmissionsReportGenerator.generateJSON(data);
        JSONObject summary = root.getJSONObject("summary");
        for (String key : new String[]{"available_monitors", "ready_monitors", "not_ready_monitors"}) {
            assertTrue(key, summary.has(key) && summary.isNull(key));
        }
        JSONArray monitors = root.getJSONArray("monitors");
        assertEquals(9, monitors.length());
        for (int i = 0; i < monitors.length(); i++) {
            JSONObject monitor = monitors.getJSONObject(i);
            assertTrue(monitor.toString(), monitor.has("ready") && monitor.isNull("ready"));
            if (monitor.optInt("conditions") > 0) {
                assertTrue(monitor.toString(), monitor.getBoolean("available"));
            } else {
                assertTrue(monitor.toString(), monitor.has("available") && monitor.isNull("available"));
            }
        }

        data.setReadiness(Collections.singletonList(MonitorStatus.decode(ONE_INCOMPLETE, false)));
        root = EmissionsReportGenerator.generateJSON(data);
        summary = root.getJSONObject("summary");
        assertEquals(4, summary.getInt("available_monitors"));
        assertEquals(3, summary.getInt("ready_monitors"));
        assertEquals(1, summary.getInt("not_ready_monitors"));
        assertTrue(root.getJSONArray("monitors").getJSONObject(0).getBoolean("ready"));
        assertFalse(root.getJSONArray("monitors").getJSONObject(3).getBoolean("ready"));
    }

    private static JSONObject jsonRow(EmissionsDataManager data, String name) throws JSONException {
        JSONArray monitors = EmissionsReportGenerator.generateJSON(data).getJSONArray("monitors");
        for (int i = 0; i < monitors.length(); i++) {
            if (name.equals(monitors.getJSONObject(i).getString("name"))) {
                return monitors.getJSONObject(i);
            }
        }
        throw new AssertionError("no row " + name);
    }

    private static void assertNull(JSONObject row, String... keys) {
        for (String key : keys) {
            assertTrue(key + " in " + row, row.has(key) && row.isNull(key));
        }
    }

    /** obd-x5mv */
    @Test
    public void withoutCountersTheReportsHaveNoCountsAndNoPercentage() throws JSONException {
        EmissionsDataManager data = car(COMPLETE);

        String csv = EmissionsReportGenerator.generateCSV(data);
        assertFalse(csv, csv.contains("0%"));
        assertTrue(csv, csv.contains("\"Catalyst Efficiency\",Yes,Yes,,,,\n"));
        for (MonitorData monitor : data.getMonitorDataMap().values()) {
            assertNull(jsonRow(data, monitor.name), "completions", "conditions", "completion_percentage");
        }
    }

    @Test
    public void aCounterReadAsZeroStaysZeroInTheReports() throws JSONException {
        EmissionsDataManager data = car(COMPLETE);
        // Catalyst 0 of 600; secondary air 0 of 0; EVAP is not in this answer.
        data.setIumprCounters(VehicleInfo.IPT_SPARK, new int[]{0, 900, 0, 600, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        String air = data.getMonitor("AIR").name;
        String evap = data.getMonitor("EVAP").name;
        String heater = data.getMonitor("O2HEATER").name;

        String csv = EmissionsReportGenerator.generateCSV(data);
        assertTrue(csv, csv.contains("\"Misfire Detection\",Yes,Yes,0,0,,\n"));
        assertTrue(csv, csv.contains("\"Catalyst Efficiency\",Yes,Yes,0,600,0%,\n"));
        assertTrue(csv, csv.contains("\"" + air + "\",No,No,0,0,,\n"));
        assertTrue(csv, csv.contains("\"" + evap + "\",No,No,,,,\n"));
        assertTrue(csv, csv.contains("\"" + heater + "\",No,No,,,,\n"));

        JSONObject catalyst = jsonRow(data, "Catalyst Efficiency");
        assertEquals(0, catalyst.getInt("completions"));
        assertEquals(600, catalyst.getInt("conditions"));
        assertEquals("0%", catalyst.getString("completion_percentage"));
        assertEquals(0, jsonRow(data, air).getInt("conditions"));
        assertNull(jsonRow(data, air), "completion_percentage");
        assertNull(jsonRow(data, heater), "completions", "conditions", "completion_percentage");

        // The counters of an earlier read do not stay behind.
        data.reset();
        assertNull(jsonRow(data, "Catalyst Efficiency"), "completions", "conditions");
    }

    @Test
    public void countersOnlyCountNoMonitorAsReadyOrNotReady() {
        EmissionsDataManager data = new EmissionsDataManager();
        data.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());

        EmissionsCalculator.ReadinessStatus status = EmissionsCalculator.calculateReadiness(data);
        assertFalse(status.countsKnown);
        assertEquals(0, status.readyCount);
        assertEquals(0, status.notReadyCount);
        assertEquals(0, data.getSummary().readyCount);
        assertEquals(0, data.getSummary().notReadyCount);
    }
}
