package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;

import com.obddroid.R;
import com.obddroid.link.LinkLogger;
import com.obddroid.link.LinkOptions;
import com.obddroid.link.LinkState;
import com.obddroid.link.ObdClient;
import com.obddroid.link.OldCarAdapter;
import com.obddroid.link.OldCarAdapter.Mode9;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.activities.ConnectionOverlayController.State;
import com.obddroid.ui.activities.ConnectionOverlayController.Step;
import com.obddroid.ui.activities.ConnectionOverlayController.Timeout;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public class ConnectionOverlayControllerTest {

    /** The overlay view: remembers the visibility it was last given. */
    private static final class OverlayView extends View {
        int visibility = -1;

        OverlayView() {
            super(null);
        }

        @Override
        public void setVisibility(int visibility) {
            this.visibility = visibility;
        }
    }

    /** A screen whose layout holds the overlay view, or no overlay at all. */
    private static final class Screen extends Activity {
        private final View overlay;

        Screen(View overlay) {
            this.overlay = overlay;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends View> T findViewById(int id) {
            return id == R.id.connection_loading_overlay ? (T) overlay : null;
        }
    }

    /** Not a real vehicle's. */
    private static final String MADE_UP_VIN = "TESTTESTTESTTESTA";

    private final List<LogRecord> records = new ArrayList<>();
    private final OverlayView overlayView = new OverlayView();

    private Logger recordingLogger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    /** A controller whose UI work runs at once, on a screen with or without the overlay view. */
    private ConnectionOverlayController controller(boolean layoutHasOverlay, Supplier<VehicleManager> vehicles) {
        return new ConnectionOverlayController(new Screen(layoutHasOverlay ? overlayView : null),
                new MainConnectionState(), () -> false, recordingLogger(), vehicles, Runnable::run);
    }

    private int count(Level level) {
        int n = 0;
        for (LogRecord record : records) {
            if (record.getLevel() == level) {
                n++;
            }
        }
        return n;
    }

    @After
    public void forgetTheVehicle() {
        VehicleManager.getInstance().clearVehicle();
    }

    private static void assertShown(Step step, int title, int subtitle, Timeout timeout) {
        assertTrue(step.visible);
        assertEquals(title, step.titleRes);
        assertEquals(subtitle, step.subtitleRes);
        assertEquals(timeout, step.timeout);
    }

    private static void assertHidden(Step step) {
        assertFalse(step.visible);
        assertEquals("hiding always stops the timeout", Timeout.CANCEL, step.timeout);
    }

    @Test
    public void offlineAsksToConnectExceptInDemoMode() {
        assertShown(ConnectionOverlayController.plan(State.OFFLINE, false),
                R.string.connection_required_title, R.string.connection_required_message, Timeout.CANCEL);
        assertHidden(ConnectionOverlayController.plan(State.OFFLINE, true));
    }

    @Test
    public void connectingAndFailedShowWithoutTimeout() {
        assertShown(ConnectionOverlayController.plan(State.CONNECTING, false),
                R.string.connection_overlay_connecting_title,
                R.string.connection_overlay_connecting_subtitle, Timeout.CANCEL);
        assertShown(ConnectionOverlayController.plan(State.FAILED, false),
                R.string.connection_overlay_failed_title,
                R.string.connection_overlay_failed_subtitle, Timeout.CANCEL);
    }

    @Test
    public void waitingForTheVehicleStartsTheTimeout() {
        assertShown(ConnectionOverlayController.plan(State.DECODING, false),
                R.string.connection_overlay_decoding_title,
                R.string.connection_overlay_decoding_subtitle, Timeout.START);
        assertShown(ConnectionOverlayController.plan(State.FINALIZING, false),
                R.string.connection_overlay_finalizing_title,
                R.string.connection_overlay_finalizing_subtitle, Timeout.START);
    }

    @Test
    public void readyHides() {
        assertHidden(ConnectionOverlayController.plan(State.READY, false));
        assertHidden(ConnectionOverlayController.plan(State.READY, true));
    }

    @Test
    public void demoModeOnlyChangesOffline() {
        for (State state : State.values()) {
            if (state == State.OFFLINE) {
                continue;
            }
            Step live = ConnectionOverlayController.plan(state, false);
            Step demo = ConnectionOverlayController.plan(state, true);
            assertEquals(state.name(), live.visible, demo.visible);
            assertEquals(state.name(), live.titleRes, demo.titleRes);
            assertEquals(state.name(), live.timeout, demo.timeout);
        }
    }

    @Test
    public void onlyDecodingAndFinalizingWaitForTheVehicle() {
        for (State state : State.values()) {
            boolean expected = state == State.DECODING || state == State.FINALIZING;
            assertEquals(state.name(), expected, ConnectionOverlayController.isWaitingForVehicle(state));
        }
    }

    @Test
    public void decodedVehicleIsReadyOnceTheFooterHasIt() {
        assertEquals(State.READY, ConnectionOverlayController.afterVehicleDecoded(true));
        assertEquals(State.FINALIZING, ConnectionOverlayController.afterVehicleDecoded(false));
    }

    @Test
    public void bindingALayoutWithTheOverlayStartsOfflineWithoutWarnings() {
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);

        overlay.bindViews();

        assertEquals(State.OFFLINE, overlay.getState());
        assertEquals("the connect prompt is on screen", View.VISIBLE, overlayView.visibility);
        assertEquals(0, count(Level.WARNING));
        assertTrue("binding is logged", count(Level.INFO) >= 1);
    }

    @Test
    public void bindingALayoutWithoutTheOverlayWarnsOnce() {
        ConnectionOverlayController overlay = controller(false, VehicleManager::getInstance);

        overlay.bindViews();

        assertEquals(State.OFFLINE, overlay.getState());
        assertEquals(1, count(Level.WARNING));
        assertEquals("nothing is shown or hidden, so nothing else is logged", 1, records.size());
    }

    @Test
    public void aMissingVehicleManagerIsAWarningNotACrash() {
        ConnectionOverlayController overlay = controller(true, () -> null);

        overlay.bindViews();
        overlay.release();

        assertEquals(State.OFFLINE, overlay.getState());
        assertEquals(1, count(Level.WARNING));
    }

    @Test
    public void followsTheVehicleEventsUntilReleased() {
        VehicleManager vehicles = VehicleManager.getInstance();
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);
        overlay.bindViews();

        vehicles.setVIN(MADE_UP_VIN); // without a decoder this fails at once
        assertEquals("a decoding error fails the overlay", State.FAILED, overlay.getState());
        vehicles.clearVehicle();
        assertEquals("a disconnect goes back to the connect prompt", State.OFFLINE, overlay.getState());

        overlay.release();
        vehicles.handleVINTimeout();
        assertEquals("no events after release", State.OFFLINE, overlay.getState());
    }

    /**
     * obd-ymbi: an old car without Service 09, over the real link layer. It has no VIN to give, and the
     * dashboard is free all the same.
     */
    private void assertDashboardWithoutAVin(Mode9 mode9) {
        OldCarAdapter car = new OldCarAdapter('3', mode9, 300);
        ObdClient client = new ObdClient(car, car.clock(), LinkOptions.defaults(), PidTable.standard(),
                LinkLogger.NONE);
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);
        overlay.bindViews();
        assertTrue(client.initialize().vehicleConnected());
        overlay.setState(State.DECODING);
        assertEquals(View.VISIBLE, overlayView.visibility);

        assertFalse(client.readVehicleInfo(VehicleInfo.VIN, true).isOk());
        VehicleManager.getInstance().handleVINTimeout(); // what the app does with that answer

        assertEquals(State.READY, overlay.getState());
        assertEquals(View.GONE, overlayView.visibility);
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        overlay.release();
    }

    @Test
    public void aCarThatAnswersNoDataForItsVinGetsItsDashboard() {
        assertDashboardWithoutAVin(Mode9.NO_DATA);
    }

    @Test
    public void aCarThatAnswersAQuestionMarkForItsVinGetsItsDashboard() {
        assertDashboardWithoutAVin(Mode9.QUESTION_MARK);
    }

    @Test
    public void aCarThatRefusesServiceNineGetsItsDashboard() {
        assertDashboardWithoutAVin(Mode9.REFUSED);
    }

    @Test
    public void aCarThatIsSilentAboutItsVinGetsItsDashboard() {
        assertDashboardWithoutAVin(Mode9.SILENT);
    }

    @Test
    public void theTimeoutWithoutAVinEndsTheWaitQuietly() {
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);
        overlay.bindViews();
        overlay.setState(State.DECODING);

        overlay.onVehicleInfoTimeout();

        assertEquals(State.READY, overlay.getState());
        assertEquals(View.GONE, overlayView.visibility);
        overlay.release();
    }

    @Test
    public void theTimeoutFailsADecodeThatIsStillRunning() {
        VehicleManager.getInstance().setVIN(MADE_UP_VIN);
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);
        overlay.setState(State.DECODING);

        overlay.onVehicleInfoTimeout();

        assertEquals(State.FAILED, overlay.getState());
        assertEquals(1, count(Level.WARNING));
    }

    @Test
    public void theTimeoutLeavesAFinishedWaitAlone() {
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);
        overlay.setState(State.DECODING);
        overlay.onFooterVehicleInfoReady();

        overlay.onVehicleInfoTimeout();

        assertEquals(State.READY, overlay.getState());
        assertEquals(0, count(Level.WARNING));
    }

    @Test
    public void theStateListenerHearsEveryStateWhoeverSetIt() {
        VehicleManager vehicles = VehicleManager.getInstance();
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);
        List<State> heard = new ArrayList<>();
        overlay.setStateListener(heard::add);

        overlay.bindViews();
        overlay.setState(State.DECODING);
        overlay.onVehicleInfoTimeout();
        overlay.setState(State.READY);
        overlay.setState(State.DECODING);
        vehicles.handleVINTimeout();

        assertEquals(List.of(State.OFFLINE, State.DECODING, State.READY, State.READY, State.DECODING,
                State.READY), heard);

        overlay.setStateListener(null);
        overlay.setState(State.READY);
        assertEquals(6, heard.size());
        overlay.release();
    }

    @Test
    public void showingAndHidingChangeTheOverlayAndLogEachChange() {
        ConnectionOverlayController overlay = controller(true, VehicleManager::getInstance);
        overlay.bindViews();
        records.clear();

        overlay.setState(State.CONNECTING);
        assertEquals(View.VISIBLE, overlayView.visibility);
        assertEquals(1, count(Level.INFO));

        overlay.setState(State.READY);
        assertEquals(View.GONE, overlayView.visibility);
        assertEquals(2, count(Level.INFO));
        assertEquals(2, records.size());
    }
}
