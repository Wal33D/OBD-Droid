package com.obddroid.features.vehiclehistory.data;

import com.obddroid.BuildConfig;

import java.util.Locale;

/**
 * Whether this build offers Vehicle History, and where its proxy is (review P-6).
 * <p>
 * Vehicle History needs a server-side proxy to a licensed history provider; the proxy keeps the
 * provider's credentials, so the app sends no key. A build without {@code VEHICLE_HISTORY_PROXY_URL}
 * (every release build until a provider is licensed) must not show the feature anywhere: the
 * dashboard card, the CoPilot {@code open_screen} target, the Open Recalls tab and the screen itself
 * all ask {@link #isAvailable()} first.
 */
public final class VehicleHistoryConfig {

    private static final String HTTPS = "https://";

    private VehicleHistoryConfig() {
        // static only
    }

    /** True when this build has a usable proxy URL. */
    public static boolean isAvailable() {
        return isUsableProxyUrl(BuildConfig.VEHICLE_HISTORY_PROXY_URL);
    }

    /** The proxy base URL without a trailing slash, or "" when the feature is off. */
    public static String proxyBaseUrl() {
        return normalise(BuildConfig.VEHICLE_HISTORY_PROXY_URL);
    }

    /**
     * A proxy URL is usable when it is https with a host: the network security config refuses
     * cleartext, so an http or blank value could only ever fail in front of the user.
     */
    static boolean isUsableProxyUrl(String url) {
        return !normalise(url).isEmpty();
    }

    /** The trimmed https URL without trailing slashes, or "" when it is blank or not https. */
    static String normalise(String url) {
        if (url == null) {
            return "";
        }
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        boolean https = u.toLowerCase(Locale.ROOT).startsWith(HTTPS) && u.length() > HTTPS.length();
        return https ? u : "";
    }
}
