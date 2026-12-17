package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Where "Report this answer" sends reports, and the release build check that there is somewhere
 * (review P-4, obd-jln.8). Gradle runs unit tests with the module directory as working directory.
 */
public class CoPilotReportTargetTest {

    @Test
    public void endpointMustBeHttpsWithAHost() {
        assertEquals("https://reports.example/copilot", CoPilotReportTarget.endpoint(" https://reports.example/copilot "));
        assertEquals("HTTPS://reports.example", CoPilotReportTarget.endpoint("HTTPS://reports.example"));
        assertEquals("cleartext is refused by the network security config", "",
                CoPilotReportTarget.endpoint("http://reports.example"));
        assertEquals("", CoPilotReportTarget.endpoint("https://"));
        assertEquals("", CoPilotReportTarget.endpoint(""));
        assertEquals("", CoPilotReportTarget.endpoint(null));
    }

    @Test
    public void emailMustLookLikeAnAddress() {
        assertEquals("support@example.com", CoPilotReportTarget.email(" support@example.com "));
        assertEquals("", CoPilotReportTarget.email("support"));
        assertEquals("", CoPilotReportTarget.email("@example.com"));
        assertEquals("", CoPilotReportTarget.email("support@"));
        assertEquals("", CoPilotReportTarget.email("a@b@c"));
        assertEquals("", CoPilotReportTarget.email("a b@c"));
        assertEquals("", CoPilotReportTarget.email(null));
    }

    @Test
    public void onlyA2xxCountsAsSent() {
        assertTrue(CoPilotReportSender.accepted(200));
        assertTrue(CoPilotReportSender.accepted(204));
        assertFalse("a redirect is not followed, so it is not a delivery", CoPilotReportSender.accepted(302));
        assertFalse(CoPilotReportSender.accepted(400));
        assertFalse(CoPilotReportSender.accepted(500));
        assertFalse(CoPilotReportSender.accepted(-1));
    }

    @Test
    public void postToAnUnusableEndpointFailsWithoutThrowing() {
        CoPilotAnswerReport report = new CoPilotAnswerReport(CoPilotAnswerReport.Reason.OTHER, null, "a", null, 0L);
        assertFalse(CoPilotReportSender.post("not a url", report, "1.0.0"));
    }

    @Test
    public void releaseBuildWithCoPilotFailsWithoutAReportTarget() throws Exception {
        File file = new File("build.gradle");
        assertTrue("build.gradle not found from " + new File(".").getAbsolutePath(), file.isFile());
        String gradle = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);

        assertTrue(gradle.contains("buildConfigField \"String\", \"COPILOT_REPORT_URL\", \"\\\"${copilotReportUrl}\\\"\""));
        assertTrue(gradle.contains("buildConfigField \"String\", \"COPILOT_REPORT_EMAIL\", \"\\\"${copilotReportEmail}\\\"\""));
        assertTrue("the check follows the release CoPilot flag",
                gradle.contains("def copilotReportTargetMissing = copilotFeature(copilotByDefault.release) &&"));
        assertTrue(gradle.contains("tasks.register('checkCopilotReportTarget')"));
        assertTrue("bundleRelease and assembleRelease both run preReleaseBuild",
                gradle.contains("tasks.matching { it.name == 'preReleaseBuild' }.configureEach { dependsOn checkCopilotReportTarget }"));
    }
}
