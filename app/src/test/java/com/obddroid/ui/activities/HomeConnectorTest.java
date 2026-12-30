package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ConnectionEnd;
import com.obddroid.connection.ConnectionMedium;
import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.activities.ConnectionOverlayController.State;
import com.obddroid.ui.model.OperatingMode;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * UI-MAIN-03 to 06 and 09: picker results, disconnect, auto-reconnect, the manual reconnect
 * cooldown, and intents that must not touch the connection. A fake LinkService records calls.
 */
public class HomeConnectorTest {

    /** Not a real vehicle. */
    private static final String MADE_UP_VIN = "TESTTESTTESTTEST1";

    /** Records the link calls, one line each, and plays the adapter state. */
    static final class FakeLink implements HomeConnector.Link {
        final List<String> calls = new ArrayList<>();
        ConnectionState state = ConnectionState.NONE;
        /** NONE plays a link that does not tell how a connection ended. */
        ConnectionEnd end = ConnectionEnd.NONE;
        boolean demo;
        boolean usbPortChosen = true;
        /** False plays a phone without Bluetooth, or an address the phone does not accept. */
        boolean bluetoothUsable = true;

        @Override public void setMedium(ConnectionMedium medium) { calls.add("medium " + medium); }
        @Override public boolean connectBluetooth(String address, boolean secure) {
            calls.add("bluetooth " + address + (secure ? " secure" : ""));
            if (bluetoothUsable) {
                state = ConnectionState.CONNECTING;
            }
            return bluetoothUsable;
        }
        @Override public boolean connectUsb() {
            calls.add("usb");
            if (usbPortChosen) {
                state = ConnectionState.CONNECTING;
            }
            return usbPortChosen;
        }
        @Override public void connectNetwork(String host, int port) {
            calls.add("network " + host + ":" + port);
            state = ConnectionState.CONNECTING;
        }
        @Override public void startDemo() { calls.add("startDemo"); demo = true; }
        @Override public void stopDemo() { calls.add("stopDemo"); demo = false; }
        @Override public void disconnect() { calls.add("disconnect"); state = ConnectionState.OFFLINE; }
        @Override public ConnectionState state() { return state; }
        @Override public ConnectionEnd connectionEnd() { return end; }
        @Override public boolean isDemoRunning() { return demo; }
    }

    static final class FakeSettings implements HomeConnector.Settings {
        final Map<String, Object> values = new HashMap<>();

        @Override public String getString(String key) { return (String) values.get(key); }
        @Override public int getInt(String key, int fallback) {
            Object v = values.get(key);
            return v != null ? (Integer) v : fallback;
        }
        @Override public boolean getBoolean(String key, boolean fallback) {
            Object v = values.get(key);
            return v != null ? (Boolean) v : fallback;
        }
        @Override public void putString(String key, String value) { values.put(key, value); }
        @Override public void putInt(String key, int value) { values.put(key, value); }
    }

    private HomeSession session;
    private int vehiclesForgotten;
    private FakeLink link;
    private FakeSettings settings;
    private HomeConnector connector;

    @Before
    public void setUp() {
        session = new HomeSession(() -> vehiclesForgotten++);
        link = new FakeLink();
        settings = new FakeSettings();
        connector = new HomeConnector(session, link, settings);
    }

    // ---- UI-MAIN-03: picker results -----------------------------------------------------------

    @Test
    public void bluetoothResultSavesTheAdapterAndConnects() {
        settings.values.put(HomeConnector.KEY_BT_SECURE, true);
        assertEquals(HomeConnector.Picked.CONNECTING,
                connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0));
        assertEquals("BLUETOOTH", settings.getString(HomeConnector.KEY_LAST_ADAPTER_TYPE));
        assertEquals("00:11:22:33:44:55", settings.getString(HomeConnector.KEY_LAST_BT_ADDRESS));
        assertEquals(Arrays.asList("medium BLUETOOTH", "bluetooth 00:11:22:33:44:55 secure"), link.calls);
        assertEquals(OperatingMode.ONLINE, session.mode());
    }

    @Test
    public void usbResultSavesTheTypeAndConnects() {
        assertEquals(HomeConnector.Picked.CONNECTING, connector.onPickerResult("USB", null, null, 0));
        assertEquals("USB", settings.getString(HomeConnector.KEY_LAST_ADAPTER_TYPE));
        assertEquals(Arrays.asList("medium USB", "usb"), link.calls);
        assertEquals(OperatingMode.ONLINE, session.mode());
    }

    @Test
    public void usbResultWithoutAPortStartsNothing() {
        link.usbPortChosen = false;
        assertEquals(HomeConnector.Picked.INVALID, connector.onPickerResult("USB", null, null, 0));
        assertEquals(OperatingMode.OFFLINE, session.mode());
    }

    @Test
    public void bluetoothResultTheLinkRefusesStartsNothing() {
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "NETWORK");
        settings.putString(HomeConnector.KEY_LAST_BT_ADDRESS, "00:11:22:33:44:55");
        link.bluetoothUsable = false;

        assertEquals(HomeConnector.Picked.INVALID,
                connector.onPickerResult("BLUETOOTH", "not an address", null, 0));

        assertEquals(Arrays.asList("medium BLUETOOTH", "bluetooth not an address"), link.calls);
        assertEquals(OperatingMode.OFFLINE, session.mode());
        assertFalse(connector.isLinkUp());
        // A pick that started nothing does not replace the last adapter.
        assertEquals("NETWORK", settings.getString(HomeConnector.KEY_LAST_ADAPTER_TYPE));
        assertEquals("00:11:22:33:44:55", settings.getString(HomeConnector.KEY_LAST_BT_ADDRESS));
    }

    @Test
    public void networkResultSavesAddressAndPort() {
        assertEquals(HomeConnector.Picked.CONNECTING,
                connector.onPickerResult("NETWORK", null, "192.168.0.10", 35001));
        assertEquals("NETWORK", settings.getString(HomeConnector.KEY_LAST_ADAPTER_TYPE));
        assertEquals("192.168.0.10", settings.getString(HomeConnector.KEY_NETWORK_ADDRESS));
        assertEquals(35001, settings.getInt(HomeConnector.KEY_NETWORK_PORT, 0));
        assertEquals(Arrays.asList("medium NETWORK", "network 192.168.0.10:35001"), link.calls);
    }

    @Test
    public void networkResultWithoutPortUsesTheDefault() {
        connector.onPickerResult("NETWORK", null, "10.0.0.5", 0);
        assertEquals(Arrays.asList("medium NETWORK", "network 10.0.0.5:35000"), link.calls);
    }

    @Test
    public void demoResultStartsTheDemoAndSavesNoAdapter() {
        assertEquals(HomeConnector.Picked.DEMO, connector.onPickerResult("DEMO", "DEMO_MODE", null, 0));
        assertEquals(Arrays.asList("startDemo"), link.calls);
        assertEquals(OperatingMode.DEMO, session.mode());
        assertNull(settings.getString(HomeConnector.KEY_LAST_ADAPTER_TYPE));
    }

    @Test
    public void unusableResultsStartNothing() {
        assertEquals(HomeConnector.Picked.INVALID, connector.onPickerResult(null, null, null, 0));
        assertEquals(HomeConnector.Picked.INVALID, connector.onPickerResult("BLUETOOTH", " ", null, 0));
        assertEquals(HomeConnector.Picked.INVALID, connector.onPickerResult("NETWORK", null, null, 0));
        assertEquals(HomeConnector.Picked.INVALID, connector.onPickerResult("SERIAL", null, null, 0));
        assertTrue(link.calls.isEmpty());
        assertTrue(settings.values.isEmpty());
        assertEquals(OperatingMode.OFFLINE, session.mode());
    }

    @Test
    public void aNewConnectionForgetsTheChosenEcu() {
        session.connection.setEcuUserSelected(true);
        connector.onPickerResult("USB", null, null, 0);
        assertFalse(session.connection.isEcuUserSelected());
    }

    @Test
    public void afterALostLinkTheNextConnectionForgetsTheVehicleAndAsksAgain() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        assertTrue(session.claimVehicleInfoRequest());
        vehiclesForgotten = 0;

        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        assertEquals("a drop alone keeps the display", 0, vehiclesForgotten);

        connector.reconnect(false, 0);
        assertEquals(1, vehiclesForgotten);
        assertTrue(session.claimVehicleInfoRequest());
    }

    @Test
    public void everyKindOfConnectionForgetsThePreviousVehicle() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        assertEquals(1, vehiclesForgotten);
        connector.onPickerResult("NETWORK", null, "192.168.0.10", 35000);
        assertEquals(2, vehiclesForgotten);
        connector.onPickerResult("USB", null, null, 0);
        assertEquals(3, vehiclesForgotten);
        connector.onPickerResult("DEMO", null, null, 0);
        assertEquals(4, vehiclesForgotten);
    }

    /** The process session with the real VehicleManager: car A is gone when car B connects. */
    @Test
    public void theProcessSessionClearsTheVehicleManager() {
        VehicleManager vm = VehicleManager.getInstance();
        HomeSession process = HomeSession.get();
        try {
            process.startConnection(OperatingMode.ONLINE);
            vm.setVIN(MADE_UP_VIN);
            vm.addVehicleInfo(VehicleInfoDecoder.decode(VehicleInfo.IPT_SPARK, Collections.singletonList(
                    EcuMessage.of(0x7E8, new int[] {0x49, 0x08, 0x02, 0x00, 0x01, 0x00, 0x02})), true));

            process.endConnection(true);
            assertEquals(MADE_UP_VIN, vm.getCurrentVIN());
            assertTrue(vm.hasVehicleInfo());

            process.startConnection(OperatingMode.ONLINE);
            assertNull(vm.getCurrentVIN());
            assertNull(vm.getCurrentVehicleData());
            assertFalse(vm.hasVehicleInfo());
        } finally {
            process.endConnection(false);
            vm.clearVehicle();
        }
    }

    // ---- UI-MAIN-04: disconnect ---------------------------------------------------------------

    @Test
    public void disconnectStopsTheLinkOnceEvenWhenTriggeredTwice() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        link.state = ConnectionState.CONNECTED;
        connector.onVehicleStatus(VehicleStatus.ECU_SELECTED);
        link.calls.clear();

        assertTrue(connector.disconnect());
        assertFalse(connector.disconnect());

        assertEquals(Collections.singletonList("disconnect"), link.calls);
        assertEquals(OperatingMode.OFFLINE, session.mode());
        assertFalse(session.connection.isEcuUserSelected());
        assertEquals(VehicleStatus.NONE, session.vehicleStatus());
    }

    @Test
    public void disconnectIsRefusedWhileAnotherRuns() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        assertTrue(session.connection.beginDisconnect());
        link.calls.clear();

        assertFalse(connector.disconnect());
        assertTrue(link.calls.isEmpty());
        session.connection.endDisconnect();
    }

    @Test
    public void disconnectStopsTheDemo() {
        connector.onPickerResult("DEMO", null, null, 0);
        link.calls.clear();
        assertTrue(connector.disconnect());
        assertEquals(Arrays.asList("stopDemo"), link.calls);
        assertEquals(OperatingMode.OFFLINE, session.mode());
    }

    @Test
    public void ownDisconnectIsNotALostConnection() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        link.state = ConnectionState.CONNECTED;
        connector.disconnect();
        assertFalse(connector.onConnectionState(ConnectionState.OFFLINE));
        assertFalse(session.isLinkLost());
    }

    @Test
    public void droppedLinkIsLost() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        assertFalse(connector.onConnectionState(ConnectionState.CONNECTED));
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        assertTrue(session.isLinkLost());
        assertEquals(OperatingMode.OFFLINE, session.mode());
    }

    // ---- obd-6po: a connection that ends by itself is named for how far it got -----------------

    /** The subtitle the Home screen shows for the session as it stands. */
    private HomeStatus.Line subtitle() {
        return HomeStatus.line(session.mode(), link.state, session.vehicleStatus(),
                session.connection.isEcuUserSelected(), session.isLinkLost(), session.drop());
    }

    @Test
    public void aConnectThatNeverOpenedIsNotALostConnection() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTING);
        link.state = ConnectionState.OFFLINE;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        connector.onVehicleStatus(VehicleStatus.DISCONNECTED);

        assertTrue(session.isLinkLost());
        assertEquals(HomeStatus.Drop.NEVER_OPENED, session.drop());
        assertEquals(HomeStatus.Line.CONNECT_FAILED, subtitle());
    }

    @Test
    public void anAdapterThatNeverAnsweredIsNotALostConnection() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTING);
        link.state = ConnectionState.CONNECTED;
        connector.onConnectionState(ConnectionState.CONNECTED);
        connector.onVehicleStatus(VehicleStatus.INITIALIZING);
        // The adapter stays silent: the link gives up. Its end is heard first as a vehicle status.
        connector.onVehicleStatus(VehicleStatus.DISCONNECTED);
        assertEquals(HomeStatus.Line.ADAPTER_SILENT, subtitle());
        link.state = ConnectionState.OFFLINE;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));

        assertTrue(session.isLinkLost());
        assertEquals(HomeStatus.Drop.ADAPTER_SILENT, session.drop());
        assertEquals(HomeStatus.Line.ADAPTER_SILENT, subtitle());
    }

    @Test
    public void anAdapterSilentFromTheStartIsKnownByItsSetupStatusAlone() {
        connector.onPickerResult("USB", null, null, 0);
        // The open adapter connection is never heard of as such: only the setup it allows.
        connector.onVehicleStatus(VehicleStatus.INITIALIZING);
        link.state = ConnectionState.OFFLINE;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));

        assertEquals(HomeStatus.Line.ADAPTER_SILENT, subtitle());
    }

    @Test
    public void aLinkThatWasUpAndDroppedIsALostConnection() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTING);
        link.state = ConnectionState.CONNECTED;
        connector.onConnectionState(ConnectionState.CONNECTED);
        connector.onVehicleStatus(VehicleStatus.INITIALIZING);
        connector.onVehicleStatus(VehicleStatus.ADAPTER_READY);
        link.state = ConnectionState.OFFLINE;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        connector.onVehicleStatus(VehicleStatus.DISCONNECTED);

        assertEquals(HomeStatus.Drop.LOST, session.drop());
        assertEquals(HomeStatus.Line.LINK_LOST, subtitle());
    }

    @Test
    public void theNextConnectionIsNotNamedForTheLastOne() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTED);
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        assertEquals(HomeStatus.Drop.LOST, session.drop());

        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTING);
        link.state = ConnectionState.OFFLINE;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        assertEquals(HomeStatus.Line.CONNECT_FAILED, subtitle());
    }

    @Test
    public void aVehicleStatusOutsideAConnectionNamesNoDrop() {
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        assertEquals(HomeStatus.Drop.NEVER_OPENED, session.drop());
        connector.onPickerResult("DEMO", null, null, 0);
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        assertEquals(HomeStatus.Drop.NEVER_OPENED, session.drop());
    }

    // ---- obd-si8r: the link says how the connection ended ---------------------------------------

    /** A Bluetooth connection the screen saw open, with the adapter's setup running. */
    private void connectUntilAdapterSetup() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTING);
        link.state = ConnectionState.CONNECTED;
        connector.onConnectionState(ConnectionState.CONNECTED);
        connector.onVehicleStatus(VehicleStatus.INITIALIZING);
    }

    /** The link ends while the screen is away; the screen comes back and handles it. */
    private void endUnheardAndReturn(ConnectionEnd end) {
        link.state = ConnectionState.OFFLINE;
        link.end = end;
        HomeConnector.Missed missed = connector.catchUp(VehicleStatus.DISCONNECTED);
        assertEquals(ConnectionState.OFFLINE, missed.state);
        assertTrue(connector.onConnectionState(missed.state));
        assertTrue(session.isLinkLost());
    }

    @Test
    public void aTransportThatFailsDuringTheAdapterSetupIsALostConnection() {
        connectUntilAdapterSetup();
        link.state = ConnectionState.OFFLINE;
        link.end = ConnectionEnd.LOST;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        connector.onVehicleStatus(VehicleStatus.DISCONNECTED);

        assertEquals(HomeStatus.Line.LINK_LOST, subtitle());
    }

    @Test
    public void aConnectThatNeverOpenedUnheardIsAFailedConnectOnReturn() {
        connector.onPickerResult("NETWORK", null, "192.168.0.10", 0);
        connector.onConnectionState(ConnectionState.CONNECTING);
        endUnheardAndReturn(ConnectionEnd.NEVER_OPENED);

        assertEquals(HomeStatus.Line.CONNECT_FAILED, subtitle());
    }

    @Test
    public void anAdapterThatStayedSilentUnheardIsNamedOnReturn() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        // It opened and fell silent while the screen was away.
        connector.onConnectionState(ConnectionState.CONNECTING);
        endUnheardAndReturn(ConnectionEnd.ADAPTER_SILENT);

        assertEquals(HomeStatus.Line.ADAPTER_SILENT, subtitle());
    }

    @Test
    public void aConnectionLostUnheardIsLostOnReturn() {
        connectUntilAdapterSetup();
        endUnheardAndReturn(ConnectionEnd.LOST);

        assertEquals(HomeStatus.Line.LINK_LOST, subtitle());
    }

    @Test
    public void whatTheLinkSaysAlsoTakesBackWhatTheScreenSaw() {
        connectUntilAdapterSetup();
        connector.onVehicleStatus(VehicleStatus.ADAPTER_READY);
        assertEquals(HomeStatus.Drop.LOST, session.drop());
        link.state = ConnectionState.OFFLINE;
        link.end = ConnectionEnd.ADAPTER_SILENT;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));

        assertEquals(HomeStatus.Line.ADAPTER_SILENT, subtitle());
    }

    @Test
    public void aLinkWithNothingToTellLeavesTheNameToWhatTheScreenSaw() {
        connectUntilAdapterSetup();
        link.state = ConnectionState.OFFLINE;
        link.end = ConnectionEnd.NONE;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        assertEquals(HomeStatus.Line.ADAPTER_SILENT, subtitle());

        connectUntilAdapterSetup();
        endUnheardAndReturn(ConnectionEnd.NONE);
        assertEquals(HomeStatus.Line.LINK_LOST, subtitle());
    }

    // ---- ui-spec 3.1: the screen comes back and reads the link again (obd-6vd) -----------------

    @Test
    public void connectedWhileTheScreenWasAwayIsHandledOnReturn() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTING);
        // Settings is open: the adapter connects and the vehicle answers, unheard.
        link.state = ConnectionState.CONNECTED;

        HomeConnector.Missed missed = connector.catchUp(VehicleStatus.CONNECTED);
        assertFalse(missed.adopted);
        assertEquals(ConnectionState.CONNECTED, missed.state);
        assertEquals(VehicleStatus.CONNECTED, missed.status);
        assertTrue("the adapter session still has to start", connector.claimAdapterStart(missed.state));
        assertFalse(connector.onConnectionState(missed.state));
        connector.onVehicleStatus(missed.status);
        assertEquals(OperatingMode.ONLINE, session.mode());
        assertTrue("the VIN is asked for now", session.claimVehicleInfoRequest());

        // The CONNECTED event itself may still arrive, and the screen may come back again.
        assertFalse(connector.claimAdapterStart(ConnectionState.CONNECTED));
        HomeConnector.Missed again = connector.catchUp(VehicleStatus.CONNECTED);
        assertNull(again.status);
        assertFalse(connector.claimAdapterStart(again.state));
    }

    @Test
    public void aLinkLostWhileTheScreenWasAwayIsLostOnReturn() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onConnectionState(ConnectionState.CONNECTED);
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        // Live Data is open: the link drops, unheard.
        link.state = ConnectionState.OFFLINE;

        HomeConnector.Missed missed = connector.catchUp(VehicleStatus.DISCONNECTED);
        assertEquals(ConnectionState.OFFLINE, missed.state);
        assertNull("no vehicle status of a link that is gone", missed.status);
        assertTrue(connector.onConnectionState(missed.state));
        assertEquals(OperatingMode.OFFLINE, session.mode());
        assertTrue(session.isLinkLost());

        HomeConnector.Missed again = connector.catchUp(VehicleStatus.DISCONNECTED);
        assertFalse(again.adopted);
        assertNull(again.state);
        assertNull(again.status);
    }

    @Test
    public void anUnheardEndTheLinkDoesNotNameIsLostOnReturn() {
        connector.onPickerResult("NETWORK", null, "192.168.0.10", 0);
        // Back from the picker: the link is opening, read on resume before any event.
        HomeConnector.Missed opening = connector.catchUp(VehicleStatus.DISCONNECTED);
        assertEquals(ConnectionState.CONNECTING, opening.state);
        assertNull("the last connection's status is not this one's", opening.status);
        assertFalse(connector.claimAdapterStart(opening.state));
        assertFalse(connector.onConnectionState(opening.state));

        link.state = ConnectionState.OFFLINE;
        assertEquals(ConnectionState.OFFLINE, connector.catchUp(VehicleStatus.DISCONNECTED).state);
        // How far it got while the screen was away is not known: it is not called a failed connect.
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        assertEquals(HomeStatus.Drop.LOST, session.drop());
    }

    @Test
    public void aConnectJustAskedForIsNotLostBeforeTheLinkShowsIt() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        // A link that reports CONNECTING only later still shows the end of the last connection.
        link.state = ConnectionState.OFFLINE;

        HomeConnector.Missed missed = connector.catchUp(VehicleStatus.DISCONNECTED);
        assertNull(missed.state);
        assertNull(missed.status);
        assertEquals(OperatingMode.ONLINE, session.mode());
        assertFalse(session.isLinkLost());
    }

    @Test
    public void aLinkAlreadyRunningIsAdoptedWithItsVehicleStatus() {
        link.state = ConnectionState.CONNECTED;

        HomeConnector.Missed missed = connector.catchUp(VehicleStatus.ECUS_DETECTED);
        assertTrue(missed.adopted);
        assertEquals(OperatingMode.ONLINE, session.mode());
        assertEquals(ConnectionState.CONNECTED, missed.state);
        assertEquals(VehicleStatus.ECUS_DETECTED, missed.status);
        assertFalse("a link in use is not started again", connector.claimAdapterStart(missed.state));
        assertTrue(session.claimVehicleInfoRequest());

        connector.onVehicleStatus(missed.status);
        assertFalse(connector.catchUp(VehicleStatus.ECUS_DETECTED).adopted);
    }

    @Test
    public void aRunningDemoIsAdoptedAsDemo() {
        link.demo = true;

        HomeConnector.Missed missed = connector.catchUp(VehicleStatus.CONNECTED);
        assertTrue(missed.adopted);
        assertEquals(OperatingMode.DEMO, session.mode());
        assertNull("the demo has no adapter state", missed.state);
        assertEquals(VehicleStatus.CONNECTED, missed.status);
    }

    // ---- the VIN: asked of a car, never of the demo --------------------------------------------

    @Test
    public void thePickedDemoIsNotAskedForItsVin() {
        connector.onPickerResult("DEMO", null, null, 0);
        assertFalse("right after the pick", session.claimVehicleInfoRequest());

        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        assertFalse("when the demo's vehicle reports in", session.claimVehicleInfoRequest());
    }

    @Test
    public void aDemoFoundRunningIsNotAskedForItsVin() {
        link.demo = true;

        connector.onVehicleStatus(connector.catchUp(VehicleStatus.CONNECTED).status);

        assertEquals(OperatingMode.DEMO, session.mode());
        assertFalse(session.claimVehicleInfoRequest());
    }

    @Test
    public void anAdapterAfterTheDemoIsAskedForItsVinOnce() {
        connector.onPickerResult("DEMO", null, null, 0);
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        assertFalse("the demo", session.claimVehicleInfoRequest());

        connector.dropConnection();
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        connector.onVehicleStatus(VehicleStatus.CONNECTED);

        assertTrue("the car", session.claimVehicleInfoRequest());
        assertFalse("once per connection", session.claimVehicleInfoRequest());
    }

    @Test
    public void aStatusLeftByTheLastConnectionIsNotHandledAgain() {
        // The demo was just picked; the link still holds the status of the connection before.
        connector.onPickerResult("DEMO", null, null, 0);
        assertNull(connector.catchUp(VehicleStatus.DISCONNECTED).status);
        assertNull(connector.catchUp(VehicleStatus.NONE).status);

        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        link.state = ConnectionState.CONNECTED;
        assertNull(connector.catchUp(VehicleStatus.DISCONNECTED).status);
        assertEquals(VehicleStatus.SEARCHING, connector.catchUp(VehicleStatus.SEARCHING).status);
    }

    @Test
    public void nothingMissedLeavesNothingToHandle() {
        HomeConnector.Missed offline = connector.catchUp(VehicleStatus.NONE);
        assertFalse(offline.adopted);
        assertNull(offline.state);
        assertNull(offline.status);
        assertEquals(OperatingMode.OFFLINE, session.mode());

        connector.onPickerResult("DEMO", null, null, 0);
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        HomeConnector.Missed demo = connector.catchUp(VehicleStatus.CONNECTED);
        assertFalse(demo.adopted);
        assertNull(demo.state);
        assertNull(demo.status);
    }

    @Test
    public void theAdapterSessionIsStartedOncePerConnection() {
        assertFalse("nothing connecting", connector.claimAdapterStart(ConnectionState.CONNECTED));

        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        assertFalse(connector.claimAdapterStart(ConnectionState.CONNECTING));
        assertTrue(connector.claimAdapterStart(ConnectionState.CONNECTED));
        assertFalse(connector.claimAdapterStart(ConnectionState.CONNECTED));

        connector.onConnectionState(ConnectionState.OFFLINE);
        connector.reconnect(false, 0);
        assertTrue("the next connection starts its own", connector.claimAdapterStart(ConnectionState.CONNECTED));

        connector.onPickerResult("DEMO", null, null, 0);
        assertFalse("the demo has no adapter", connector.claimAdapterStart(ConnectionState.CONNECTED));
    }

    // ---- UI-MAIN-05: auto-reconnect -----------------------------------------------------------

    @Test
    public void autoReconnectRunsAtMostOncePerSession() {
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "BLUETOOTH");
        assertEquals(MainConnectionState.AutoReconnect.COUNTDOWN, connector.checkAutoReconnect(true));
        assertEquals(MainConnectionState.AutoReconnect.ALREADY_CHECKED, connector.checkAutoReconnect(true));
        // A recreated screen gets a new connector on the same process-wide session.
        HomeConnector again = new HomeConnector(session, link, settings);
        assertEquals(MainConnectionState.AutoReconnect.ALREADY_CHECKED, again.checkAutoReconnect(true));
    }

    @Test
    public void autoReconnectOutcomes() {
        assertEquals(MainConnectionState.AutoReconnect.DISABLED,
                new HomeConnector(new HomeSession(() -> { }), link, settings).checkAutoReconnect(false));
        assertEquals(MainConnectionState.AutoReconnect.NO_ADAPTER,
                new HomeConnector(new HomeSession(() -> { }), link, settings).checkAutoReconnect(true));

        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "NETWORK");
        link.state = ConnectionState.CONNECTED;
        assertEquals(MainConnectionState.AutoReconnect.ALREADY_CONNECTED,
                new HomeConnector(new HomeSession(() -> { }), link, settings).checkAutoReconnect(true));

        link.state = ConnectionState.OFFLINE;
        HomeSession file = new HomeSession(() -> { });
        file.setMode(OperatingMode.FILE);
        assertEquals(MainConnectionState.AutoReconnect.NOT_OFFLINE,
                new HomeConnector(file, link, settings).checkAutoReconnect(true));
    }

    @Test
    public void reconnectPlans() {
        // Bluetooth reconnects directly.
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "BLUETOOTH");
        settings.putString(HomeConnector.KEY_LAST_BT_ADDRESS, "00:11:22:33:44:55");
        assertEquals(HomeConnector.Reconnect.Kind.CONNECTING, connector.reconnect(false, 1000).kind);
        assertEquals(Arrays.asList("medium BLUETOOTH", "bluetooth 00:11:22:33:44:55"), link.calls);

        // Wi-Fi reconnects directly, with the saved port.
        link.calls.clear();
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "NETWORK");
        settings.putString(HomeConnector.KEY_NETWORK_ADDRESS, "192.168.0.10");
        settings.putInt(HomeConnector.KEY_NETWORK_PORT, 23);
        assertEquals(HomeConnector.Reconnect.Kind.CONNECTING, connector.reconnect(false, 2000).kind);
        assertEquals(Arrays.asList("medium NETWORK", "network 192.168.0.10:23"), link.calls);

        // USB opens the picker.
        link.calls.clear();
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "USB");
        assertEquals(HomeConnector.Reconnect.Kind.OPEN_PICKER, connector.reconnect(false, 3000).kind);
        assertTrue(link.calls.isEmpty());
    }

    @Test
    public void missingAddressSaysSoAndOpensThePicker() {
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "BLUETOOTH");
        assertEquals(HomeConnector.Reconnect.Kind.MISSING_ADDRESS, connector.reconnect(false, 0).kind);
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "NETWORK");
        assertEquals(HomeConnector.Reconnect.Kind.MISSING_ADDRESS, connector.reconnect(false, 0).kind);
        assertTrue(link.calls.isEmpty());
    }

    @Test
    public void bluetoothReconnectTheLinkRefusesSaysSoAndOpensThePicker() {
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "BLUETOOTH");
        settings.putString(HomeConnector.KEY_LAST_BT_ADDRESS, "00:11:22:33:44:55");
        link.bluetoothUsable = false;

        assertEquals(HomeConnector.Reconnect.Kind.NOT_STARTED, connector.reconnect(false, 1000).kind);

        assertEquals(Arrays.asList("medium BLUETOOTH", "bluetooth 00:11:22:33:44:55"), link.calls);
        assertEquals(OperatingMode.OFFLINE, session.mode());
        assertFalse(connector.isLinkUp());
    }

    @Test
    public void aReconnectThatStartedNothingDoesNotStartTheCooldown() {
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "BLUETOOTH");
        settings.putString(HomeConnector.KEY_LAST_BT_ADDRESS, "00:11:22:33:44:55");
        link.bluetoothUsable = false;
        long start = 100_000L;
        assertEquals(HomeConnector.Reconnect.Kind.NOT_STARTED, connector.reconnect(true, start).kind);

        // Nothing is connecting, so the next tap is not told to wait.
        link.bluetoothUsable = true;
        assertEquals(HomeConnector.Reconnect.Kind.CONNECTING, connector.reconnect(true, start + 1_000).kind);
        assertEquals(OperatingMode.ONLINE, session.mode());
    }

    @Test
    public void noAdapterOpensThePicker() {
        assertEquals(HomeConnector.Reconnect.Kind.OPEN_PICKER, connector.reconnect(true, 100_000L).kind);
    }

    @Test
    public void countdownNamesTheLastAdapter() {
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "BLUETOOTH");
        assertEquals("adapter", connector.lastAdapterName());
        connector.onDeviceName("OBDII");
        assertEquals("OBDII", connector.lastAdapterName());
        connector.onDeviceName("");
        assertEquals("OBDII", connector.lastAdapterName());
    }

    // ---- UI-MAIN-06: manual reconnect cooldown -------------------------------------------------

    @Test
    public void manualReconnectWithin15SecondsIsRefusedWithTheSecondsLeft() {
        settings.putString(HomeConnector.KEY_LAST_ADAPTER_TYPE, "BLUETOOTH");
        settings.putString(HomeConnector.KEY_LAST_BT_ADDRESS, "00:11:22:33:44:55");
        long start = 100_000L;
        assertEquals(HomeConnector.Reconnect.Kind.CONNECTING, connector.reconnect(true, start).kind);
        link.calls.clear();

        HomeConnector.Reconnect early = connector.reconnect(true, start + 4_000);
        assertEquals(HomeConnector.Reconnect.Kind.COOLDOWN, early.kind);
        assertEquals(12, early.secondsLeft);
        assertTrue(link.calls.isEmpty());

        assertEquals(HomeConnector.Reconnect.Kind.CONNECTING,
                connector.reconnect(true, start + MainConnectionState.RECONNECT_COOLDOWN_MS).kind);
    }

    // ---- UI-MAIN-09: intents ------------------------------------------------------------------

    @Test
    public void notificationIntentWhileConnectedTouchesNothing() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        link.state = ConnectionState.CONNECTED;
        link.calls.clear();

        // The logging and scan notifications carry no action; the launcher carries MAIN.
        assertEquals(HomeIntents.Action.NOTHING,
                HomeIntents.actionFor(null, false, connector.isLinkUp()));
        assertEquals(HomeIntents.Action.NOTHING,
                HomeIntents.actionFor("android.intent.action.MAIN", false, connector.isLinkUp()));
        assertEquals(HomeIntents.Action.NOTHING,
                HomeIntents.actionFor(HomeIntents.ACTION_USB_ATTACHED, false, connector.isLinkUp()));
        assertTrue(link.calls.isEmpty());
        assertEquals(OperatingMode.ONLINE, session.mode());
    }

    @Test
    public void usbAttachedWhileOfflineOffersToConnect() {
        assertEquals(HomeIntents.Action.OFFER_USB_CONNECT,
                HomeIntents.actionFor(HomeIntents.ACTION_USB_ATTACHED, false, connector.isLinkUp()));
    }

    @Test
    public void usbAttachedIsOfferedOnceNotAgainWhenTheScreenIsRecreated() {
        // The screen is created for the attach intent: nothing was restored, the flags are plain.
        boolean seenBefore = HomeIntents.isSeenBefore(false, 0);
        assertFalse(seenBefore);
        assertEquals(HomeIntents.Action.OFFER_USB_CONNECT,
                HomeIntents.actionFor(HomeIntents.ACTION_USB_ATTACHED, seenBefore, connector.isLinkUp()));

        // The user declines and changes the font size: the system creates the screen again from
        // its saved state and hands it the same intent. Still offline, but no second prompt.
        seenBefore = HomeIntents.isSeenBefore(true, 0);
        assertTrue(seenBefore);
        assertEquals(HomeIntents.Action.NOTHING,
                HomeIntents.actionFor(HomeIntents.ACTION_USB_ATTACHED, seenBefore, connector.isLinkUp()));
    }

    @Test
    public void usbAttachedIntentReplayedFromRecentsIsNotOfferedAgain() {
        // Reopened from the recent apps list, the task starts with its first intent again; the
        // system marks it with FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY and restores no state.
        assertEquals(0x00100000, HomeIntents.FLAG_LAUNCHED_FROM_HISTORY);
        boolean seenBefore = HomeIntents.isSeenBefore(false,
                0x10000000 | HomeIntents.FLAG_LAUNCHED_FROM_HISTORY);
        assertTrue(seenBefore);
        assertEquals(HomeIntents.Action.NOTHING,
                HomeIntents.actionFor(HomeIntents.ACTION_USB_ATTACHED, seenBefore, connector.isLinkUp()));

        // Other launch flags (here NEW_TASK) say nothing about a replay.
        assertFalse(HomeIntents.isSeenBefore(false, 0x10000000));
    }

    // ---- The overlay a newly created screen starts with (ui-spec 3.1, Other behaviour) ----------

    private void connectToAVehicle() {
        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        link.state = ConnectionState.CONNECTED;
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
    }

    @Test
    public void aNewScreenStartsWithTheOverlayOfItsConnection() {
        assertEquals(State.OFFLINE, session.startingOverlay(false));
        assertEquals(State.OFFLINE, session.startingOverlay(true));

        connector.onPickerResult("BLUETOOTH", "00:11:22:33:44:55", null, 0);
        assertEquals(State.CONNECTING, session.startingOverlay(false));
        link.state = ConnectionState.CONNECTED;
        connector.onVehicleStatus(VehicleStatus.CONNECTED);
        assertEquals(State.DECODING, session.startingOverlay(false));
        assertEquals("the footer shows the vehicle", State.READY, session.startingOverlay(true));

        connector.disconnect();
        connector.onPickerResult("DEMO", null, null, 0);
        assertEquals("the demo has no vehicle to wait for", State.READY, session.startingOverlay(false));
    }

    @Test
    public void aNewScreenDoesNotWaitAgainForAVinThatAlreadyFailed() {
        connectToAVehicle();
        // The vehicle has no Service 09: the wait fails, and the failure stays on screen.
        session.noteOverlay(State.DECODING);
        session.noteOverlay(State.FAILED);
        assertEquals("a failure nobody dismissed is shown again, without a new wait",
                State.FAILED, session.startingOverlay(false));

        // The user taps it away, then changes the font size: the overlay stays hidden.
        session.noteOverlay(State.READY);
        assertEquals(State.READY, session.startingOverlay(false));
        // The new screen passes through OFFLINE while it binds its views; that changes nothing.
        session.noteOverlay(State.OFFLINE);
        session.noteOverlay(State.READY);
        assertEquals(State.READY, session.startingOverlay(false));
    }

    @Test
    public void aDecodeThatStartsAfterAFailureIsWaitedForAgain() {
        connectToAVehicle();
        session.noteOverlay(State.FAILED);
        session.noteOverlay(State.READY);

        // The VIN arrives late and decoding starts: the overlay is back, and so is the wait.
        session.noteOverlay(State.DECODING);
        assertEquals(State.DECODING, session.startingOverlay(false));
        session.noteOverlay(State.FAILED);
        session.noteOverlay(State.FINALIZING);
        assertEquals(State.DECODING, session.startingOverlay(false));
    }

    @Test
    public void theFailedVinIsForgottenWithItsConnection() {
        connectToAVehicle();
        session.noteOverlay(State.FAILED);
        session.noteOverlay(State.READY);

        // The link drops: back to the connect prompt.
        link.state = ConnectionState.OFFLINE;
        assertTrue(connector.onConnectionState(ConnectionState.OFFLINE));
        assertEquals(State.OFFLINE, session.startingOverlay(false));

        // The next connection may be to another car: its VIN is waited for again.
        connectToAVehicle();
        assertEquals(State.DECODING, session.startingOverlay(false));
    }
}
