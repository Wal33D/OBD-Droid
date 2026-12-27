package com.obddroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Guards the manifest and storage hardening of obd-mrx: no cleartext HTTP, no development LAN
 * hosts, secrets kept out of backups, FileProvider limited to the export folders.
 * Gradle runs unit tests with the module directory as working directory.
 */
public class SecurityConfigTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String SECURE_PREFS_FILE = "obddroid_secure_prefs.xml";

    private static Document parse(String path) throws Exception {
        File file = new File(path);
        assertTrue(path + " not found from " + new File(".").getAbsolutePath(), file.isFile());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(file);
    }

    private static List<Element> elements(Document doc, String tag) {
        List<Element> out = new ArrayList<>();
        NodeList nodes = doc.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            out.add((Element) nodes.item(i));
        }
        return out;
    }

    private static Element application() throws Exception {
        return elements(parse("src/AndroidManifest.xml"), "application").get(0);
    }

    @Test
    public void cleartextIsNotPermittedAnywhere() throws Exception {
        Document doc = parse("src/main/res/xml/network_security_config.xml");
        List<Element> base = elements(doc, "base-config");
        assertEquals(1, base.size());
        assertEquals("false", base.get(0).getAttribute("cleartextTrafficPermitted"));
        assertTrue("no per-domain exceptions", elements(doc, "domain-config").isEmpty());
        assertTrue("no hard-coded hosts", elements(doc, "domain").isEmpty());
        assertFalse(application().hasAttributeNS(ANDROID_NS, "usesCleartextTraffic"));
        assertEquals("@xml/network_security_config",
            application().getAttributeNS(ANDROID_NS, "networkSecurityConfig"));
    }

    @Test
    public void securePrefsAreExcludedFromBackupAndTransfer() throws Exception {
        Element app = application();
        assertEquals("@xml/backup_rules", app.getAttributeNS(ANDROID_NS, "fullBackupContent"));
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS(ANDROID_NS, "dataExtractionRules"));

        assertExcludedEverywhere(SECURE_PREFS_FILE);
        assertEquals(com.obddroid.utils.SecurePreferences.PREFS_NAME + ".xml", SECURE_PREFS_FILE);
    }

    /**
     * Another phone would say that a recording was cut off which it never had (obd-a1rm). The app
     * still reads these settings of its older versions (obd-yh39).
     */
    @Test
    public void theFilesOfARunningRecordingAreNotCarriedToAnotherPhone() throws Exception {
        assertExcludedEverywhere(com.obddroid.services.CutOffRecording.OLD_PREFS_NAME + ".xml");
    }

    private static void assertExcludedEverywhere(String prefsFile) throws Exception {
        assertExcludes(parse("src/main/res/xml/backup_rules.xml").getDocumentElement(), prefsFile);
        Document rules = parse("src/main/res/xml/data_extraction_rules.xml");
        assertExcludes(elements(rules, "cloud-backup").get(0), prefsFile);
        assertExcludes(elements(rules, "device-transfer").get(0), prefsFile);
    }

    private static void assertExcludes(Element section, String prefsFile) {
        NodeList excludes = section.getElementsByTagName("exclude");
        for (int i = 0; i < excludes.getLength(); i++) {
            Element exclude = (Element) excludes.item(i);
            if ("sharedpref".equals(exclude.getAttribute("domain"))
                && prefsFile.equals(exclude.getAttribute("path"))) {
                return;
            }
        }
        throw new AssertionError(section.getTagName() + " does not exclude " + prefsFile);
    }

    @Test
    public void fileProviderSharesOnlyExportFolders() throws Exception {
        Element root = parse("src/main/res/xml/provider_paths.xml").getDocumentElement();
        NodeList children = root.getChildNodes();
        List<String> roots = new ArrayList<>();
        for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i) instanceof Element)) continue;
            Element path = (Element) children.item(i);
            String tag = path.getTagName();
            String value = path.getAttribute("path");
            if (value.isEmpty() || ".".equals(value) || "/".equals(value)) {
                roots.add(tag);
            }
            assertFalse(tag + " " + value, "root-path".equals(tag));
        }
        // The app-specific external folder is the only root shared: it holds nothing but exports.
        assertEquals(List.of("external-files-path"), roots);
    }
}
