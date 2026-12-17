package com.obddroid.ui.picker;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the picker hands back to the screen that opened it (ui-spec 3.1 "Connect", 3.7).
 *
 * <p>The extra names and the adapter type words are a contract with the caller and must not
 * change: {@code adapter_type} is one of BLUETOOTH, USB, NETWORK or DEMO; Bluetooth adds
 * {@code device_address}; network adds {@code network_ip} and {@code network_port}; USB adds
 * {@code usb_port} (the system's name for the USB device) and the opened driver port itself
 * travels out of band in {@link #usbPort()}, because a port object cannot go in an intent.
 */
public final class PickerResult {

    public static final String EXTRA_ADAPTER_TYPE = "adapter_type";
    /** The Bluetooth address, or {@link #DEMO_ADDRESS} for the demo. */
    public static final String EXTRA_DEVICE_ADDRESS =
            "device_address";
    public static final String EXTRA_NETWORK_IP = "network_ip";
    public static final String EXTRA_NETWORK_PORT = "network_port";
    public static final String EXTRA_USB_PORT = "usb_port";

    public static final String TYPE_BLUETOOTH = "BLUETOOTH";
    public static final String TYPE_USB = "USB";
    public static final String TYPE_NETWORK = "NETWORK";
    public static final String TYPE_DEMO = "DEMO";

    /** The address the demo result carries, as callers already expect. */
    public static final String DEMO_ADDRESS = "DEMO_MODE";

    private final String adapterType;
    private final Map<String, Object> extras;
    private final Object usbPort;

    private PickerResult(String adapterType, Map<String, Object> extras, Object usbPort) {
        this.adapterType = adapterType;
        this.extras = Collections.unmodifiableMap(extras);
        this.usbPort = usbPort;
    }

    /** A paired Bluetooth adapter, by its hardware address. */
    public static PickerResult bluetooth(String address) {
        Map<String, Object> m = start(TYPE_BLUETOOTH);
        m.put(EXTRA_DEVICE_ADDRESS, address);
        return new PickerResult(TYPE_BLUETOOTH, m, null);
    }

    /**
     * A USB serial adapter.
     *
     * @param deviceName the system's name for the USB device
     * @param port       the driver port to open, passed on to the caller unchanged
     */
    public static PickerResult usb(String deviceName, Object port) {
        Map<String, Object> m = start(TYPE_USB);
        m.put(EXTRA_USB_PORT, deviceName);
        return new PickerResult(TYPE_USB, m, port);
    }

    /** A Wi-Fi adapter at this host and TCP port. */
    public static PickerResult network(String host, int port) {
        Map<String, Object> m = start(TYPE_NETWORK);
        m.put(EXTRA_NETWORK_IP, host);
        m.put(EXTRA_NETWORK_PORT, port);
        return new PickerResult(TYPE_NETWORK, m, null);
    }

    /** The built-in demo source instead of an adapter. */
    public static PickerResult demo() {
        Map<String, Object> m = start(TYPE_DEMO);
        m.put(EXTRA_DEVICE_ADDRESS, DEMO_ADDRESS);
        return new PickerResult(TYPE_DEMO, m, null);
    }

    private static Map<String, Object> start(String type) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(EXTRA_ADAPTER_TYPE, type);
        return m;
    }

    public String adapterType() {
        return adapterType;
    }

    /** Every extra, in a stable order; values are String or Integer. */
    public Map<String, Object> extras() {
        return extras;
    }

    /** The USB driver port for a USB result, else null. */
    public Object usbPort() {
        return usbPort;
    }

    @Override
    public String toString() {
        return "PickerResult" + extras;
    }
}
