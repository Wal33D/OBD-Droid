package com.obddroid.ui.activities;

import com.obddroid.connection.ObdLink;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.elm.EcuMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The Test Control view of the main screen (docs/ui-spec.md 3.1): the vehicle's on-board tests,
 * OBD service 08, as the link lists them. Listing only: running a test waits for protocol-spec
 * question 6, so no row offers a run action.
 */
final class HomeTestControl {

    /** One listed test. */
    static final class Row {
        /** The test's name from the link, for example its J1979 description or "TID 05". */
        final String description;
        /** The reporting ECU, or {@link EcuMessage#UNKNOWN_ECU}. */
        final int ecu;
        /** Whether the row offers to run the test; false until running is supported. */
        final boolean runVisible;

        Row(String description, int ecu, boolean runVisible) {
            this.description = description;
            this.ecu = ecu;
            this.runVisible = runVisible;
        }

        boolean hasEcu() {
            return ecu != EcuMessage.UNKNOWN_ECU && ecu >= 0;
        }
    }

    /** What the view shows. */
    interface Screen {
        /** Back to the card grid, with the normal title. */
        void showGrid();

        /** Switch to the test list, titled "Test Control", while it loads. */
        void showTestList();

        void showRows(List<Row> rows);

        /** The vehicle listed no tests, or the list could not be read. */
        void showNoTests();

        /** Test Control was picked before the vehicle answered. */
        void warnEcuNotReady();

        /** Run the state cleanup with its progress dialog, then {@code done}. */
        void runCleanup(Runnable done);
    }

    /** Where the list comes from: the link's service 08 listing. */
    interface Source {
        void supportedControlTests(ObdLink.Callback<ObdResult<List<ControlTestId>>> callback);
    }

    private final Screen screen;
    private final Source source;
    private final HomeResponses.Screen responses;
    private boolean open;
    private int request;

    HomeTestControl(Screen screen, Source source, HomeResponses.Screen responses) {
        this.screen = screen;
        this.source = source;
        this.responses = responses;
    }

    boolean isOpen() {
        return open;
    }

    /**
     * Opens the view when the vehicle answers (or the demo runs) and asks for the list.
     *
     * @return true when the view is open
     */
    boolean open(VehicleStatus status, boolean demoRunning) {
        if (open) {
            return true;
        }
        if (!demoRunning && !DashboardCards.testControlAllowed(status)) {
            screen.warnEcuNotReady();
            return false;
        }
        open = true;
        final int id = ++request;
        screen.showTestList();
        source.supportedControlTests(result -> onResult(id, result));
        return true;
    }

    /**
     * Leaves the view: runs the cleanup, then shows the cards again.
     *
     * @return false when the view was not open
     */
    boolean leave() {
        if (!open) {
            return false;
        }
        open = false;
        request++;
        screen.runCleanup(screen::showGrid);
        return true;
    }

    /** The rows for a listing, in the link's order. */
    static List<Row> rows(List<ControlTestId> tests) {
        if (tests == null || tests.isEmpty()) {
            return Collections.emptyList();
        }
        List<Row> rows = new ArrayList<>(tests.size());
        for (ControlTestId test : tests) {
            rows.add(new Row(test.name(), test.ecu(), false));
        }
        return rows;
    }

    private void onResult(int id, ObdResult<List<ControlTestId>> result) {
        if (!open || id != request) {
            return;
        }
        if (result != null && result.isOk()) {
            List<Row> rows = rows(result.value());
            if (rows.isEmpty()) {
                screen.showNoTests();
            } else {
                screen.showRows(rows);
            }
            return;
        }
        MainConnectionState.NrcAction action =
                HomeResponses.handle(result, HomeResponses.SERVICE_TEST_CONTROL, responses);
        if (action == MainConnectionState.NrcAction.TEST_CONTROL_UNSUPPORTED) {
            leave();
        } else {
            screen.showNoTests();
        }
    }
}
