package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ConnectionMedium;
import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.services.VehicleManager;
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
        boolean demo;
        boolean usbPortChosen = true;

        @Override public void setMedium(ConnectionMedium medium) { calls.add("medium " + medium); }
        @Override public void connectBluetooth(String address, boolean secure) {
            calls.add("bluetooth " + address + (secure ? " secure" : ""));
            state = ConnectionState.CONNECTING;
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
        assertEquals(HomeIntents.Action.NOTHING, HomeIntents.actionFor(null, connector.isLinkUp()));
        assertEquals(HomeIntents.Action.NOTHING,
                HomeIntents.actionFor("android.intent.action.MAIN", connector.isLinkUp()));
        assertEquals(HomeIntents.Action.NOTHING,
                HomeIntents.actionFor(HomeIntents.ACTION_USB_ATTACHED, connector.isLinkUp()));
        assertTrue(link.calls.isEmpty());
        assertEquals(OperatingMode.ONLINE, session.mode());
    }

    @Test
    public void usbAttachedWhileOfflineOffersToConnect() {
        assertEquals(HomeIntents.Action.OFFER_USB_CONNECT,
                HomeIntents.actionFor(HomeIntents.ACTION_USB_ATTACHED, connector.isLinkUp()));
    }
}
