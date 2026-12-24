package com.obddroid.link.android;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import com.obddroid.link.VehicleLink;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.SocketFactory;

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

    /** Records which kind of socket each try asked for; the kinds in {@code failing} do not connect. */
    private static BluetoothSppTransport.Attempt<String> sockets(List<Boolean> asked, Boolean... failing) {
        return secure -> {
            asked.add(secure);
            if (Arrays.asList(failing).contains(secure)) {
                throw new IOException(secure ? "no bond" : "refused");
            }
            return secure ? "secure socket" : "insecure socket";
        };
    }

    @Test
    public void theSecureBluetoothSocketIsTriedFirstInBothSwitchPositions() throws IOException {
        // Spec 3.1, obd-6k1: secure first whatever the picker's secure switch says.
        for (boolean secureOnly : new boolean[] {false, true}) {
            List<Boolean> asked = new ArrayList<>();
            assertEquals("secure socket", BluetoothSppTransport.connectInOrder(secureOnly, sockets(asked)));
            assertEquals("secureOnly=" + secureOnly, Collections.singletonList(true), asked);
        }
    }

    @Test
    public void withTheSwitchOffAFailedSecureSocketIsRetriedOnceInsecure() throws IOException {
        // Spec 3.1: the default. Many clone adapters cannot pair with MITM protection.
        List<Boolean> asked = new ArrayList<>();
        assertEquals("insecure socket", BluetoothSppTransport.connectInOrder(false, sockets(asked, true)));
        assertEquals(Arrays.asList(true, false), asked);
    }

    @Test
    public void withTheSwitchOnAFailedSecureSocketIsNotRetriedInsecure() {
        // obd-6k1: switched on means secure only, even though the insecure socket would connect.
        List<Boolean> asked = new ArrayList<>();
        try {
            BluetoothSppTransport.connectInOrder(true, sockets(asked, true));
            fail("connected");
        } catch (IOException e) {
            assertEquals("Bluetooth connection failed (secure: no bond; insecure: not tried, "
                    + "the adapter is set to secure only)", e.getMessage());
            assertEquals("no bond", e.getCause().getMessage());
            assertEquals(0, e.getSuppressed().length);
        }
        assertEquals(Collections.singletonList(true), asked);
    }

    @Test
    public void whenNeitherBluetoothSocketConnectsBothFailuresAreNamed() {
        List<Boolean> asked = new ArrayList<>();
        try {
            BluetoothSppTransport.connectInOrder(false, sockets(asked, true, false));
            fail("connected");
        } catch (IOException e) {
            assertEquals("Bluetooth connection failed (secure: no bond; insecure: refused)", e.getMessage());
            // The last failure is the cause, the first one is kept beside it.
            assertEquals("refused", e.getCause().getMessage());
            assertEquals("no bond", e.getSuppressed()[0].getMessage());
        }
        assertEquals(Arrays.asList(true, false), asked);
    }

    @Test
    public void cancellingClosesTheSocketBeingConnected() throws IOException {
        AtomicInteger closed = new AtomicInteger();
        PendingSocket pending = new PendingSocket();
        pending.connecting(closed::incrementAndGet);
        pending.cancel();
        assertEquals(1, closed.get());
        // connect() may have succeeded at that very moment, and Bluetooth tries a second socket.
        assertRefused(pending::connected);
        assertRefused(() -> pending.connecting(closed::incrementAndGet));
        assertEquals(1, closed.get());
    }

    @Test
    public void aConnectedSocketBelongsToTheTransport() throws IOException {
        AtomicInteger closed = new AtomicInteger();
        PendingSocket pending = new PendingSocket();
        pending.connecting(closed::incrementAndGet);
        pending.connected();
        pending.cancel();
        assertEquals(0, closed.get());
    }

    @Test
    public void tcpConnectsThroughTheNetworkGiven() throws IOException {
        FakeNetwork wifi = new FakeNetwork();
        AtomicInteger asked = new AtomicInteger();
        VehicleLink.TransportOpener opener = TcpTransport.opener(() -> {
            asked.incrementAndGet();
            return wifi;
        }, " 192.168.0.10 ", 35000);
        assertEquals("the network is looked up when the connection opens", 0, asked.get());
        opener.open().close();
        assertEquals(1, asked.get());
        assertEquals(Collections.singletonList("192.168.0.10:35000 in 5000 ms"), wifi.connections);
    }

    @Test
    public void wifiIsChosenOverTheDefaultNetwork() {
        SocketFactory mobile = new FakeNetwork();
        SocketFactory wifi = new FakeNetwork();
        assertSame(wifi, WifiNetwork.choose(Arrays.asList(
                new WifiNetwork.Candidate(mobile, false, false, true),
                new WifiNetwork.Candidate(wifi, true, false, false))));
        // An adapter that joined the home network: that Wi-Fi has internet.
        assertSame(wifi, WifiNetwork.choose(Arrays.asList(
                new WifiNetwork.Candidate(mobile, false, false, true),
                new WifiNetwork.Candidate(wifi, true, false, true))));
    }

    @Test
    public void ofTwoWifiNetworksTheOneWithoutInternetIsTheAdapters() {
        WifiNetwork.Candidate home = new WifiNetwork.Candidate(new FakeNetwork(), true, false, true);
        WifiNetwork.Candidate adapter = new WifiNetwork.Candidate(new FakeNetwork(), true, false, false);
        assertSame(adapter.factory, WifiNetwork.choose(Arrays.asList(home, adapter)));
        assertSame(adapter.factory, WifiNetwork.choose(Arrays.asList(adapter, home)));
    }

    @Test
    public void aVpnOverWifiIsNotTheWifiNetwork() {
        WifiNetwork.Candidate vpn = new WifiNetwork.Candidate(new FakeNetwork(), true, true, false);
        WifiNetwork.Candidate wifi = new WifiNetwork.Candidate(new FakeNetwork(), true, false, true);
        assertSame(wifi.factory, WifiNetwork.choose(Arrays.asList(vpn, wifi)));
        assertSame(SocketFactory.getDefault(), WifiNetwork.choose(Collections.singletonList(vpn)));
    }

    @Test
    public void withoutWifiTheDefaultNetworkIsUsed() {
        assertSame(SocketFactory.getDefault(), WifiNetwork.choose(Collections.singletonList(
                new WifiNetwork.Candidate(new FakeNetwork(), false, false, true))));
        assertSame(SocketFactory.getDefault(), WifiNetwork.choose(Collections.emptyList()));
        assertSame(SocketFactory.getDefault(), WifiNetwork.socketFactory(null));
    }

    /** A network whose sockets only record where they were asked to connect. */
    private static final class FakeNetwork extends SocketFactory {
        final List<String> connections = new ArrayList<>();

        @Override
        public Socket createSocket() {
            return new Socket() {
                @Override
                public void setTcpNoDelay(boolean on) {
                    // no real socket
                }

                @Override
                public void connect(SocketAddress address, int timeoutMillis) {
                    InetSocketAddress to = (InetSocketAddress) address;
                    connections.add(to.getHostString() + ":" + to.getPort() + " in " + timeoutMillis + " ms");
                }

                @Override
                public InputStream getInputStream() {
                    return new ByteArrayInputStream(new byte[0]);
                }

                @Override
                public OutputStream getOutputStream() {
                    return new ByteArrayOutputStream();
                }
            };
        }

        @Override
        public Socket createSocket(String host, int port) {
            throw new AssertionError("connects without the timeout");
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
            throw new AssertionError("connects without the timeout");
        }

        @Override
        public Socket createSocket(InetAddress host, int port) {
            throw new AssertionError("connects without the timeout");
        }

        @Override
        public Socket createSocket(InetAddress host, int port, InetAddress localHost, int localPort) {
            throw new AssertionError("connects without the timeout");
        }
    }

    private interface Step {
        void run() throws IOException;
    }

    private static void assertRefused(Step step) {
        try {
            step.run();
            fail("went on after the cancel");
        } catch (IOException expected) {
            // ok
        }
    }

    @Test
    public void usbAdapterId() {
        assertEquals("usb:0403:6001:A50285BI", UsbSerialTransport.adapterId(0x0403, 0x6001, "A50285BI"));
        assertEquals("usb:1a86:7523", UsbSerialTransport.adapterId(0x1A86, 0x7523, null));
    }
}
