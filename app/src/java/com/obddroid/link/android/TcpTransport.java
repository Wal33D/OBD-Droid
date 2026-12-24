package com.obddroid.link.android;

import com.obddroid.link.VehicleLink;
import com.obddroid.link.transport.PumpedTransport;
import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

import javax.net.SocketFactory;

/**
 * Wi-Fi transport (spec 3.4): plain TCP to a user-supplied host and port, with a 5 s connect
 * timeout. A read of -1 means the link is lost.
 *
 * <p>An adapter's Wi-Fi network has no internet, so Android may route a plain socket over mobile
 * data instead. Pass the Wi-Fi network's socket factory ({@code Network.getSocketFactory()}) to
 * keep the connection on the adapter's network. Opening blocks: call it on the link's I/O thread.
 */
public final class TcpTransport {

    /** Connect timeout (spec 3.4). */
    public static final int CONNECT_TIMEOUT_MILLIS = 5_000;
    /** The address adapter manuals commonly default to. */
    public static final String DEFAULT_HOST = "192.168.0.10";
    public static final int DEFAULT_PORT = 35000;

    private TcpTransport() {
    }

    /** Checks a user-supplied address without connecting. */
    public static void validate(String host, int port) {
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("no host");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port out of range: " + port);
        }
    }

    /** Connects with the default socket factory. */
    public static Transport open(String host, int port) throws IOException {
        return open(SocketFactory.getDefault(), host, port);
    }

    /**
     * Connects through {@code factory}, for example the Wi-Fi network's.
     *
     * @throws IOException if the connection fails or times out
     */
    public static Transport open(SocketFactory factory, String host, int port) throws IOException {
        return open(factory, host, port, new PendingSocket());
    }

    /** As {@link #open(String, int)}, for a link that may give the connection up while it opens. */
    public static VehicleLink.TransportOpener opener(String host, int port) {
        PendingSocket pending = new PendingSocket();
        return new VehicleLink.TransportOpener() {
            @Override
            public Transport open() throws IOException {
                return TcpTransport.open(SocketFactory.getDefault(), host, port, pending);
            }

            @Override
            public void cancel() {
                pending.cancel();
            }
        };
    }

    private static Transport open(SocketFactory factory, String host, int port, PendingSocket pending)
            throws IOException {
        validate(host, port);
        Socket socket = factory.createSocket();
        try {
            pending.connecting(socket);
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host.trim(), port), CONNECT_TIMEOUT_MILLIS);
            pending.connected();
        } catch (IOException | RuntimeException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // already failing
            }
            throw e;
        }
        return PumpedTransport.ofStreams(socket.getInputStream(), socket.getOutputStream(), socket, "obd-tcp-pump");
    }

    /** A name for the supported-PID cache when the vehicle has no VIN. */
    public static String adapterId(String host, int port) {
        return "tcp:" + host.trim() + ":" + port;
    }
}
