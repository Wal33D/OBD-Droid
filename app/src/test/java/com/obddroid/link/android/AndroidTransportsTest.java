package com.obddroid.link.android;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

/**
 * Construction checks of the Android transports (docs/rewrite/PLAN.md 3.4: thin, no JVM tests
 * beyond construction; the owner's bench run covers them). Nothing here opens Bluetooth, USB or
 * a socket (spec 12).
 */
public class AndroidTransportsTest {

    @Test
    public void sppServiceUuid() {
        assertEquals("00001101-0000-1000-8000-00805f9b34fb", BluetoothSppTransport.SPP_UUID.toString());
    }

    @Test
    public void bluetoothPermissionsPerRelease() {
        assertArrayEquals(new String[] {"android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN"},
                BluetoothSppTransport.requiredPermissions(31));
        assertArrayEquals(new String[] {"android.permission.ACCESS_FINE_LOCATION"},
                BluetoothSppTransport.requiredPermissions(30));
    }

    @Test
    public void tcpDefaultsAndValidation() {
        assertEquals(5_000, TcpTransport.CONNECT_TIMEOUT_MILLIS);
        assertEquals("192.168.0.10", TcpTransport.DEFAULT_HOST);
        assertEquals(35000, TcpTransport.DEFAULT_PORT);
        TcpTransport.validate("192.168.0.10", 35000);
        for (Object[] bad : new Object[][] {{null, 35000}, {" ", 35000}, {"h", 0}, {"h", 65536}}) {
            try {
                TcpTransport.validate((String) bad[0], (Integer) bad[1]);
                fail("accepted " + bad[0] + ":" + bad[1]);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
        assertEquals("tcp:192.168.0.10:35000", TcpTransport.adapterId(" 192.168.0.10 ", 35000));
    }

    @Test
    public void usbAdapterId() {
        assertEquals("usb:0403:6001:A50285BI", UsbSerialTransport.adapterId(0x0403, 0x6001, "A50285BI"));
        assertEquals("usb:1a86:7523", UsbSerialTransport.adapterId(0x1A86, 0x7523, null));
    }
}
