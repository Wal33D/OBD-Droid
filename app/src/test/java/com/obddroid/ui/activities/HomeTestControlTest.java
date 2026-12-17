package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ObdLink;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.elm.EcuMessage;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** UI-MAIN-07 (Test Control) and UI-MAIN-08 (negative responses while listing its tests). */
public class HomeTestControlTest {

    private final List<String> calls = new ArrayList<>();
    private ObdLink.Callback<ObdResult<List<ControlTestId>>> pending;
    private List<HomeTestControl.Row> shownRows;
    private HomeTestControl view;

    private final HomeTestControl.Screen screen = new HomeTestControl.Screen() {
        @Override public void showGrid() { calls.add("grid"); }
        @Override public void showTestList() { calls.add("list"); }
        @Override public void showRows(List<HomeTestControl.Row> rows) {
            calls.add("rows " + rows.size());
            shownRows = rows;
        }
        @Override public void showNoTests() { calls.add("none"); }
        @Override public void warnEcuNotReady() { calls.add("notReady"); }
        @Override public void runCleanup(Runnable done) {
            calls.add("cleanup");
            done.run();
        }
    };

    private final HomeResponses.Screen responses = new HomeResponses.Screen() {
        @Override public void vinUnavailable() { calls.add("vin"); }
        @Override public void testControlUnsupported() { calls.add("unsupported"); }
        @Override public void showRefusal(int nrc) { calls.add("refused " + nrc); }
        @Override public void showError(ObdError error) { calls.add("error " + error); }
    };

    @Before
    public void setUp() {
        view = new HomeTestControl(screen, callback -> {
            calls.add("request");
            pending = callback;
        }, responses);
    }

    @Test
    public void startsOnlyWhenTheVehicleAnswers() {
        for (VehicleStatus status : new VehicleStatus[]{VehicleStatus.NONE, VehicleStatus.ADAPTER_READY,
                VehicleStatus.SEARCHING, VehicleStatus.NO_DATA, VehicleStatus.DISCONNECTED}) {
            assertFalse(status.name(), view.open(status, false));
        }
        assertEquals(Collections.nCopies(5, "notReady"), calls);
        assertFalse(view.isOpen());
    }

    @Test
    public void startsWhenAllowedOrInDemo() {
        assertTrue(view.open(VehicleStatus.ECU_SELECTED, false));
        assertEquals(Arrays.asList("list", "request"), calls);
        view.leave();

        HomeTestControl demo = new HomeTestControl(screen, callback -> calls.add("demo request"), responses);
        assertTrue(demo.open(VehicleStatus.NONE, true));
    }

    @Test
    public void listsTheTestsWithoutARunAction() {
        view.open(VehicleStatus.CONNECTED, false);
        pending.onResult(ObdResult.ok(Arrays.asList(
                new ControlTestId(0x7E8, 0x01, "EVAP system leak test"),
                new ControlTestId(EcuMessage.UNKNOWN_ECU, 0x05, "TID 05"))));

        assertEquals(2, shownRows.size());
        assertEquals("EVAP system leak test", shownRows.get(0).description);
        assertTrue(shownRows.get(0).hasEcu());
        assertEquals(0x7E8, shownRows.get(0).ecu);
        assertFalse(shownRows.get(1).hasEcu());
        for (HomeTestControl.Row row : shownRows) {
            assertFalse(row.runVisible);
        }
    }

    @Test
    public void anEmptyListSaysSo() {
        view.open(VehicleStatus.CONNECTED, false);
        pending.onResult(ObdResult.ok(Collections.<ControlTestId>emptyList()));
        assertEquals(Arrays.asList("list", "request", "none"), calls);
    }

    @Test
    public void leavingRunsTheCleanupAndReturnsToTheGrid() {
        view.open(VehicleStatus.CONNECTED, false);
        calls.clear();
        assertTrue(view.leave());
        assertEquals(Arrays.asList("cleanup", "grid"), calls);
        assertFalse(view.isOpen());
        assertFalse(view.leave());
    }

    @Test
    public void aLateAnswerAfterLeavingIsIgnored() {
        view.open(VehicleStatus.CONNECTED, false);
        view.leave();
        calls.clear();
        pending.onResult(ObdResult.ok(Collections.singletonList(new ControlTestId(0x7E8, 1, "x"))));
        assertTrue(calls.isEmpty());
    }

    @Test
    public void unsupportedServiceSaysSoAndGoesBack() {
        view.open(VehicleStatus.CONNECTED, false);
        calls.clear();
        pending.onResult(ObdResult.failure(ObdError.NEGATIVE_RESPONSE,
                MainConnectionState.NRC_NOT_SUPPORTED, null));
        assertEquals(Arrays.asList("unsupported", "cleanup", "grid"), calls);
        assertFalse(view.isOpen());
    }

    @Test
    public void otherRefusalsAndErrorsStayInTheView() {
        view.open(VehicleStatus.CONNECTED, false);
        calls.clear();
        pending.onResult(ObdResult.failure(ObdError.NEGATIVE_RESPONSE, 0x22, null));
        assertEquals(Arrays.asList("refused 34", "none"), calls);

        view.leave();
        view.open(VehicleStatus.CONNECTED, false);
        calls.clear();
        pending.onResult(ObdResult.failure(ObdError.TIMEOUT));
        assertEquals(Arrays.asList("error TIMEOUT", "none"), calls);
        assertTrue(view.isOpen());
    }
}
