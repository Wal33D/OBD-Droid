package com.obddroid.features.copilot.data;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * A user's report of one CoPilot answer (Play AI-generated content policy: users can flag
 * offensive or harmful AI output from inside the app). It is posted as JSON to the build's report
 * endpoint ({@link #json}), or opened as a plain-text message in the user's mail app ({@link #mailto})
 * or share sheet ({@link #body}). It never carries the VIN.
 */
public final class CoPilotAnswerReport {

    /** Why the answer is reported. Labels live in strings.xml, in this order. */
    public enum Reason {
        OFFENSIVE("Offensive or inappropriate"),
        UNSAFE("Unsafe advice"),
        WRONG("Wrong or misleading"),
        OTHER("Other");

        private final String summary;

        Reason(String summary) {
            this.summary = summary;
        }

        public String summary() {
            return summary;
        }
    }

    /** Longest answer or question copied into a report; longer text is cut with a marker. */
    static final int MAX_QUOTE_CHARS = 4000;

    private final Reason reason;
    private final String note;
    private final String answer;
    private final String question;
    private final long answeredAt;

    public CoPilotAnswerReport(Reason reason, String note, String answer, String question, long answeredAt) {
        if (reason == null) {
            throw new IllegalArgumentException("reason");
        }
        this.reason = reason;
        this.note = note == null ? "" : note.trim();
        this.answer = answer == null ? "" : answer;
        this.question = question == null ? "" : question;
        this.answeredAt = answeredAt;
    }

    public Reason getReason() {
        return reason;
    }

    public String subject() {
        return "OBD-Droid CoPilot answer report: " + reason.summary();
    }

    /** The message body the user sees in their mail or share app before sending. */
    public String body(String appVersion) {
        StringBuilder sb = new StringBuilder();
        sb.append("Reason: ").append(reason.summary()).append('\n');
        if (!note.isEmpty()) {
            sb.append("Comment: ").append(note).append('\n');
        }
        sb.append("Answer time (UTC): ").append(utc(answeredAt)).append('\n');
        sb.append("App version: ").append(appVersion == null || appVersion.isEmpty() ? "unknown" : appVersion)
                .append('\n');
        if (!question.isEmpty()) {
            sb.append("\nQuestion:\n").append(quote(question)).append('\n');
        }
        sb.append("\nReported answer:\n").append(quote(answer)).append('\n');
        return sb.toString();
    }

    /** The report as posted to the report endpoint (obd-jln.5). The same fields as {@link #body}. */
    public JSONObject json(String appVersion) {
        try {
            JSONObject o = new JSONObject();
            o.put("reason", reason.name());
            o.put("reason_text", reason.summary());
            o.put("comment", note);
            o.put("answered_at", utc(answeredAt));
            o.put("app_version", appVersion == null || appVersion.isEmpty() ? "unknown" : appVersion);
            o.put("question", quote(question));
            o.put("answer", quote(answer));
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A mailto: URI with the subject and body in it. Some mail apps ignore EXTRA_TEXT on
     * ACTION_SENDTO and would open an empty message; every one reads the URI.
     */
    public String mailto(String address, String appVersion) {
        return "mailto:" + address + "?subject=" + percentEncode(subject()) + "&body="
                + percentEncode(body(appVersion));
    }

    /** RFC 3986 percent-encoding (spaces as %20, not '+', which mail apps would show). */
    static String percentEncode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8").replace("+", "%20").replace("*", "%2A")
                    .replace("%7E", "~");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String quote(String text) {
        if (text.length() <= MAX_QUOTE_CHARS) {
            return text;
        }
        return text.substring(0, MAX_QUOTE_CHARS) + "\n[... cut, " + (text.length() - MAX_QUOTE_CHARS)
                + " more characters]";
    }

    private static String utc(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(millis));
    }
}
