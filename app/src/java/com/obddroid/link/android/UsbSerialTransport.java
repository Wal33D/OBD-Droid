package com.obddroid.link.android;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.obddroid.link.Clock;
import com.obddroid.link.transport.BaudProbe;
import com.obddroid.link.transport.PumpedTransport;
import com.obddroid.link.transport.Transport;

import java.io.IOException;

/**
 * USB serial transport (spec 3.3) through usb-serial-for-android (MIT): FTDI, CP210x, CH34x,
 * PL2303 and CDC-ACM bridges. The line is 8-N-1 at 38400 baud [ELM327 default]; if no prompt
 * arrives there, 9600 and 115200 are tried ({@link BaudProbe}). A speed the user chose is tried
 * before all three.
 *
 * <p>The app must already hold USB permission for the device. Opening blocks for up to a few
 * seconds while probing: call it on the link's I/O thread.
 */
public final class UsbSerialTransport {

    /** How long one pump read waits before checking for close. */
    static final int READ_SLICE_MILLIS = 200;
    static final int WRITE_TIMEOUT_MILLIS = 1_000;

    private UsbSerialTransport() {
    }

    /**
     * Opens the first port of the device and finds its line speed.
     *
     * @param preferredBaud the line speed the user chose, tried first; 0 or less for none
     * @throws IOException if no driver matches, permission is missing, or the port fails
     */
    public static Transport open(UsbManager manager, UsbDevice device, Clock clock, int preferredBaud)
            throws IOException {
        UsbSerialDriver driver = UsbSerialProber.getDefaultProber().probeDevice(device);
        if (driver == null || driver.getPorts().isEmpty()) {
            throw new IOException("no USB serial driver for this device");
        }
        UsbDeviceConnection connection = manager.openDevice(device);
        if (connection == null) {
            throw new IOException("USB permission missing or device gone");
        }
        final UsbSerialPort port = driver.getPorts().get(0);
        try {
            port.open(connection);
            setRate(port, BaudProbe.RATES[0]);
        } catch (IOException | RuntimeException e) {
            closeQuietly(port);
            connection.close();
            throw e;
        }
        PumpedTransport transport = PumpedTransport.start(new PumpedTransport.Channel() {
            @Override
            public int readBlocking(byte[] buffer) throws IOException {
                return port.read(buffer, READ_SLICE_MILLIS); // 0 on timeout: the pump calls again
            }

            @Override
            public void write(byte[] data) throws IOException {
                port.write(data, WRITE_TIMEOUT_MILLIS);
            }

            @Override
            public void close() throws IOException {
                port.close(); // also closes the connection
            }
        }, "obd-usb-pump");
        try {
            int rate = BaudProbe.find(transport, r -> setRate(port, r), clock, preferredBaud);
            if (rate < 0) {
                // No prompt at any speed: stay at the default and let initialisation report
                // "adapter not responding" (spec 4.2 step 2).
                setRate(port, BaudProbe.RATES[0]);
            }
        } catch (IOException | RuntimeException e) {
            try {
                transport.close();
            } catch (IOException ignored) {
                // already failing
            }
            throw e;
        }
        return transport;
    }

    /** A name for the supported-PID cache when the vehicle has no VIN. */
    public static String adapterId(int vendorId, int productId, String serialNumber) {
        return String.format(java.util.Locale.ROOT, "usb:%04x:%04x", vendorId, productId)
                + (serialNumber == null || serialNumber.isEmpty() ? "" : ":" + serialNumber);
    }

    private static void setRate(UsbSerialPort port, int rate) throws IOException {
        port.setParameters(rate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
    }

    private static void closeQuietly(UsbSerialPort port) {
        try {
            port.close();
        } catch (IOException | RuntimeException ignored) {
            // already failing
        }
    }
}
