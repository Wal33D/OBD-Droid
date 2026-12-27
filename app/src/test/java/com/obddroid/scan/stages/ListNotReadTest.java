package com.obddroid.scan.stages;

import static com.obddroid.services.FakeDtcLink.NONE;
import static com.obddroid.services.FakeDtcLink.STORED;
import static com.obddroid.services.FakeDtcLink.error;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.StageResult;
import com.obddroid.services.FakeDtcLink;
import com.obddroid.services.ScriptedVehicle;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;

/**
 * obd-qu5: the scan report never says "none" about something the scan could not read, nor about
 * something only some control units gave in full (obd-2dwj).
 */
public class ListNotReadTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final FakeDtcLink link = new FakeDtcLink();

    @Test
    public void noCodesInAnyList() throws Exception {
        ScanContext context = context();
        StageResult result = faultCodes(context, NONE, NONE, error(ObdError.NOT_SUPPORTED));

        assertEquals("No fault codes found", result.getMessage());
        assertFalse(result.getData().has("notRead"));
        assertEquals(Boolean.FALSE, context.getSharedData("hasDtcs", Boolean.class));
        assertEquals("No pending (Mode 07) codes detected", new PendingDtcStage().execute(context).getMessage());
        assertTrue(new PermanentDtcStage().execute(context).isSuccess());
        assertEquals(StageResult.Status.SKIPPED, new FreezeFrameStage().execute(context).getStatus());
    }

    @Test
    public void aFailedPendingListIsNamedBesideTheStoredCodes() throws Exception {
        ScanContext context = context();
        StageResult result = faultCodes(context, STORED, error(ObdError.BUS_ERROR), NONE);

        assertTrue(result.isSuccess());
        assertEquals("Found 1 fault code(s): 1 confirmed, pending not read (BUS_ERROR), 0 permanent",
            result.getMessage());
        assertEquals("pending not read (BUS_ERROR)", result.getData().getString("notRead"));
        assertTrue(result.getData().isNull("pendingCount"));
        assertEquals(1, result.getData().getInt("confirmedCount"));

        StageResult pending = new PendingDtcStage().execute(context);
        assertEquals(StageResult.Status.FAILED, pending.getStatus());
        assertEquals("Failed to read pending (Mode 07) codes: BUS_ERROR", pending.getMessage());
        assertTrue(new PermanentDtcStage().execute(context).isSuccess());
    }

    @Test
    public void noCodeButAFailedListIsNotNoFaultCodesAndTheFreezeFrameIsStillRead() throws Exception {
        ScanContext context = context();
        StageResult result = faultCodes(context, NONE, error(ObdError.BUS_ERROR), NONE);

        assertEquals("Fault codes not fully read; pending not read (BUS_ERROR)", result.getMessage());
        assertNull(context.getSharedData("hasDtcs", Boolean.class));
        link.on("freezeFrame", error(ObdError.NO_DATA));
        assertEquals("No freeze frame snapshots returned", new FreezeFrameStage().execute(context).getMessage());
    }

    @Test
    public void aFailedPermanentListIsNamed() throws Exception {
        ScanContext context = context();

        assertEquals("No fault codes found; permanent not read (BUS_ERROR)",
            faultCodes(context, NONE, NONE, error(ObdError.BUS_ERROR)).getMessage());
        assertEquals(StageResult.Status.FAILED, new PermanentDtcStage().execute(context).getStatus());
    }

    @Test
    public void afterAFailedFaultCodeScanTheListStagesFailToo() throws Exception {
        ScanContext context = context();

        assertEquals(StageResult.Status.FAILED,
            faultCodes(context, error(ObdError.NO_VEHICLE_BUS), NONE, NONE).getStatus());
        assertEquals(StageResult.Status.FAILED, new PendingDtcStage().execute(context).getStatus());
        assertEquals(StageResult.Status.FAILED, new PermanentDtcStage().execute(context).getStatus());
    }

    @Test
    public void aFreezeFrameThatCannotBeReadFailsTheStage() throws Exception {
        link.on("freezeFrame", error(ObdError.BUS_ERROR));

        StageResult result = new FreezeFrameStage().execute(context());

        assertEquals(StageResult.Status.FAILED, result.getStatus());
        assertEquals("Failed to read freeze frames: frame 0 not read (BUS_ERROR)", result.getMessage());
    }

    /** obd-mk5z: the frames that were read are in the freeze frame stage, with the code of each. */
    @Test
    public void theCodeListsDoNotSayWhetherThereIsAFreezeFrame() throws Exception {
        ScanContext context = context();
        StageResult all = faultCodes(context, STORED, FakeDtcLink.PENDING, NONE);
        StageResult pending = new PendingDtcStage().execute(context);

        assertEquals(2, all.getData().getJSONArray("codes").length());
        assertFalse(all.getData().getJSONArray("codes").getJSONObject(0).has("hasFreeze"));
        assertEquals(1, pending.getData().getJSONArray("codes").length());
        assertFalse(pending.getData().getJSONArray("codes").getJSONObject(0).has("hasFreeze"));
    }

    @Test
    public void aFreezeFrameRequestIsSentAgainAfterAReset() throws Exception {
        link.on("freezeFrame", error(ObdError.ADAPTER_RESET), error(ObdError.NO_DATA));

        assertTrue(new FreezeFrameStage().execute(context()).isSuccess());
        assertEquals(2, link.sent.size());
    }

    @Test
    public void monitorsThatCannotBeReadFailTheStageAndDeclinedOnesDoNot() throws Exception {
        link.on("readCurrent", error(ObdError.BUS_ERROR)).on("allMonitorTests", error(ObdError.NO_DATA));
        StageResult failed = new MonitorTestStage().execute(context());
        assertEquals(StageResult.Status.FAILED, failed.getStatus());
        assertEquals("Failed to read emissions monitors: monitor readiness not read (BUS_ERROR)",
            failed.getMessage());

        link.on("readCurrent", error(ObdError.NO_DATA));
        StageResult declined = new MonitorTestStage().execute(context());
        assertTrue(declined.isSuccess());
        assertEquals("No emissions monitor data available yet", declined.getMessage());
    }

    /** obd-l0i3: the stage does not read the in-use counters, so its JSON text gives no count for them. */
    @Test
    public void theInUseCountsOfAMonitorAreNullAndNotZero() throws Exception {
        link.on("readCurrent", new ScriptedVehicle().on("0101", "41 01 00 07 65 00").client().readCurrent(0x01))
            .on("allMonitorTests", error(ObdError.NO_DATA));

        StageResult result = new MonitorTestStage().execute(context());

        JSONArray monitors = new JSONObject(result.getData().toString()).getJSONArray("monitors");
        assertTrue(result.getData().getInt("readyCount") > 0);
        assertTrue(monitors.length() > 0);
        for (int i = 0; i < monitors.length(); i++) {
            JSONObject monitor = monitors.getJSONObject(i);
            for (String key : new String[] {"completions", "conditions", "completionPercentage", "iumprQuality"}) {
                String at = monitor.getString("name") + " " + key;
                assertTrue(at, monitor.has(key));
                assertTrue(at, monitor.isNull(key));
            }
        }
    }

    @Test
    public void monitorRequestsAreSentAgainAfterAReset() throws Exception {
        link.on("readCurrent", error(ObdError.ADAPTER_RESET), ObdResult.ok(Collections.emptyList()))
            .on("allMonitorTests", error(ObdError.ADAPTER_RESET), ObdResult.ok(new ArrayList<>()));

        assertTrue(new MonitorTestStage().execute(context()).isSuccess());
        assertEquals(4, link.sent.size());
    }

    @Test
    public void aListReadInPartIsNamedAndKeepsItsCodes() throws Exception {
        ScanContext context = context();
        StageResult result = faultCodes(context,
            ScriptedVehicle.dtcs(Dtc.Kind.STORED, "7E8 02 43 00", "7E9 10 0A 43 04 01 33 03 00"),
            ScriptedVehicle.dtcs(Dtc.Kind.PENDING, "7E8 02 47 00", "7E9 10 0A 47 04 01 33 03 00"),
            ScriptedVehicle.dtcs(Dtc.Kind.PERMANENT, "7E8 04 4A 01 04 20", "7E9 10 0A 4A 04 01 33 03 00"));

        String unit = "control unit 7E9: MALFORMED_RESPONSE";
        assertEquals("Found 1 fault code(s): 0 confirmed (partly read, " + unit + "), 0 pending (partly read, "
            + unit + "), 1 permanent (partly read, " + unit + ")", result.getMessage());
        assertFalse(result.getData().has("notRead"));
        assertTrue(result.getData().getString("partlyRead").startsWith("confirmed partly read (" + unit + "), "));
        assertEquals("Pending (Mode 07) codes only partly read: " + unit,
            new PendingDtcStage().execute(context).getMessage());
        assertEquals("Captured 1 permanent DTC(s); partly read (" + unit + ")",
            new PermanentDtcStage().execute(context).getMessage());
    }

    @Test
    public void noCodeInAListReadInPartIsNotNoFaultCodes() throws Exception {
        ScanContext context = context();
        StageResult result = faultCodes(context,
            ScriptedVehicle.dtcs(Dtc.Kind.STORED, "7E8 02 43 00", "7E9 10 0A 43 04 01 33 03 00"), NONE, NONE);

        assertEquals("Fault codes not fully read; confirmed partly read (control unit 7E9: MALFORMED_RESPONSE)",
            result.getMessage());
        assertNull(context.getSharedData("hasDtcs", Boolean.class));
    }

    @Test
    public void aFreezeFrameReadInPartIsNamed() throws Exception {
        // P0301 stored the frame; PID 05 comes from one unit, and a second reply to it is cut off
        ScriptedVehicle vehicle = new ScriptedVehicle().on("020200", "42 02 00 03 01")
            .on("020000", "42 00 00 08 00 00 00").on("020500", "42 05 00 7B", "1: 00 00");
        link.on("freezeFrame", vehicle.client().snapshotFreezeFrame(0));

        assertEquals("Captured 1 freeze frame snapshot(s); "
            + "frame 0 partly read (unidentified control unit: MALFORMED_RESPONSE)",
            new FreezeFrameStage().execute(context()).getMessage());
    }

    @Test
    public void theMonitorTestsThatFailedAreNamedAndTheOthersKept() throws Exception {
        // MIDs 01, 02 and 03: a result, nothing to report, a failed request
        ScriptedVehicle vehicle = new ScriptedVehicle().on("0600", "46 00 E0 00 00 00")
            .on("0601", "7E8 10 0A 46 01 05 10 00 64", "7E8 21 00 00 00 96")
            .on("0602", "NO DATA").on("0603", "BUS ERROR");
        link.on("readCurrent", error(ObdError.NO_DATA))
            .on("allMonitorTests", vehicle.client().readAllMonitorTests(true));

        StageResult result = new MonitorTestStage().execute(context());

        assertEquals(1, result.getData().getInt("monitorTestCount"));
        assertEquals("Mode 06 tests partly read (06 03: BUS_ERROR)", result.getData().getString("notRead"));
        assertTrue(result.getMessage(), result.getMessage().endsWith("Mode 06 tests partly read (06 03: BUS_ERROR)"));
    }

    /** obd-v1he: the vehicle announced MIDs 20 to 40, so NO DATA there means they were not read. */
    @Test
    public void aRangeOfMonitorTestsWithNoDataIsNamed() throws Exception {
        ScriptedVehicle vehicle = new ScriptedVehicle().on("0600", "46 00 80 00 00 01")
            .on("0601", "7E8 10 0A 46 01 05 10 00 64", "7E8 21 00 00 00 96").on("0620", "NO DATA");
        link.on("readCurrent", error(ObdError.NO_DATA))
            .on("allMonitorTests", vehicle.client().readAllMonitorTests(true));

        StageResult result = new MonitorTestStage().execute(context());

        assertEquals(1, result.getData().getInt("monitorTestCount"));
        assertEquals("Mode 06 tests partly read (06 20: NO_DATA)", result.getData().getString("notRead"));
    }

    /** obd-v1he: PIDs 0C and 20 are supported, and the request for the PIDs after 20 fails. */
    @Test
    public void aRangeOfLiveDataPidsThatFailedIsNamedAndTheOthersKept() throws Exception {
        for (String failure : new String[] {"BUS ERROR", "NO DATA"}) {
            liveDataVehicle(new ScriptedVehicle().on("0100", "41 00 00 10 00 01").on("0120", failure));

            StageResult result = new LiveDataStage().execute(context());

            String missing = "supported PIDs partly read (01 20: " + failure.replace(' ', '_') + ")";
            assertTrue(result.isSuccess());
            assertEquals(1, result.getData().getInt("count"));
            assertEquals(missing, result.getData().getString("notRead"));
            assertEquals("Captured 1 live data PID(s); " + missing, result.getMessage());
        }
    }

    @Test
    public void liveDataReadInFullNamesNothing() throws Exception {
        liveDataVehicle(new ScriptedVehicle().on("0100", "41 00 00 10 00 00"));

        StageResult result = new LiveDataStage().execute(context());

        assertEquals("Captured 1 live data PID(s)", result.getMessage());
        assertFalse(result.getData().has("notRead"));
    }

    /** The answers of a vehicle whose only live value is engine speed. */
    private void liveDataVehicle(ScriptedVehicle vehicle) {
        vehicle.on("010C", "41 0C 1A F8");
        link.on("discoverSupported", vehicle.client().discoverSupported(0x01))
            .on("readCurrent", vehicle.client().readCurrent(0x0C));
    }

    private StageResult faultCodes(ScanContext context, ObdResult<?> stored, ObdResult<?> pending,
                                   ObdResult<?> permanent) throws Exception {
        link.lists(stored, pending, permanent);
        return new FaultCodeStage(link.service()).execute(context);
    }

    private ScanContext context() {
        Context context = new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return null;
            }

            @Override
            public File getExternalFilesDir(String type) {
                return folder.getRoot();
            }
        };
        return new ScanContext(context, "scan-test", link.link(), null);
    }
}
