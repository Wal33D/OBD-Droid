package com.obddroid.utils;

import com.obddroid.BuildConfig;

import java.util.Locale;

/**
 * Where the GPS map previews (Track Mode, the GPS Telemetry tile) get their map tiles, and the credit
 * they show (review P-9).
 * <p>
 * The OpenStreetMap Foundation's own tile servers (tile.openstreetmap.org) are not for distributed
 * apps, so the app never asks them. A build sets {@code MAP_TILE_URL} to a raster tile provider whose
 * terms allow apps, as an https template with {@code {z}}, {@code {x}} and {@code {y}}; providers that
 * need a key take it in the template (such keys are client keys, restricted by the provider to this
 * app). Without one (the default) no tile is ever requested and the previews show the coordinates only.
 * <p>
 * OpenStreetMap data is under the ODbL, so every map shows "© OpenStreetMap contributors";
 * {@code MAP_TILE_ATTRIBUTION} adds the tile provider's own credit in front of it.
 */
public final class MapTileConfig {

    /** The credit the ODbL requires wherever OpenStreetMap data is shown. */
    public static final String OSM_ATTRIBUTION = "© OpenStreetMap contributors";

    /** Where the attribution links to, as the OSMF attribution guidelines ask. */
    public static final String OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright";

    private static final String HTTPS = "https://";
    private static final String OSMF_TILE_HOST = "tile.openstreetmap.org";

    private MapTileConfig() {
        // static only
    }

    /** True when this build has a usable tile source; false means no map tile is ever downloaded. */
    public static boolean isAvailable() {
        return !normaliseTemplate(BuildConfig.MAP_TILE_URL).isEmpty();
    }

    /** The URL of one tile, or "" when this build has no tile source. */
    public static String tileUrl(int zoom, int x, int y) {
        return tileUrlFor(BuildConfig.MAP_TILE_URL, zoom, x, y);
    }

    /** The credit to show on the map. */
    public static String attribution() {
        return attributionFor(BuildConfig.MAP_TILE_ATTRIBUTION);
    }

    /** The User-Agent for tile requests: the app and its real version, as tile usage policies ask. */
    public static String userAgent() {
        return userAgentFor(BuildConfig.VERSION_NAME);
    }

    static String tileUrlFor(String template, int zoom, int x, int y) {
        String t = normaliseTemplate(template);
        if (t.isEmpty()) {
            return "";
        }
        return t.replace("{z}", Integer.toString(zoom))
                .replace("{x}", Integer.toString(x))
                .replace("{y}", Integer.toString(y));
    }

    /**
     * The trimmed template, or "" when it is blank, not https (the network security config refuses
     * cleartext), lacks {z}, {x} or {y}, or points at the OSMF's own tile servers.
     */
    static String normaliseTemplate(String template) {
        if (template == null) {
            return "";
        }
        String t = template.trim();
        if (!t.toLowerCase(Locale.ROOT).startsWith(HTTPS)) {
            return "";
        }
        if (!t.contains("{z}") || !t.contains("{x}") || !t.contains("{y}")) {
            return "";
        }
        String host = hostOf(t);
        if (host.isEmpty() || isOsmfTileHost(host)) {
            return "";
        }
        return t;
    }

    static boolean isOsmfTileHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals(OSMF_TILE_HOST) || h.endsWith("." + OSMF_TILE_HOST);
    }

    /** The host part of an https URL or template, lower case, or "". */
    static String hostOf(String httpsUrl) {
        String rest = httpsUrl.substring(HTTPS.length());
        int end = rest.length();
        for (char c : new char[] {'/', '?', '#', ':'}) {
            int i = rest.indexOf(c);
            if (i >= 0 && i < end) {
                end = i;
            }
        }
        String host = rest.substring(0, end);
        int at = host.lastIndexOf('@');
        if (at >= 0) {
            host = host.substring(at + 1);
        }
        return host.toLowerCase(Locale.ROOT);
    }

    /** The provider's credit followed by the OpenStreetMap credit, which is never left out. */
    static String attributionFor(String providerCredit) {
        String p = providerCredit == null ? "" : providerCredit.trim();
        if (p.isEmpty()) {
            return OSM_ATTRIBUTION;
        }
        if (p.toLowerCase(Locale.ROOT).contains("openstreetmap contributors")) {
            return p;
        }
        return p + " " + OSM_ATTRIBUTION;
    }

    static String userAgentFor(String versionName) {
        String v = versionName == null || versionName.trim().isEmpty() ? "unknown" : versionName.trim();
        return "OBD-Droid/" + v + " (Android; " + BuildConfig.APPLICATION_ID + ")";
    }
}
