package com.obddroid.link.android;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.os.Build;

import com.obddroid.link.transport.PumpedTransport;
import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.util.UUID;

/**
 * Bluetooth Classic transport (spec 3.1): an RFCOMM socket to the Serial Port service, secure
 * first and, if that fails, once more insecure (many clone adapters cannot pair with MITM
 * protection). A read of -1 or an {@link IOException} afterwards means the link is lost.
 *
 * <p>Opening blocks for seconds: call {@link #open} on the link's I/O thread (for example from a
 * {@code VehicleLink.TransportOpener}), never on the main thread. The app must hold
 * {@link #requiredPermissions} first.
 */
public final class BluetoothSppTransport {

    /** The Serial Port Profile service UUID [SPP]. */
    public static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private BluetoothSppTransport() {
    }

    /**
     * The runtime permissions a connection needs on this Android release (spec 3.1):
     * {@code BLUETOOTH_CONNECT} and {@code BLUETOOTH_SCAN} from Android 12, location before.
     */
    @SuppressLint("InlinedApi") // sdkInt guards them; it is a parameter so tests can cover every release
    public static String[] requiredPermissions(int sdkInt) {
        if (sdkInt >= Build.VERSION_CODES.S) {
            return new String[] {Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN};
        }
        return new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
    }

    /**
     * Connects to the adapter.
     *
     * @param adapter the phone's Bluetooth adapter, used to stop a running discovery (which slows
     *     connecting); may be null
     * @throws IOException if neither the secure nor the insecure socket connects, or a permission
     *     is missing
     */
    @SuppressLint("MissingPermission") // the caller holds requiredPermissions(); SecurityException is handled
    public static Transport open(BluetoothAdapter adapter, BluetoothDevice device) throws IOException {
        if (device == null) {
            throw new IOException("no Bluetooth device");
        }
        try {
            if (adapter != null) {
                adapter.cancelDiscovery();
            }
        } catch (SecurityException e) {
            // BLUETOOTH_SCAN missing: connecting may be slower, but can still work.
        }
        BluetoothSocket socket;
        try {
            socket = connect(device, true);
        } catch (IOException secureFailure) {
            try {
                socket = connect(device, false);
            } catch (IOException insecureFailure) {
                IOException e = new IOException("Bluetooth connection failed (secure: " + secureFailure.getMessage()
                        + "; insecure: " + insecureFailure.getMessage() + ")", insecureFailure);
                e.addSuppressed(secureFailure);
                throw e;
            }
        }
        return PumpedTransport.ofStreams(socket.getInputStream(), socket.getOutputStream(), socket,
                "obd-bluetooth-pump");
    }

    @SuppressLint("MissingPermission") // SecurityException becomes an IOException below
    private static BluetoothSocket connect(BluetoothDevice device, boolean secure) throws IOException {
        BluetoothSocket socket = null;
        try {
            socket = secure ? device.createRfcommSocketToServiceRecord(SPP_UUID)
                    : device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
            socket.connect();
            return socket;
        } catch (SecurityException e) {
            closeQuietly(socket);
            throw new IOException("Bluetooth permission missing: " + e.getMessage(), e);
        } catch (IOException e) {
            closeQuietly(socket);
            throw e;
        }
    }

    private static void closeQuietly(BluetoothSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // already failing
            }
        }
    }
}
