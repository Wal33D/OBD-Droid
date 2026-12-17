package com.obddroid.ui.helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class SafetyNoticesTest {

    @Test
    public void noticeShowsUntilTheCurrentVersionIsAcknowledged() {
        assertTrue(SafetyNotices.needed(0, 1));
        assertFalse(SafetyNotices.needed(1, 1));
        // A reworded notice (version bump) is shown again to people who acknowledged the old one.
        assertTrue(SafetyNotices.needed(1, 2));
        assertFalse(SafetyNotices.needed(3, 2));
    }

    @Test
    public void bothNoticesHaveAVersionAndTheirOwnPreference() {
        assertTrue(SafetyNotices.DIAGNOSTICS_VERSION >= 1);
        assertTrue(SafetyNotices.TRACK_MODE_VERSION >= 1);
        assertNotEquals(SafetyNotices.PREF_DIAGNOSTICS, SafetyNotices.PREF_TRACK_MODE);
    }

    /** Review P-13: the notice texts say what the review asked for. */
    @Test
    public void noticeTextsCoverDrivingRepairAdviceAndClosedCourses() throws Exception {
        File strings = new File("src/main/res/values/strings.xml");
        if (!strings.exists()) {
            strings = new File("app/src/main/res/values/strings.xml");
        }
        String xml = new String(Files.readAllBytes(strings.toPath()), StandardCharsets.UTF_8);
        String diagnostics = string(xml, "safety_notice_message");
        assertTrue(diagnostics, diagnostics.contains("Do not operate OBD-Droid while driving"));
        assertTrue(diagnostics, diagnostics.contains("can be wrong"));
        String track = string(xml, "track_mode_notice_message");
        assertTrue(track, track.contains("closed circuit"));
        assertTrue(track, track.contains("Never use it on public roads"));
    }

    private static String string(String xml, String name) {
        String open = "<string name=\"" + name + "\">";
        int start = xml.indexOf(open);
        assertNotEquals(name + " missing", -1, start);
        int end = xml.indexOf("</string>", start);
        assertEquals(-1, xml.indexOf(open, end));
        return xml.substring(start + open.length(), end);
    }
}
