package com.obddroid.features.copilot.data;

import com.obddroid.BuildConfig;

import java.util.Locale;

/**
 * Where "Report this answer" sends a CoPilot answer report (Play AI-generated content policy,
 * review P-4). Two build properties in app/build.gradle:
 * <ul>
 *   <li>{@code COPILOT_REPORT_URL}: an https endpoint the app POSTs the report to, inside the app
 *       (obd-jln.5). Preferred: the report never leaves the app.</li>
 *   <li>{@code COPILOT_REPORT_EMAIL}: a support address; the report opens in the user's mail app.
 *       The fallback when there is no endpoint, or when posting fails.</li>
 * </ul>
 * With neither set (debug builds only: the release build fails without one when it has CoPilot),
 * the report opens in the share sheet.
 */
public final class CoPilotReportTarget {

    private static final String HTTPS = "https://";

    private CoPilotReportTarget() {
        // static only
    }

    /** The report endpoint of this build, or "" when it has none. */
    public static String endpoint() {
        return endpoint(BuildConfig.COPILOT_REPORT_URL);
    }

    /** The report address of this build, or "" when it has none. */
    public static String email() {
        return email(BuildConfig.COPILOT_REPORT_EMAIL);
    }

    /**
     * The trimmed endpoint when it is https with a host, else "". The network security config
     * refuses cleartext, so an http endpoint could only ever fail in front of the user.
     */
    static String endpoint(String url) {
        if (url == null) {
            return "";
        }
        String u = url.trim();
        boolean https = u.toLowerCase(Locale.ROOT).startsWith(HTTPS) && u.length() > HTTPS.length();
        return https ? u : "";
    }

    /** The trimmed address when it looks like one (text@domain), else "". */
    static String email(String address) {
        if (address == null) {
            return "";
        }
        String a = address.trim();
        int at = a.indexOf('@');
        boolean usable = at > 0 && at < a.length() - 1 && a.indexOf('@', at + 1) < 0 && !a.contains(" ");
        return usable ? a : "";
    }
}
