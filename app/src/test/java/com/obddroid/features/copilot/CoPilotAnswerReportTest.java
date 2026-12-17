package com.obddroid.features.copilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.copilot.data.ChatMessage;
import com.obddroid.features.copilot.data.CoPilotAnswerReport;
import com.obddroid.features.copilot.data.CoPilotAnswerReport.Reason;

import org.junit.Test;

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
}
