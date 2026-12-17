package com.obddroid.features.copilot.data;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Posts a CoPilot answer report to the build's report endpoint (review P-4, obd-jln.5). Blocking:
 * call it off the main thread. The body is {@link CoPilotAnswerReport#json}; no VIN, no API key.
 */
public final class CoPilotReportSender {

    static final int TIMEOUT_MS = 15000;

    private CoPilotReportSender() {
        // static only
    }

    /** True when the endpoint accepted the report (any 2xx). */
    public static boolean post(String endpoint, CoPilotAnswerReport report, String appVersion) {
        try {
            return accepted(postJson(endpoint, report.json(appVersion).toString()));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static boolean accepted(int status) {
        return status >= 200 && status < 300;
    }

    private static int postJson(String endpoint, String json) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body);
            }
            int status = conn.getResponseCode();
            InputStream in = accepted(status) ? conn.getInputStream() : conn.getErrorStream();
            if (in != null) {
                in.close();
            }
            return status;
        } finally {
            conn.disconnect();
        }
    }
}
