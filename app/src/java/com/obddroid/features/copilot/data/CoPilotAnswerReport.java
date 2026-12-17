package com.obddroid.features.copilot.data;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * A user's report of one CoPilot answer (Play AI-generated content policy: users can flag
 * offensive or harmful AI output from inside the app). The report is a plain-text message the
 * user reviews and sends themselves; nothing is sent automatically.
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
