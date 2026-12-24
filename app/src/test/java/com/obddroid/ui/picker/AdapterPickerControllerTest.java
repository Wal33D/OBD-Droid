package com.obddroid.ui.picker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * UI-PICK-01..04 (docs/ui-spec.md 3.7): the picker's rows, results and permission gates, with
 * a fake device source, a fake USB permission and a recording host. No radio, cable or
 * device is involved; addresses are made up.
 */
public class AdapterPickerControllerTest {

    private static final Executor NOW = Runnable::run;

    private FakeHost host;
    private FakeSource source;
    private FakeUsb usb;
    private PickerSettings.MapBackend saved;
    private PickerSettings settings;
    private AdapterPickerController picker;

    @Before
    public void setUp() {
        host = new FakeHost();
        source = new FakeSource();
        usb = new FakeUsb();
        saved = new PickerSettings.MapBackend();
        settings = new PickerSettings(saved);
        picker = new AdapterPickerController(host, source, usb, settings, NOW, NOW);
    }

    // ---- UI-PICK-01: each tab builds its rows from the source ------------------------------

    @Test
    public void bluetoothTabListsPairedDevicesWithNicknameAndLastUsedFirst() {
        source.paired.add(new DeviceSource.Paired("Headset", "00:11:22:33:44:01"));
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:02"));
        source.paired.add(new DeviceSource.Paired(null, "00:11:22:33:44:03"));
        settings.setNickname("00:11:22:33:44:01", "Not the car");
        // LAST_DEV_ADDRESS is written by the main screen; the picker only reads it
        saved.putString(PickerSettings.KEY_LAST_BLUETOOTH, "00:11:22:33:44:02");

        picker.show(PickerTab.BLUETOOTH);

        List<PickerRow> rows = host.rows.get(PickerTab.BLUETOOTH);
        assertEquals(3, rows.size());
        PickerRow first = rows.get(0);
        assertEquals("00:11:22:33:44:02", first.key());
        assertTrue(first.recent());
        assertTrue(first.likelyObd());
        assertEquals("OBDII", first.title());

        PickerRow named = rows.get(1);
        assertEquals("Not the car", named.title());
        assertEquals("Headset", named.reportedName());
        assertTrue(named.hasNickname());
        assertFalse(named.recent());

        assertNull("no name and no nickname: the view says 'unnamed'", rows.get(2).title());
        assertEquals("00:11:22:33:44:03", rows.get(2).detail());
        assertNull(host.empty.get(PickerTab.BLUETOOTH));
    }

    @Test
    public void bluetoothTabShowsEmptyStatesForOffAndNothingPaired() {
        source.ready = false;
        picker.show(PickerTab.BLUETOOTH);
        assertEquals(AdapterPickerController.Empty.BLUETOOTH_OFF, host.empty.get(PickerTab.BLUETOOTH));

        source.ready = true;
        picker.show(PickerTab.BLUETOOTH);
        assertEquals(AdapterPickerController.Empty.NONE_PAIRED, host.empty.get(PickerTab.BLUETOOTH));
        assertTrue(host.rows.get(PickerTab.BLUETOOTH).isEmpty());
    }

    @Test
    public void usbTabListsRecognisedAdaptersFirstAndCountsThem() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/001/004", 0x046D, 0xC52B, "Receiver", null));
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/001/005", 0x0403, 0x6001, "FT232R", "port-a"));

        picker.show(PickerTab.USB);

        List<PickerRow> rows = host.rows.get(PickerTab.USB);
        assertEquals(2, rows.size());
        assertEquals("/dev/bus/usb/001/005", rows.get(0).key());
        assertTrue(rows.get(0).usable());
        assertEquals("0403:6001  /dev/bus/usb/001/005", rows.get(0).detail());
        assertFalse(rows.get(1).usable());
        assertEquals(2, host.usbAttached);
        assertEquals(1, host.usbUsable);
        assertNull(host.empty.get(PickerTab.USB));
    }

    @Test
    public void usbTabWithNothingAttachedShowsItsEmptyState() {
        picker.show(PickerTab.USB);
        assertEquals(AdapterPickerController.Empty.NO_USB, host.empty.get(PickerTab.USB));
        assertEquals(0, host.usbAttached);
    }

    @Test
    public void networkTabShowsTheSavedAddressOrTheUsualDefault() {
        picker.show(PickerTab.NETWORK);
        assertEquals(PickerSettings.DEFAULT_HOST, host.networkHost);
        assertEquals(PickerSettings.DEFAULT_PORT, host.networkPort);

        settings.saveNetwork("10.0.0.7", 23);
        picker.show(PickerTab.NETWORK);
        assertEquals("10.0.0.7", host.networkHost);
        assertEquals(23, host.networkPort);
    }

    // ---- UI-PICK-01, on resume: the tab on screen reads its source again (obd-8db) ----------

    @Test
    public void resumeOnBluetoothTabSeesBluetoothSwitchedOnAndANewPairing() {
        source.ready = false;
        picker.show(PickerTab.BLUETOOTH);
        assertEquals(AdapterPickerController.Empty.BLUETOOTH_OFF, host.empty.get(PickerTab.BLUETOOTH));

        // the user switches Bluetooth on in the system settings and comes back
        source.ready = true;
        picker.resume();
        assertEquals(AdapterPickerController.Empty.NONE_PAIRED, host.empty.get(PickerTab.BLUETOOTH));

        // and pairs an adapter there on a second visit
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:02"));
        picker.resume();
        assertEquals(1, host.rows.get(PickerTab.BLUETOOTH).size());
        assertEquals("00:11:22:33:44:02", host.rows.get(PickerTab.BLUETOOTH).get(0).key());
        assertNull(host.empty.get(PickerTab.BLUETOOTH));
    }

    @Test
    public void resumeOnBluetoothTabSeesBluetoothSwitchedOffAndAnUnpairing() {
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:02"));
        picker.show(PickerTab.BLUETOOTH);
        assertEquals(1, host.rows.get(PickerTab.BLUETOOTH).size());

        source.paired.clear();
        picker.resume();
        assertTrue(host.rows.get(PickerTab.BLUETOOTH).isEmpty());
        assertEquals(AdapterPickerController.Empty.NONE_PAIRED, host.empty.get(PickerTab.BLUETOOTH));

        source.ready = false;
        picker.resume();
        assertEquals(AdapterPickerController.Empty.BLUETOOTH_OFF, host.empty.get(PickerTab.BLUETOOTH));
    }

    @Test
    public void resumeAfterGrantingInAppSettingsLoadsTheList() {
        host.bluetoothPermission = false;
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:02"));
        picker.show(PickerTab.BLUETOOTH);
        picker.onBluetoothPermission(false);
        assertEquals(AdapterPickerController.Empty.NO_PERMISSION, host.empty.get(PickerTab.BLUETOOTH));

        // granted on the app's page in the system settings: no answer callback, only a resume
        host.bluetoothPermission = true;
        picker.resume();
        assertEquals(1, host.rows.get(PickerTab.BLUETOOTH).size());
        assertNull(host.empty.get(PickerTab.BLUETOOTH));
        assertEquals(1, host.permissionRequests);
    }

    @Test
    public void resumeWithoutPermissionShowsTheStateAndNeverAsks() {
        host.bluetoothPermission = false;
        picker.show(PickerTab.BLUETOOTH);
        assertEquals("the first visit asks", 1, host.permissionRequests);

        picker.resume();
        assertEquals("not while the request is open", 1, host.permissionRequests);

        picker.onBluetoothPermission(false);
        picker.resume();
        assertEquals("not after a refusal", 1, host.permissionRequests);
        assertEquals(AdapterPickerController.Empty.NO_PERMISSION, host.empty.get(PickerTab.BLUETOOTH));
        assertTrue(host.rows.get(PickerTab.BLUETOOTH).isEmpty());
    }

    @Test
    public void resumeDoesNotAskEvenWhenNoRequestIsOpenOrRefused() {
        // permission held on the first visit, then taken away without an answer callback
        picker.show(PickerTab.BLUETOOTH);
        host.bluetoothPermission = false;

        picker.resume();
        assertEquals(0, host.permissionRequests);
        assertEquals(AdapterPickerController.Empty.NO_PERMISSION, host.empty.get(PickerTab.BLUETOOTH));

        picker.show(PickerTab.BLUETOOTH);
        assertEquals("opening the tab still asks", 1, host.permissionRequests);
    }

    @Test
    public void resumeOnUsbTabListsTheAttachedDevicesAgain() {
        picker.show(PickerTab.USB);
        assertEquals(AdapterPickerController.Empty.NO_USB, host.empty.get(PickerTab.USB));

        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/001/005", 0x0403, 0x6001, "FT232R", "port-a"));
        picker.resume();
        assertEquals(1, host.rows.get(PickerTab.USB).size());
        assertEquals(1, host.usbUsable);
        assertNull(host.empty.get(PickerTab.USB));
    }

    @Test
    public void resumeTouchesOnlyTheTabOnScreen() {
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:02"));
        picker.show(PickerTab.BLUETOOTH);
        picker.show(PickerTab.NETWORK);
        host.rows.clear();
        host.networkHost = "typed, not yet saved";

        picker.resume();
        assertEquals("the network form keeps what was typed", "typed, not yet saved", host.networkHost);
        assertTrue("no list is read behind the network tab", host.rows.isEmpty());

        picker.show(PickerTab.USB);
        host.rows.clear();
        picker.resume();
        assertFalse(host.rows.containsKey(PickerTab.BLUETOOTH));
        assertTrue(host.rows.containsKey(PickerTab.USB));
    }

    // ---- UI-PICK-02: choosing a row returns the extras for its type ------------------------

    @Test
    public void bluetoothChoiceReturnsTypeAndAddress() {
        picker.chooseBluetooth("00:11:22:33:44:02");
        assertExtras(host.result, "adapter_type", "BLUETOOTH", "device_address", "00:11:22:33:44:02");
    }

    @Test
    public void networkChoiceReturnsAndSavesAddressAndPort() {
        picker.connectNetwork(" 192.168.0.10 ", "35000");
        assertExtras(host.result, "adapter_type", "NETWORK", "network_ip", "192.168.0.10", "network_port", 35000);
        assertEquals("192.168.0.10", settings.networkHost());
        assertEquals(35000, settings.networkPort());
    }

    @Test
    public void networkChoiceRefusesMissingHostAndBadPorts() {
        picker.connectNetwork("  ", "35000");
        picker.connectNetwork("192.168.0.10", "");
        picker.connectNetwork("192.168.0.10", "0");
        picker.connectNetwork("192.168.0.10", "70000");
        picker.connectNetwork("192.168.0.10", "35x");
        assertNull(host.result);
        assertEquals(Arrays.asList(AdapterPickerController.Notice.HOST_MISSING,
                AdapterPickerController.Notice.PORT_INVALID, AdapterPickerController.Notice.PORT_INVALID,
                AdapterPickerController.Notice.PORT_INVALID, AdapterPickerController.Notice.PORT_INVALID), host.notices);
    }

    @Test
    public void demoReturnsAdapterTypeDemo() {
        picker.chooseDemo();
        assertExtras(host.result, "adapter_type", "DEMO", "device_address", "DEMO_MODE");
        assertEquals("DEMO", host.result.adapterType());
    }

    @Test
    public void usbChoiceWithPermissionReturnsTypeDeviceNameAndPort() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x1A86, 0x7523, null, "port-b"));
        usb.granted.add("/dev/bus/usb/002/003");
        picker.show(PickerTab.USB);

        picker.chooseUsb("/dev/bus/usb/002/003");

        assertExtras(host.result, "adapter_type", "USB", "usb_port", "/dev/bus/usb/002/003");
        assertSame("port-b", host.result.usbPort());
        assertEquals(0, usb.requests.size());
    }

    @Test
    public void onlyOneResultIsDelivered() {
        picker.chooseDemo();
        picker.chooseBluetooth("00:11:22:33:44:02");
        picker.connectNetwork("10.0.0.7", "23");
        assertEquals(1, host.deliveries);
        assertEquals("DEMO", host.result.adapterType());
    }

    // ---- UI-PICK-03: a refused permission shows the message and returns no device ----------

    @Test
    public void refusedBluetoothPermissionShowsMessageAndReturnsNothing() {
        host.bluetoothPermission = false;
        picker.show(PickerTab.BLUETOOTH);
        assertEquals(1, host.permissionRequests);
        assertEquals(AdapterPickerController.Empty.NO_PERMISSION, host.empty.get(PickerTab.BLUETOOTH));

        picker.onBluetoothPermission(false);
        assertEquals(Arrays.asList(AdapterPickerController.Notice.BLUETOOTH_PERMISSION_REFUSED), host.notices);
        assertEquals(AdapterPickerController.Empty.NO_PERMISSION, host.empty.get(PickerTab.BLUETOOTH));

        picker.show(PickerTab.BLUETOOTH);
        assertEquals("no request loop after a refusal", 1, host.permissionRequests);

        picker.chooseBluetooth("00:11:22:33:44:02");
        assertNull(host.result);
        assertEquals(0, host.deliveries);
    }

    @Test
    public void grantedBluetoothPermissionLoadsTheList() {
        host.bluetoothPermission = false;
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:02"));
        picker.show(PickerTab.BLUETOOTH);
        assertTrue(host.rows.get(PickerTab.BLUETOOTH).isEmpty());

        host.bluetoothPermission = true;
        picker.onBluetoothPermission(true);
        assertEquals(1, host.rows.get(PickerTab.BLUETOOTH).size());
        assertTrue(host.notices.isEmpty());
    }

    @Test
    public void permissionRevokedWhileListingShowsThePermissionState() {
        source.revoked = true;
        picker.show(PickerTab.BLUETOOTH);
        assertEquals(AdapterPickerController.Empty.NO_PERMISSION, host.empty.get(PickerTab.BLUETOOTH));
        assertNull(host.result);
    }

    // ---- UI-PICK-04: USB returns a device only after permission is granted ----------------

    @Test
    public void usbChoiceWaitsForPermissionAndReturnsOnGrant() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x10C4, 0xEA60, "CP2102", "port-c"));
        picker.show(PickerTab.USB);

        picker.chooseUsb("/dev/bus/usb/002/003");
        assertEquals(Arrays.asList("/dev/bus/usb/002/003"), usb.requests);
        assertNull("nothing before the answer", host.result);

        usb.answer(true);
        assertExtras(host.result, "adapter_type", "USB", "usb_port", "/dev/bus/usb/002/003");
        assertSame("port-c", host.result.usbPort());
    }

    @Test
    public void usbChoiceRefusedReturnsNothing() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x067B, 0x2303, null, "port-d"));
        picker.show(PickerTab.USB);

        picker.chooseUsb("/dev/bus/usb/002/003");
        usb.answer(false);

        assertNull(host.result);
        assertEquals(Arrays.asList(AdapterPickerController.Notice.USB_PERMISSION_REFUSED), host.notices);
    }

    @Test
    public void unrecognisedOrUnpluggedUsbDevicesAreNotReturned() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/001/004", 0x046D, 0xC52B, "Receiver", null));
        picker.show(PickerTab.USB);

        picker.chooseUsb("/dev/bus/usb/001/004");
        picker.chooseUsb("/dev/bus/usb/009/009");

        assertNull(host.result);
        assertTrue(usb.requests.isEmpty());
        assertEquals(Arrays.asList(AdapterPickerController.Notice.USB_NOT_SERIAL,
                AdapterPickerController.Notice.USB_GONE), host.notices);
    }

    // ---- ui-spec 3.1: opened for a USB adapter that was just plugged in (obd-62t) -------------

    /** The request as it reaches the picker: through the extras of the intent that starts it. */
    private static PickerRequest sentForAttached(String deviceName, boolean restored) {
        Map<String, String> extras = PickerRequest.attachedUsb(deviceName).extras();
        return PickerRequest.fromExtras(extras.get(PickerRequest.EXTRA_START_TAB),
                extras.get(PickerRequest.EXTRA_CHOOSE_USB), restored);
    }

    @Test
    public void openedForAPluggedInAdapterStartsOnTheUsbTabAndReturnsThatDevice() {
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:01"));
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/001/005", 0x0403, 0x6001, "FT232R", "port-a"));
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x1A86, 0x7523, null, "port-b"));
        // Android grants the device to the app the user let the attach open.
        usb.granted.add("/dev/bus/usb/002/003");

        picker.open(sentForAttached("/dev/bus/usb/002/003", false));

        assertEquals(PickerTab.USB, picker.tab());
        assertNull("the usual tab is not loaded", host.rows.get(PickerTab.BLUETOOTH));
        assertEquals(2, host.rows.get(PickerTab.USB).size());
        assertExtras(host.result, "adapter_type", "USB", "usb_port", "/dev/bus/usb/002/003");
        assertSame("port-b", host.result.usbPort());
        assertEquals(1, host.deliveries);
        assertTrue(usb.requests.isEmpty());
        assertTrue(host.notices.isEmpty());
    }

    @Test
    public void openedForAPluggedInAdapterAsksUsbPermissionFirst() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x10C4, 0xEA60, "CP2102", "port-c"));

        picker.open(sentForAttached("/dev/bus/usb/002/003", false));

        assertEquals(Arrays.asList("/dev/bus/usb/002/003"), usb.requests);
        assertNull("nothing before the answer", host.result);
        usb.answer(true);
        assertExtras(host.result, "adapter_type", "USB", "usb_port", "/dev/bus/usb/002/003");
        assertSame("port-c", host.result.usbPort());
    }

    @Test
    public void thePluggedInAdapterIsChosenOnceNotAtEveryListing() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x067B, 0x2303, null, "port-d"));
        picker.open(sentForAttached("/dev/bus/usb/002/003", false));
        usb.answer(false);
        assertEquals(Arrays.asList(AdapterPickerController.Notice.USB_PERMISSION_REFUSED), host.notices);

        // The list is read again by the refresh button, the timer and each return to the picker.
        picker.refreshUsb();
        picker.resume();
        picker.show(PickerTab.USB);

        assertEquals("asked once", 1, usb.requests.size());
        assertEquals(1, host.notices.size());
        assertNull(host.result);
        assertEquals(1, host.rows.get(PickerTab.USB).size());
    }

    @Test
    public void aPluggedInAdapterThatIsGoneOrNoSerialAdapterLeavesTheUsbTabOpen() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/001/004", 0x046D, 0xC52B, "Receiver", null));

        picker.open(sentForAttached("/dev/bus/usb/009/009", false));
        assertEquals(Arrays.asList(AdapterPickerController.Notice.USB_GONE), host.notices);

        AdapterPickerController second = new AdapterPickerController(host, source, usb, settings, NOW, NOW);
        second.open(sentForAttached("/dev/bus/usb/001/004", false));
        assertEquals(Arrays.asList(AdapterPickerController.Notice.USB_GONE,
                AdapterPickerController.Notice.USB_NOT_SERIAL), host.notices);

        assertEquals(PickerTab.USB, picker.tab());
        assertEquals(PickerTab.USB, second.tab());
        assertEquals(1, host.rows.get(PickerTab.USB).size());
        assertNull(host.result);
        assertTrue(usb.requests.isEmpty());
    }

    @Test
    public void anAttachThatNamesNoDeviceOpensTheUsbTabAndWaitsForTheUser() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x1A86, 0x7523, null, "port-b"));
        usb.granted.add("/dev/bus/usb/002/003");

        picker.open(sentForAttached(null, false));

        assertEquals(PickerTab.USB, picker.tab());
        assertEquals(1, host.rows.get(PickerTab.USB).size());
        assertNull(host.result);
        assertTrue(host.notices.isEmpty());
    }

    @Test
    public void aPickerCreatedAgainFromSavedStateKeepsTheUsbTabButChoosesNothing() {
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x1A86, 0x7523, null, "port-b"));

        // The user refused the USB permission and turned the phone: same extras, saved state.
        picker.open(sentForAttached("/dev/bus/usb/002/003", true));

        assertEquals(PickerTab.USB, picker.tab());
        assertEquals(1, host.rows.get(PickerTab.USB).size());
        assertTrue("no second permission prompt", usb.requests.isEmpty());
        assertNull(host.result);
    }

    @Test
    public void aUserWhoLeftTheUsbTabBeforeTheListingArrivedChoosesAlone() {
        final List<Runnable> queued = new ArrayList<>();
        picker = new AdapterPickerController(host, source, usb, settings, queued::add, NOW);
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x1A86, 0x7523, null, "port-b"));
        usb.granted.add("/dev/bus/usb/002/003");

        picker.open(sentForAttached("/dev/bus/usb/002/003", false));
        picker.show(PickerTab.NETWORK);
        for (Runnable listing : new ArrayList<>(queued)) {
            listing.run();
        }
        assertNull(host.result);

        // Back on the USB tab the device is listed, not chosen for the user.
        picker.show(PickerTab.USB);
        for (Runnable listing : new ArrayList<>(queued)) {
            listing.run();
        }
        assertNull(host.result);
        assertTrue(host.notices.isEmpty());
    }

    @Test
    public void theUsualRequestOpensTheBluetoothTabAndChoosesNothing() {
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:01"));
        source.usb.add(new DeviceSource.Attached("/dev/bus/usb/002/003", 0x1A86, 0x7523, null, "port-b"));
        usb.granted.add("/dev/bus/usb/002/003");

        picker.open(PickerRequest.fromExtras(null, null, false));

        assertEquals(PickerTab.BLUETOOTH, picker.tab());
        assertEquals(1, host.rows.get(PickerTab.BLUETOOTH).size());
        assertNull(host.rows.get(PickerTab.USB));
        assertNull(host.result);
    }

    // ---- nicknames ------------------------------------------------------------------------

    @Test
    public void renameSavesTrimsAndClearsTheNickname() {
        source.paired.add(new DeviceSource.Paired("OBDII", "00:11:22:33:44:02"));
        picker.show(PickerTab.BLUETOOTH);

        picker.rename("00:11:22:33:44:02", "  Blue car ");
        assertEquals("Blue car", host.rows.get(PickerTab.BLUETOOTH).get(0).title());
        assertEquals("Blue car", settings.nickname("00:11:22:33:44:02"));

        picker.rename("00:11:22:33:44:02", " ");
        assertEquals("OBDII", host.rows.get(PickerTab.BLUETOOTH).get(0).title());
        assertNull(settings.nickname("00:11:22:33:44:02"));
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static void assertExtras(PickerResult r, Object... pairs) {
        assertTrue("a result was delivered", r != null);
        Map<String, Object> extras = r.extras();
        assertEquals(pairs.length / 2, extras.size());
        for (int i = 0; i < pairs.length; i += 2) {
            assertEquals("extra " + pairs[i], pairs[i + 1], extras.get((String) pairs[i]));
        }
    }

    private static final class FakeHost implements AdapterPickerController.Host {
        boolean bluetoothPermission = true;
        int permissionRequests;
        final Map<PickerTab, List<PickerRow>> rows = new EnumMap<>(PickerTab.class);
        final Map<PickerTab, AdapterPickerController.Empty> empty = new EnumMap<>(PickerTab.class);
        int usbAttached = -1;
        int usbUsable = -1;
        String networkHost;
        int networkPort;
        final List<AdapterPickerController.Notice> notices = new ArrayList<>();
        PickerResult result;
        int deliveries;

        @Override
        public boolean hasBluetoothPermission() {
            return bluetoothPermission;
        }

        @Override
        public void requestBluetoothPermission() {
            permissionRequests++;
        }

        @Override
        public void showRows(PickerTab tab, List<PickerRow> list) {
            rows.put(tab, new ArrayList<>(list));
        }

        @Override
        public void showEmpty(PickerTab tab, AdapterPickerController.Empty reason) {
            empty.put(tab, reason);
        }

        @Override
        public void showUsbSummary(int attached, int usable) {
            usbAttached = attached;
            usbUsable = usable;
        }

        @Override
        public void showNetwork(String h, int p) {
            networkHost = h;
            networkPort = p;
        }

        @Override
        public void showNotice(AdapterPickerController.Notice notice) {
            notices.add(notice);
        }

        @Override
        public void deliver(PickerResult r) {
            deliveries++;
            result = r;
        }
    }

    private static final class FakeSource implements DeviceSource {
        boolean ready = true;
        boolean revoked;
        final List<Paired> paired = new ArrayList<>();
        final List<Attached> usb = new ArrayList<>();

        @Override
        public boolean bluetoothReady() {
            return ready;
        }

        @Override
        public List<Paired> pairedDevices() {
            if (revoked) {
                throw new SecurityException("BLUETOOTH_CONNECT revoked");
            }
            return new ArrayList<>(paired);
        }

        @Override
        public List<Attached> attachedUsb() {
            return new ArrayList<>(usb);
        }
    }

    private static final class FakeUsb implements AdapterPickerController.UsbAccess {
        final Set<String> granted = new HashSet<>();
        final List<String> requests = new ArrayList<>();
        private Answer pending;

        @Override
        public boolean hasPermission(DeviceSource.Attached device) {
            return granted.contains(device.deviceName);
        }

        @Override
        public void requestPermission(DeviceSource.Attached device, Answer answer) {
            requests.add(device.deviceName);
            pending = answer;
        }

        void answer(boolean yes) {
            pending.onAnswer(yes);
        }
    }
}
