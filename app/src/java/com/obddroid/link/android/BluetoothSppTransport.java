package com.obddroid.link.android;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.os.Build;

import com.obddroid.link.VehicleLink;
import com.obddroid.link.transport.PumpedTransport;
import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.util.UUID;

/**
 * Bluetooth Classic transport (spec 3.1): an RFCOMM socket to the Serial Port service, secure
 * first and, if that fails, once more insecure (many clone adapters cannot pair with MITM
 * protection). The secure socket is always the first try. The adapter picker's secure Bluetooth
 * switch only decides whether the insecure retry is allowed: switched off (the default) it is,
 * switched on the secure socket is the only try. A read of -1 or an {@link IOException}
 * afterwards means the link is lost.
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
     * @param secureOnly true to try the secure socket only (the user's choice in the adapter
     *     picker), false to retry once with an insecure socket when the secure one fails
     * @throws IOException if no socket that was tried connects, or a permission is missing
     */
    public static Transport open(BluetoothAdapter adapter, BluetoothDevice device, boolean secureOnly)
            throws IOException {
        return open(adapter, device, secureOnly, new PendingSocket());
    }

    /**
     * As {@link #open(BluetoothAdapter, BluetoothDevice, boolean)}, for a link that may give the
     * connection up while it opens: closing the socket aborts its connect().
     */
    public static VehicleLink.TransportOpener opener(BluetoothAdapter adapter, BluetoothDevice device,
            boolean secureOnly) {
        PendingSocket pending = new PendingSocket();
        return new VehicleLink.TransportOpener() {
            @Override
            public Transport open() throws IOException {
                return BluetoothSppTransport.open(adapter, device, secureOnly, pending);
            }

            @Override
            public void cancel() {
                pending.cancel();
            }
        };
    }

    @SuppressLint("MissingPermission") // the caller holds requiredPermissions(); SecurityException is handled
    private static Transport open(BluetoothAdapter adapter, BluetoothDevice device, boolean secureOnly,
            PendingSocket pending) throws IOException {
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
        BluetoothSocket socket = connectInOrder(secureOnly, secure -> connect(device, secure, pending));
        return PumpedTransport.ofStreams(socket.getInputStream(), socket.getOutputStream(), socket,
                "obd-bluetooth-pump");
    }

    /** One try at connecting a socket, secure or insecure. */
    interface Attempt<T> {
        T connect(boolean secure) throws IOException;
    }

    /**
     * Tries the secure socket first (spec 3.1). If it fails, the insecure socket gets one try,
     * unless {@code secureOnly} forbids it: then the secure socket is the only try.
     *
     * @throws IOException naming the failure of every socket that was tried, if none connects
     */
    static <T> T connectInOrder(boolean secureOnly, Attempt<T> attempt) throws IOException {
        try {
            return attempt.connect(true);
        } catch (IOException secureFailure) {
            if (secureOnly) {
                throw new IOException("Bluetooth connection failed (secure: " + secureFailure.getMessage()
                        + "; insecure: not tried, the adapter is set to secure only)", secureFailure);
            }
            try {
                return attempt.connect(false); // fails at once if cancelled
            } catch (IOException insecureFailure) {
                IOException e = new IOException("Bluetooth connection failed (secure: " + secureFailure.getMessage()
                        + "; insecure: " + insecureFailure.getMessage() + ")", insecureFailure);
                e.addSuppressed(secureFailure);
                throw e;
            }
        }
    }

    @SuppressLint("MissingPermission") // SecurityException becomes an IOException below
    private static BluetoothSocket connect(BluetoothDevice device, boolean secure, PendingSocket pending)
            throws IOException {
        BluetoothSocket socket = null;
        try {
            socket = secure ? device.createRfcommSocketToServiceRecord(SPP_UUID)
                    : device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
            pending.connecting(socket);
            socket.connect();
            pending.connected();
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
