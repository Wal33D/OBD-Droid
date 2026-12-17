package com.obddroid.ui.picker;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link DeviceSource} over the phone's Bluetooth and USB services. The USB side asks
 * usb-serial-for-android's default prober which attached devices it has a driver for; the
 * first port of a recognised device is the one offered (OBD adapters have one).
 */
public final class AndroidDeviceSource implements DeviceSource {

    private final Context context;

    public AndroidDeviceSource(Context context) {
        this.context = context.getApplicationContext();
    }

    private BluetoothAdapter radio() {
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        return bm == null ? null : bm.getAdapter();
    }

    @Override
    public boolean bluetoothReady() {
        BluetoothAdapter radio = radio();
        return radio != null && radio.isEnabled();
    }

    @SuppressLint("MissingPermission") // the controller checks the permission first
    @Override
    public List<Paired> pairedDevices() {
        BluetoothAdapter radio = radio();
        List<Paired> out = new ArrayList<>();
        if (radio == null) {
            return out;
        }
        Collection<BluetoothDevice> bonded = radio.getBondedDevices();
        if (bonded == null) {
            return out;
        }
        for (BluetoothDevice d : bonded) {
            out.add(new Paired(d.getName(), d.getAddress()));
        }
        return out;
    }

    /** Stops a running Bluetooth discovery, which slows a new connection down. */
    @SuppressLint("MissingPermission")
    public void stopDiscovery() {
        BluetoothAdapter radio = radio();
        if (radio == null) {
            return;
        }
        try {
            if (radio.isDiscovering()) {
                radio.cancelDiscovery();
            }
        } catch (SecurityException ignored) {
            // without scan permission there is no discovery of ours to stop
        }
    }

    @Override
    public List<Attached> attachedUsb() {
        List<Attached> out = new ArrayList<>();
        UsbManager manager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (manager == null) {
            return out;
        }
        Map<String, UsbSerialPort> recognised = new HashMap<>();
        for (UsbSerialDriver driver : UsbSerialProber.getDefaultProber().findAllDrivers(manager)) {
            List<UsbSerialPort> ports = driver.getPorts();
            if (!ports.isEmpty()) {
                recognised.put(driver.getDevice().getDeviceName(), ports.get(0));
            }
        }
        for (UsbDevice d : manager.getDeviceList().values()) {
            out.add(new Attached(d.getDeviceName(), d.getVendorId(), d.getProductId(), productName(d),
                    recognised.get(d.getDeviceName())));
        }
        return out;
    }

    private static String productName(UsbDevice d) {
        try {
            return d.getProductName();
        } catch (RuntimeException unreadable) {
            return null;
        }
    }
}
