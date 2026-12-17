package com.obddroid.features.copilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.BuildConfig;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * The 1.0 release is built without CoPilot (review P-3, obd-jln.7): its OpenAI Assistants API is being
 * retired. Guards the build flag's defaults and the manifest overlay that drops RECORD_AUDIO with it.
 * Gradle runs unit tests with the module directory as working directory.
 */
public class CoPilotFeatureBuildTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String TOOLS_NS = "http://schemas.android.com/tools";

    private static String buildGradle() throws Exception {
        File file = new File("build.gradle");
        assertTrue("build.gradle not found from " + new File(".").getAbsolutePath(), file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void releaseDefaultsToNoCoPilotAndDebugToCoPilot() throws Exception {
        Matcher m = Pattern.compile("copilotByDefault\\s*=\\s*\\[debug:\\s*(\\w+),\\s*release:\\s*(\\w+)\\]")
                .matcher(buildGradle());
        assertTrue("copilotByDefault map not found in app/build.gradle", m.find());
        assertEquals("debug builds keep CoPilot for development", "true", m.group(1));
        assertEquals("release (1.0) ships without CoPilot", "false", m.group(2));
    }

    @Test
    public void bothBuildTypesTakeTheFlagFromTheDefaults() throws Exception {
        String gradle = buildGradle();
        assertTrue(gradle.contains(
                "buildConfigField \"boolean\", \"COPILOT_FEATURE\", \"${copilotFeature(copilotByDefault.debug)}\""));
        assertTrue(gradle.contains(
                "buildConfigField \"boolean\", \"COPILOT_FEATURE\", \"${copilotFeature(copilotByDefault.release)}\""));
    }

    @Test
    public void buildsWithoutCoPilotRemoveRecordAudio() throws Exception {
        File file = new File("src/copilot-off/AndroidManifest.xml");
        assertTrue(file.isFile());
        assertTrue(buildGradle().contains("'src/copilot-off/AndroidManifest.xml'"));
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document overlay = factory.newDocumentBuilder().parse(file);
        NodeList nodes = overlay.getElementsByTagName("uses-permission");
        assertEquals(1, nodes.getLength());
        Element permission = (Element) nodes.item(0);
        assertEquals("android.permission.RECORD_AUDIO", permission.getAttributeNS(ANDROID_NS, "name"));
        assertEquals("remove", permission.getAttributeNS(TOOLS_NS, "node"));
    }

    @Test
    public void isBuiltFollowsTheBuildConfigFlag() {
        assertEquals(BuildConfig.COPILOT_FEATURE, CoPilotFeature.isBuilt());
    }
}
