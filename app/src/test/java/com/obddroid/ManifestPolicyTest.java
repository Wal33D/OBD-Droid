package com.obddroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Guards the Play-relevant manifest declarations made for targetSdk 36 (obd-c0s): scoped storage,
 * Bluetooth scan without location, connectedDevice foreground services and predictive back; and the
 * permission list the Data safety answers are written from (obd-jln.2).
 * Reads the source manifest; Gradle runs unit tests with the module directory as working directory.
 */
public class ManifestPolicyTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static Document manifest;

    @BeforeClass
    public static void parseManifest() throws Exception {
        File file = new File("src/AndroidManifest.xml");
        assertTrue("manifest not found from " + new File(".").getAbsolutePath(), file.isFile());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        manifest = factory.newDocumentBuilder().parse(file);
    }

    private static Element permission(String name) {
        NodeList nodes = manifest.getElementsByTagName("uses-permission");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttributeNS(ANDROID_NS, "name"))) {
                return element;
            }
        }
        return null;
    }

    private static Element service(String name) {
        NodeList nodes = manifest.getElementsByTagName("service");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttributeNS(ANDROID_NS, "name"))) {
                return element;
            }
        }
        return null;
    }

    @Test
    public void storagePermissionsAreScoped() {
        assertNull("READ_EXTERNAL_STORAGE", permission("android.permission.READ_EXTERNAL_STORAGE"));
        Element write = permission("android.permission.WRITE_EXTERNAL_STORAGE");
        assertNotNull("WRITE_EXTERNAL_STORAGE (still needed on Android 9 and below)", write);
        assertEquals("28", write.getAttributeNS(ANDROID_NS, "maxSdkVersion"));
    }

    @Test
    public void bluetoothScanNeverDerivesLocation() {
        Element scan = permission("android.permission.BLUETOOTH_SCAN");
        assertNotNull(scan);
        assertEquals("neverForLocation", scan.getAttributeNS(ANDROID_NS, "usesPermissionFlags"));
    }

    @Test
    public void foregroundServicesUseConnectedDevice() {
        assertNull("dataSync has a 6 h daily limit on Android 15",
                permission("android.permission.FOREGROUND_SERVICE_DATA_SYNC"));
        assertNotNull(permission("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"));
        assertNotNull("connectedDevice prerequisite for WiFi adapters",
                permission("android.permission.CHANGE_NETWORK_STATE"));
        for (String name : new String[]{
                "com.obddroid.services.CsvLoggingService", "com.obddroid.scan.ScanOrchestrator"}) {
            Element element = service(name);
            assertNotNull(name, element);
            assertEquals(name, "connectedDevice", element.getAttributeNS(ANDROID_NS, "foregroundServiceType"));
        }
    }

    /**
     * Every permission the app declares, as listed in docs/play/data-safety.md and
     * docs/privacy-policy.md (obd-jln.2). Adding one means updating both documents, the Play
     * Console declarations, and this list.
     */
    private static final Set<String> DECLARED_PERMISSIONS = new TreeSet<>(Arrays.asList(
            "android.permission.BLUETOOTH",
            "android.permission.BLUETOOTH_ADMIN",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN",
            "android.permission.WAKE_LOCK",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.INTERNET",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
            "android.permission.CHANGE_NETWORK_STATE",
            "android.permission.RECORD_AUDIO"));

    @Test
    public void declaredPermissionsMatchTheDataSafetyList() {
        Set<String> declared = new TreeSet<>();
        NodeList nodes = manifest.getElementsByTagName("uses-permission");
        for (int i = 0; i < nodes.getLength(); i++) {
            declared.add(((Element) nodes.item(i)).getAttributeNS(ANDROID_NS, "name"));
        }
        assertEquals(DECLARED_PERMISSIONS, declared);
    }

    @Test
    public void locationIsForegroundOnly() {
        assertNull("background location (Track Mode and GPS telemetry run in the foreground)",
                permission("android.permission.ACCESS_BACKGROUND_LOCATION"));
        assertNull("FOREGROUND_SERVICE_LOCATION (no service reads location)",
                permission("android.permission.FOREGROUND_SERVICE_LOCATION"));
        assertNull("FOREGROUND_SERVICE_MICROPHONE (CoPilot listens only while on screen)",
                permission("android.permission.FOREGROUND_SERVICE_MICROPHONE"));
    }

    @Test
    public void legacyBluetoothPermissionsStopAtAndroid11() {
        assertEquals("30", permission("android.permission.BLUETOOTH").getAttributeNS(ANDROID_NS, "maxSdkVersion"));
        assertEquals("30", permission("android.permission.BLUETOOTH_ADMIN").getAttributeNS(ANDROID_NS, "maxSdkVersion"));
    }

    @Test
    public void applicationOptsIntoPredictiveBackAndInstallsInsets() {
        Element application = (Element) manifest.getElementsByTagName("application").item(0);
        assertEquals("true", application.getAttributeNS(ANDROID_NS, "enableOnBackInvokedCallback"));
        assertEquals(ObdDroidApplication.class.getName(), application.getAttributeNS(ANDROID_NS, "name"));
    }

    private static void assertNull(String what, Object value) {
        org.junit.Assert.assertNull(what + " must not be declared", value);
    }

    /**
     * Review P-16 (obd-jln.15): every intent filter on an exported component names an action and
     * either a category or data, so no bare filter (like the old empty VIEW one on MainActivity)
     * lets other apps start the activity for nothing. The USB-attach filter is matched by its
     * device_filter meta-data instead and is the one allowed exception.
     */
    @Test
    public void noBareIntentFilters() {
        NodeList filters = manifest.getElementsByTagName("intent-filter");
        for (int i = 0; i < filters.getLength(); i++) {
            Element filter = (Element) filters.item(i);
            NodeList actions = filter.getElementsByTagName("action");
            assertTrue("intent-filter without an action", actions.getLength() > 0);
            String action = ((Element) actions.item(0)).getAttributeNS(ANDROID_NS, "name");
            if ("android.hardware.usb.action.USB_DEVICE_ATTACHED".equals(action)) {
                continue;
            }
            int qualifiers = filter.getElementsByTagName("category").getLength()
                + filter.getElementsByTagName("data").getLength();
            assertTrue("bare intent-filter for " + action, qualifiers > 0);
        }
    }
}
