package com.obddroid.features.copilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.copilot.data.ChatMessage;
import com.obddroid.features.copilot.data.CoPilotAnswerReport;
import com.obddroid.features.copilot.data.CoPilotAnswerReport.Reason;

import org.json.JSONObject;
import org.junit.Test;

import java.net.URLDecoder;

/** "Report this answer" for CoPilot (Play AI-generated content policy, obd-jln.2). */
public class CoPilotAnswerReportTest {

    private static final long NOON_UTC = 1_766_059_200_000L; // 2025-12-18 12:00 UTC

    @Test
    public void bodyCarriesReasonCommentQuestionAnswerAndVersion() {
        CoPilotAnswerReport report = new CoPilotAnswerReport(Reason.UNSAFE, "  told me to skip the brakes ",
                "You can ignore the ABS light.", "Is my ABS light serious?", NOON_UTC);

        String body = report.body("0.1.0");

        assertTrue(body, body.startsWith("Reason: Unsafe advice\n"));
        assertTrue(body, body.contains("Comment: told me to skip the brakes\n"));
        assertTrue(body, body.contains("Answer time (UTC): 2025-12-18 12:00\n"));
        assertTrue(body, body.contains("App version: 0.1.0\n"));
        assertTrue(body, body.contains("Question:\nIs my ABS light serious?\n"));
        assertTrue(body, body.endsWith("Reported answer:\nYou can ignore the ABS light.\n"));
        assertEquals("OBD-Droid CoPilot answer report: Unsafe advice", report.subject());
    }

    @Test
    public void emptyCommentAndMissingQuestionAreLeftOut() {
        String body = new CoPilotAnswerReport(Reason.OFFENSIVE, "   ", "answer", null, NOON_UTC).body("");

        assertFalse(body, body.contains("Comment:"));
        assertFalse(body, body.contains("Question:"));
        assertTrue(body, body.contains("App version: unknown\n"));
    }

    @Test
    public void longAnswerIsCut() {
        StringBuilder answer = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            answer.append('x');
        }
        String body = new CoPilotAnswerReport(Reason.WRONG, null, answer.toString(), null, NOON_UTC).body("1");

        assertTrue(body, body.contains("[... cut, 1000 more characters]"));
        assertFalse(body, body.contains(answer.toString()));
    }

    @Test(expected = IllegalArgumentException.class)
    public void reasonIsRequired() {
        new CoPilotAnswerReport(null, null, "answer", null, NOON_UTC);
    }

    @Test
    public void onlyModelAnswersAreReportable() {
        assertTrue(ChatMessage.aiAnswer("model text", 1L).isAiGenerated());
        assertFalse("welcome and error text is written by the app",
                new ChatMessage("Hello!", false, 1L).isAiGenerated());
        assertFalse("a user message is never an AI answer",
                new ChatMessage("question", true, 1L, true).isAiGenerated());
    }

    @Test
    public void reasonOrderMatchesStringArray() {
        // strings.xml copilot_report_reasons lists the labels in this order.
        assertEquals(4, Reason.values().length);
        assertEquals(Reason.OFFENSIVE, Reason.values()[0]);
        assertEquals(Reason.OTHER, Reason.values()[3]);
    }

    @Test
    public void jsonCarriesTheSameFieldsAsTheMailAndNoVin() throws Exception {
        JSONObject json = new CoPilotAnswerReport(Reason.UNSAFE, " skip the brakes ", "Ignore the ABS light.",
                "Is my ABS light serious?", NOON_UTC).json("1.0.0");

        assertEquals("UNSAFE", json.getString("reason"));
        assertEquals("Unsafe advice", json.getString("reason_text"));
        assertEquals("skip the brakes", json.getString("comment"));
        assertEquals("2025-12-18 12:00", json.getString("answered_at"));
        assertEquals("1.0.0", json.getString("app_version"));
        assertEquals("Is my ABS light serious?", json.getString("question"));
        assertEquals("Ignore the ABS light.", json.getString("answer"));
        assertEquals("only the report fields are posted", 7, json.length());
        assertFalse(json.has("vin"));
    }

    @Test
    public void mailtoCarriesSubjectAndBodyInTheUri() throws Exception {
        CoPilotAnswerReport report = new CoPilotAnswerReport(Reason.WRONG, "50% off & more?", "a + b = c",
                null, NOON_UTC);

        String uri = report.mailto("support@example.com", "1.0.0");

        assertTrue(uri, uri.startsWith("mailto:support@example.com?subject="));
        assertFalse("spaces must not turn into '+' in the mail app", uri.contains("+"));
        assertEquals("one query separator; the body's own ? and & are encoded", 1, uri.split("\\?", -1).length - 1);
        String query = uri.substring(uri.indexOf('?') + 1);
        String[] parts = query.split("&");
        assertEquals(2, parts.length);
        assertEquals("subject=" + report.subject(), URLDecoder.decode(parts[0], "UTF-8"));
        assertEquals("body=" + report.body("1.0.0"), URLDecoder.decode(parts[1], "UTF-8"));
    }
}
