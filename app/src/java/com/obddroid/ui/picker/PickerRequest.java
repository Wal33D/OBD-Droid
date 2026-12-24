package com.obddroid.ui.picker;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the screen that opens the picker asks it to start with (ui-spec 3.1 "Reached from",
 * 3.7). Opened without a request, the picker starts on the Bluetooth tab and waits for the
 * user. Opened for a USB adapter that was just plugged in, it starts on the USB tab and
 * chooses that device as soon as it is listed, so accepting the offer connects to it.
 *
 * <p>The request travels as string extras of the intent that starts the picker.
 */
public final class PickerRequest {

    /** Launch extra: the name of the {@link PickerTab} to start on. */
    public static final String EXTRA_START_TAB = "picker_start_tab";
    /** Launch extra: the system's name of the USB device to choose once it is listed. */
    public static final String EXTRA_CHOOSE_USB = "picker_choose_usb";

    private final PickerTab tab;
    private final String usbDevice;

    private PickerRequest(PickerTab tab, String usbDevice) {
        this.tab = tab;
        this.usbDevice = usbDevice;
    }

    /** The picker as the connect icon opens it: the Bluetooth tab, nothing chosen. */
    public static PickerRequest usual() {
        return new PickerRequest(PickerTab.BLUETOOTH, null);
    }

    /**
     * The picker for a USB adapter that was just plugged in.
     *
     * @param deviceName the system's name for the USB device; null or blank when the attach
     *                   did not say which device it was, and then only the USB tab is opened
     */
    public static PickerRequest attachedUsb(String deviceName) {
        boolean named = deviceName != null && !deviceName.trim().isEmpty();
        return new PickerRequest(PickerTab.USB, named ? deviceName : null);
    }

    /**
     * Reads the request back from the extras the picker was started with.
     *
     * @param startTab  the value of {@link #EXTRA_START_TAB}, or null
     * @param chooseUsb the value of {@link #EXTRA_CHOOSE_USB}, or null
     * @param restored  true when the system creates the picker again from saved state (a
     *                  configuration change, a return after the process was killed). It hands
     *                  the new screen the same extras; the device was chosen for the user once
     *                  already, so only the tab is kept
     */
    public static PickerRequest fromExtras(String startTab, String chooseUsb, boolean restored) {
        PickerTab tab = PickerTab.BLUETOOTH;
        for (PickerTab known : PickerTab.values()) {
            if (known.name().equals(startTab)) {
                tab = known;
            }
        }
        if (tab != PickerTab.USB) {
            return new PickerRequest(tab, null);
        }
        return restored ? new PickerRequest(tab, null) : attachedUsb(chooseUsb);
    }

    /** The tab to start on. */
    public PickerTab tab() {
        return tab;
    }

    /** The USB device to choose once it is listed, or null to wait for the user. */
    public String usbDevice() {
        return usbDevice;
    }

    /** The extras to start the picker with, in a stable order; empty for the usual picker. */
    public Map<String, String> extras() {
        Map<String, String> m = new LinkedHashMap<>();
        if (tab != PickerTab.BLUETOOTH) {
            m.put(EXTRA_START_TAB, tab.name());
        }
        if (usbDevice != null) {
            m.put(EXTRA_CHOOSE_USB, usbDevice);
        }
        return Collections.unmodifiableMap(m);
    }

    @Override
    public String toString() {
        return "PickerRequest" + extras();
    }
}
