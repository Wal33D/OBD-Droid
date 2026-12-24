package com.obddroid.link.android;

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import javax.net.SocketFactory;

/**
 * Finds the Wi-Fi network an adapter is on. Android routes a plain socket over its default network,
 * which is mobile data while the Wi-Fi has no internet; a socket from the Wi-Fi network's own
 * factory stays on the Wi-Fi.
 */
public final class WifiNetwork {

    private static final Logger log = Logger.getLogger("WifiNetwork");

    private WifiNetwork() {
    }

    /**
     * The socket factory of the Wi-Fi network the phone is on now, or the default one without Wi-Fi.
     * Ask again for each connection: joining a network again makes a new one.
     *
     * @param manager null (unit tests) means no Wi-Fi
     */
    public static SocketFactory socketFactory(ConnectivityManager manager) {
        List<Candidate> candidates = new ArrayList<>();
        try {
            if (manager != null) {
                addNetworks(manager, candidates);
            }
        } catch (RuntimeException e) {
            // Some Android 11 builds throw a SecurityException here even with the permission.
            log.warning("networks unreadable, using the default one: " + e);
            candidates.clear();
        }
        return choose(candidates);
    }

    // Deprecated for watching networks, which a callback does better; this is a single look.
    @SuppressWarnings("deprecation")
    private static void addNetworks(ConnectivityManager manager, List<Candidate> candidates) {
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps != null) { // null: the network went away meanwhile
                candidates.add(new Candidate(network.getSocketFactory(),
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)));
            }
        }
    }

    /**
     * The Wi-Fi network's factory. A phone can be on two Wi-Fi networks at once: the one without
     * internet is then the adapter's.
     */
    static SocketFactory choose(List<Candidate> candidates) {
        Candidate chosen = null;
        for (Candidate c : candidates) {
            // A VPN running over Wi-Fi counts as Wi-Fi too, but does not lead to the adapter.
            if (c.wifi && !c.vpn && (chosen == null || (chosen.internet && !c.internet))) {
                chosen = c;
            }
        }
        return chosen != null ? chosen.factory : SocketFactory.getDefault();
    }

    /** A network, reduced to what the choice depends on. */
    static final class Candidate {
        final SocketFactory factory;
        final boolean wifi;
        final boolean vpn;
        /** Android has checked that the network reaches the internet. */
        final boolean internet;

        Candidate(SocketFactory factory, boolean wifi, boolean vpn, boolean internet) {
            this.factory = factory;
            this.wifi = wifi;
            this.vpn = vpn;
            this.internet = internet;
        }
    }
}
