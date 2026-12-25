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
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.StageResult;
import com.obddroid.services.FakeDtcLink;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;

/** obd-qu5: the scan report never says "none" about something the scan could not read. */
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

    @Test
    public void monitorRequestsAreSentAgainAfterAReset() throws Exception {
        link.on("readCurrent", error(ObdError.ADAPTER_RESET), ObdResult.ok(Collections.emptyList()))
            .on("allMonitorTests", error(ObdError.ADAPTER_RESET), ObdResult.ok(new ArrayList<>()));

        assertTrue(new MonitorTestStage().execute(context()).isSuccess());
        assertEquals(4, link.sent.size());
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
