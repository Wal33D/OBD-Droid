package com.obddroid.ui.picker;

import java.util.List;

/**
 * Where the picker's rows come from. The app's implementation asks the Bluetooth and USB
 * services ({@link AndroidDeviceSource}); tests pass a fake, so no radio or cable is needed.
 */
public interface DeviceSource {

    /** One paired Bluetooth device. */
    final class Paired {
        public final String name;
        public final String address;

        /** @param name the name the device reports, or null when it reports none */
        public Paired(String name, String address) {
            this.name = name;
            this.address = address;
        }
    }

    /** One attached USB device. */
    final class Attached {
        public final String deviceName;
        public final int vendorId;
        public final int productId;
        public final String productName;
        /** The serial driver's port when usb-serial-for-android recognises the chip, else null. */
        public final Object port;

        public Attached(String deviceName, int vendorId, int productId, String productName, Object port) {
            this.deviceName = deviceName;
            this.vendorId = vendorId;
            this.productId = productId;
            this.productName = productName;
            this.port = port;
        }
    }

    /** True when the phone has Bluetooth and it is switched on. */
    boolean bluetoothReady();

    /**
     * The paired devices, in the order the system lists them.
     *
     * @throws SecurityException when the Bluetooth permission was taken away meanwhile
     */
    List<Paired> pairedDevices();

    /** Every attached USB device, recognised or not. Called off the main thread. */
    List<Attached> attachedUsb();
}
