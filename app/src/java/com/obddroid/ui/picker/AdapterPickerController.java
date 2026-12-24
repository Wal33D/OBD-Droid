package com.obddroid.ui.picker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * The adapter picker's logic (ui-spec 3.7), without views: which rows each tab shows, what
 * choosing a row returns, and how permissions gate it. {@code UnifiedAdapterSelectionActivity}
 * is the {@link Host}; tests use fakes for the host, the device source and USB access.
 *
 * <p>Every method is called on the main thread, and every {@link Host} call is made on it.
 * Only the USB listing runs on {@code background}; its answer comes back through
 * {@code main}.
 */
public final class AdapterPickerController {

    /** Why a list shows its empty state instead of rows. */
    public enum Empty {
        /** Bluetooth permission is missing or was refused. */
        NO_PERMISSION,
        /** No Bluetooth on the phone, or it is switched off. */
        BLUETOOTH_OFF,
        /** Bluetooth works but nothing is paired. */
        NONE_PAIRED,
        /** No USB device is attached. */
        NO_USB
    }

    /** Short messages the host shows (a snackbar in the app). */
    public enum Notice {
        BLUETOOTH_PERMISSION_REFUSED,
        USB_PERMISSION_REFUSED,
        /** The chosen USB device is not a serial chip the driver library knows. */
        USB_NOT_SERIAL,
        /** The chosen USB device was unplugged meanwhile. */
        USB_GONE,
        HOST_MISSING,
        PORT_INVALID
    }

    /** What the controller asks of the screen. */
    public interface Host {
        boolean hasBluetoothPermission();

        /** Starts the system permission request; the answer comes to {@link #onBluetoothPermission}. */
        void requestBluetoothPermission();

        /** Replaces the rows of a list (empty list allowed). */
        void showRows(PickerTab tab, List<PickerRow> rows);

        /** Shows the list's empty state; null hides it. */
        void showEmpty(PickerTab tab, Empty reason);

        /** The USB tab's count line. */
        void showUsbSummary(int attached, int usable);

        /** Fills the network form with the saved address. */
        void showNetwork(String host, int port);

        void showNotice(Notice notice);

        /** Ends the picker with this result. */
        void deliver(PickerResult result);
    }

    /** The system's per-device USB permission. */
    public interface UsbAccess {
        /** Receives the user's answer, on the main thread. */
        interface Answer {
            void onAnswer(boolean granted);
        }

        boolean hasPermission(DeviceSource.Attached device);

        void requestPermission(DeviceSource.Attached device, Answer answer);
    }

    private final Host host;
    private final DeviceSource source;
    private final UsbAccess usb;
    private final PickerSettings settings;
    private final Executor background;
    private final Executor main;

    private PickerTab tab = PickerTab.BLUETOOTH;
    private boolean bluetoothRequestPending;
    private boolean bluetoothRefused;
    private final Map<String, DeviceSource.Attached> usbByName = new HashMap<>();
    /** The plugged-in device to choose at the next USB listing, or null. */
    private String usbToChoose;
    private boolean finished;

    public AdapterPickerController(Host host, DeviceSource source, UsbAccess usb, PickerSettings settings,
            Executor background, Executor main) {
        this.host = host;
        this.source = source;
        this.usb = usb;
        this.settings = settings;
        this.background = background;
        this.main = main;
    }

    /** The tab on screen. */
    public PickerTab tab() {
        return tab;
    }

    /**
     * Starts the picker as the screen that opened it asked (ui-spec 3.1, 3.7): on the tab the
     * request names. A request for a USB adapter that was just plugged in also chooses that
     * device once, at the first listing, as if its row had been tapped: the system's USB
     * permission is asked when it is missing, and the result is returned when it is held. A
     * device that is gone by then, or is no serial adapter, gets the usual notice and the USB
     * tab stays open.
     */
    public void open(PickerRequest request) {
        usbToChoose = request.usbDevice();
        show(request.tab());
    }

    /** Switches to a tab and (re)loads what it lists. */
    public void show(PickerTab newTab) {
        tab = newTab;
        switch (newTab) {
            case BLUETOOTH:
                loadBluetooth();
                break;
            case USB:
                refreshUsb();
                break;
            case NETWORK:
                host.showNetwork(settings.networkHost(), settings.networkPort());
                break;
        }
    }

    /**
     * The picker is in front again, for example after a visit to the system's Bluetooth
     * settings or the app's permission page: reads what the tab on screen lists again
     * (ui-spec 3.7). The Bluetooth tab reads permission, adapter state and paired devices;
     * the USB tab lists the attached devices. The network form is left as typed. Coming back
     * never starts a permission request: that stays with the first visit and the grant button.
     */
    public void resume() {
        if (tab == PickerTab.BLUETOOTH) {
            loadBluetooth(false);
        } else if (tab == PickerTab.USB) {
            refreshUsb();
        }
    }

    // ---- Bluetooth -------------------------------------------------------------------------

    /** Lists the paired devices, the last-used adapter first. */
    public void loadBluetooth() {
        loadBluetooth(true);
    }

    private void loadBluetooth(boolean mayAsk) {
        if (!host.hasBluetoothPermission()) {
            host.showRows(PickerTab.BLUETOOTH, Collections.<PickerRow>emptyList());
            host.showEmpty(PickerTab.BLUETOOTH, Empty.NO_PERMISSION);
            if (mayAsk && !bluetoothRefused && !bluetoothRequestPending) {
                askBluetoothPermission();
            }
            return;
        }
        if (!source.bluetoothReady()) {
            host.showRows(PickerTab.BLUETOOTH, Collections.<PickerRow>emptyList());
            host.showEmpty(PickerTab.BLUETOOTH, Empty.BLUETOOTH_OFF);
            return;
        }
        List<DeviceSource.Paired> paired;
        try {
            paired = source.pairedDevices();
        } catch (SecurityException revoked) {
            host.showRows(PickerTab.BLUETOOTH, Collections.<PickerRow>emptyList());
            host.showEmpty(PickerTab.BLUETOOTH, Empty.NO_PERMISSION);
            return;
        }
        List<PickerRow> rows = bluetoothRows(paired);
        host.showRows(PickerTab.BLUETOOTH, rows);
        host.showEmpty(PickerTab.BLUETOOTH, rows.isEmpty() ? Empty.NONE_PAIRED : null);
    }

    private List<PickerRow> bluetoothRows(List<DeviceSource.Paired> paired) {
        String last = settings.lastBluetoothAddress();
        List<PickerRow> first = new ArrayList<>(1);
        List<PickerRow> rest = new ArrayList<>(paired.size());
        for (DeviceSource.Paired p : paired) {
            if (p == null || p.address == null) {
                continue;
            }
            boolean isLast = p.address.equalsIgnoreCase(last == null ? "" : last);
            PickerRow row = PickerRow.bluetooth(p, settings.nickname(p.address), isLast);
            (isLast ? first : rest).add(row);
        }
        first.addAll(rest);
        return first;
    }

    /** The empty state's "grant" button, and the first visit without permission. */
    public void askBluetoothPermission() {
        bluetoothRequestPending = true;
        host.requestBluetoothPermission();
    }

    /** The answer to {@link Host#requestBluetoothPermission()}. */
    public void onBluetoothPermission(boolean granted) {
        bluetoothRequestPending = false;
        bluetoothRefused = !granted;
        if (!granted) {
            host.showNotice(Notice.BLUETOOTH_PERMISSION_REFUSED);
            host.showEmpty(PickerTab.BLUETOOTH, Empty.NO_PERMISSION);
            return;
        }
        if (tab == PickerTab.BLUETOOTH) {
            loadBluetooth();
        }
    }

    /** Connect to a paired adapter. Without Bluetooth permission nothing is returned. */
    public void chooseBluetooth(String address) {
        if (address == null || finished) {
            return;
        }
        if (!host.hasBluetoothPermission()) {
            host.showNotice(Notice.BLUETOOTH_PERMISSION_REFUSED);
            return;
        }
        finish(PickerResult.bluetooth(address));
    }

    /** Saves or (blank) clears a nickname and redraws the list. */
    public void rename(String address, String nickname) {
        settings.setNickname(address, nickname);
        if (tab == PickerTab.BLUETOOTH) {
            loadBluetooth();
        }
    }

    // ---- USB -------------------------------------------------------------------------------

    /** Lists the attached USB devices again, off the main thread. */
    public void refreshUsb() {
        background.execute(() -> {
            final List<DeviceSource.Attached> found = source.attachedUsb();
            main.execute(() -> onUsbListed(found));
        });
    }

    private void onUsbListed(List<DeviceSource.Attached> found) {
        usbByName.clear();
        List<PickerRow> usable = new ArrayList<>();
        List<PickerRow> other = new ArrayList<>();
        for (DeviceSource.Attached a : found) {
            if (a == null || a.deviceName == null) {
                continue;
            }
            usbByName.put(a.deviceName, a);
            PickerRow row = PickerRow.usb(a);
            (row.usable() ? usable : other).add(row);
        }
        int usableCount = usable.size();
        usable.addAll(other);
        host.showRows(PickerTab.USB, usable);
        host.showUsbSummary(usable.size(), usableCount);
        host.showEmpty(PickerTab.USB, usable.isEmpty() ? Empty.NO_USB : null);

        // One listing answers the request; a user who left the USB tab meanwhile chooses alone.
        String wanted = usbToChoose;
        usbToChoose = null;
        if (wanted != null && tab == PickerTab.USB) {
            chooseUsb(wanted);
        }
    }

    /**
     * Connect to a USB adapter. The system's USB permission is asked first when the app does
     * not hold it; the result is returned only once it is granted (ui-spec 3.7).
     */
    public void chooseUsb(String deviceName) {
        if (finished) {
            return;
        }
        final DeviceSource.Attached device = usbByName.get(deviceName);
        if (device == null) {
            host.showNotice(Notice.USB_GONE);
            return;
        }
        if (device.port == null) {
            host.showNotice(Notice.USB_NOT_SERIAL);
            return;
        }
        if (usb.hasPermission(device)) {
            finish(PickerResult.usb(device.deviceName, device.port));
            return;
        }
        usb.requestPermission(device, granted -> {
            if (finished) {
                return;
            }
            if (granted) {
                finish(PickerResult.usb(device.deviceName, device.port));
            } else {
                host.showNotice(Notice.USB_PERMISSION_REFUSED);
            }
        });
    }

    // ---- Network and demo ------------------------------------------------------------------

    /** Validates and saves the address, then returns it. */
    public void connectNetwork(String hostText, String portText) {
        if (finished) {
            return;
        }
        String address = hostText == null ? "" : hostText.trim();
        if (address.isEmpty() || address.indexOf(' ') >= 0) {
            host.showNotice(Notice.HOST_MISSING);
            return;
        }
        int port = parsePort(portText);
        if (port < 0) {
            host.showNotice(Notice.PORT_INVALID);
            return;
        }
        settings.saveNetwork(address, port);
        finish(PickerResult.network(address, port));
    }

    /** A TCP port 1-65535, or -1. */
    static int parsePort(String text) {
        if (text == null) {
            return -1;
        }
        String t = text.trim();
        if (t.isEmpty() || t.length() > 5) {
            return -1;
        }
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) < '0' || t.charAt(i) > '9') {
                return -1;
            }
        }
        int p = Integer.parseInt(t);
        return p >= 1 && p <= 65535 ? p : -1;
    }

    /** Use the demo source instead of an adapter. */
    public void chooseDemo() {
        if (!finished) {
            finish(PickerResult.demo());
        }
    }

    private void finish(PickerResult result) {
        finished = true;
        host.deliver(result);
    }
}
