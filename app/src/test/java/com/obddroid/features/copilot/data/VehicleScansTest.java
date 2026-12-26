package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.scan.StoredScans;
import com.obddroid.services.VehicleManager;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * obd-vgb2: a scan goes to OpenAI, as a file or through a tool, only when it is certain that it is of
 * the connected car. obd-dw35: a car without a VIN is known by the adapter connection the scan was made
 * on. All cars, codes and scans are invented.
 */
public class VehicleScansTest {

    private static final String CAR_A = "1ZZTEST00A0000001";
    private static final String CAR_B = "1ZZTEST00B0000002";
    private static final String CODE_A = "P0A01";
    private static final String CODE_B = "P0B02";
    private static final long NOON = 1_700_000_000_000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private CoPilotBench bench;

    @Before
    public void setUp() {
        assumeTrue(CoPilotFeature.isBuilt());
        VehicleManager.getInstance().clearVehicle();
        bench = new CoPilotBench(folder.getRoot()).switchedOn(true).noticeAccepted();
    }

    @After
    public void tearDown() {
        VehicleManager.getInstance().clearVehicle();
    }

    private void scan(String id, String vin, String code) throws Exception {
        StoredScans.add(bench.scans, folder.getRoot(), id, vin, code, NOON);
    }

    private void connect(String vin) {
        bench.controller.startSession("Invented adapter");
        if (vin != null) {
            VehicleManager.getInstance().setVIN(vin);
        }
    }

    /** What the model gets back when it calls a tool. */
    private String toolOutput(String tool) throws Exception {
        bench.client.toolsToCall.add(tool);
        assertEquals("ok", bench.send("please look"));
        return bench.client.inputs.get(bench.client.inputs.size() - 1);
    }

    @Test
    public void onlyTwoKnownAndEqualVinsAreTheSameVehicle() {
        assertTrue(VehicleScans.isSameVehicle(CAR_A, CAR_A));
        assertTrue(VehicleScans.isSameVehicle(CAR_A.toLowerCase(java.util.Locale.ROOT), CAR_A));
        assertFalse(VehicleScans.isSameVehicle(CAR_A, CAR_B));
        assertFalse(VehicleScans.isSameVehicle(CAR_A, "session_1700000000000"));
        assertFalse(VehicleScans.isSameVehicle(null, CAR_A));
        assertFalse(VehicleScans.isSameVehicle(CAR_A, null));
        assertFalse(VehicleScans.isSameVehicle(null, null));
        assertFalse(VehicleScans.isSameVehicle("", ""));
        assertFalse("a blank control unit", VehicleScans.isSameVehicle("00000000000000000", "00000000000000000"));
    }

    @Test
    public void theConnectedCarsScanGoesOnceWithTheNextMessage() throws Exception {
        scan("scan_a", CAR_A, CODE_A);
        connect(CAR_A);

        bench.send("first");
        bench.send("second");

        assertEquals(1, bench.client.uploads.size());
        assertTrue(bench.client.inputs.get(0).contains("file-1"));
        assertFalse(bench.client.inputs.get(1).contains("file-1"));
    }

    @Test
    public void anotherCarsScanIsNotUploaded() throws Exception {
        scan("scan_a", CAR_A, CODE_A);

        connect(CAR_B);
        bench.send("what is wrong?");

        assertEquals(0, bench.client.uploads.size());
    }

    @Test
    public void whileTheVinIsNotReadNoScanIsUploaded() throws Exception {
        scan("scan_a", CAR_A, CODE_A);

        connect(null);
        bench.send("what is wrong?");

        assertEquals(0, bench.client.uploads.size());
    }

    @Test
    public void aScanWithoutAVinIsNotUploaded() throws Exception {
        scan("scan_unknown", null, CODE_A);

        connect(CAR_B);
        bench.send("what is wrong?");

        assertEquals(0, bench.client.uploads.size());
    }

    @Test
    public void theConnectedCarsScanStaysOutOfAnotherCarsOpenedConversation() throws Exception {
        scan("scan_a", CAR_A, CODE_A);
        VehicleManager.getInstance().setVIN(CAR_A);

        bench.controller.startSession(CAR_B, new JSONObject());
        String output = toolOutput("analyze_dtcs");

        assertEquals(0, bench.client.uploads.size());
        assertFalse(output, output.contains(CODE_A) || output.contains(CAR_A));
    }

    @Test
    public void theToolsDoNotReadAnotherCarsScan() throws Exception {
        scan("scan_a", CAR_A, CODE_A);
        connect(CAR_B);

        for (String tool : new String[] {"analyze_dtcs", "get_scan_results", "export_report"}) {
            String output = toolOutput(tool);
            assertTrue(tool + ": " + output, output.contains("no stored scan of the connected car"));
            assertFalse(tool + ": " + output, output.contains(CODE_A) || output.contains(CAR_A)
                || output.contains("scan_a"));
        }
    }

    @Test
    public void theToolsSayWhichCarAndDateAScanIsFrom() throws Exception {
        scan("scan_b", CAR_B, CODE_B);
        scan("scan_a", CAR_A, CODE_A);
        connect(CAR_B);

        String analysis = toolOutput("analyze_dtcs");
        assertTrue(analysis, analysis.contains(CODE_B));
        assertFalse(analysis, analysis.contains(CODE_A));
        String heading = "Scan of 2016 Invented Model scan_b, VIN " + CAR_B + ", taken 2023-11-1";
        assertTrue(analysis, analysis.contains(heading));
        String results = toolOutput("get_scan_results");
        assertTrue(results, results.contains(heading));
    }

    @Test
    public void askingForAnotherCarsScanByItsIdListsOnlyTheConnectedCarsScans() throws Exception {
        scan("scan_b", CAR_B, CODE_B);
        scan("scan_a", CAR_A, CODE_A);
        VehicleScans scans = new VehicleScans(bench.scans, CAR_B, null, true);

        assertNull(scans.byId("scan_a"));
        assertTrue(scans.list(), scans.list().contains("scan_b"));
        assertFalse(scans.list(), scans.list().contains("scan_a"));
        assertEquals(" none", new VehicleScans(bench.scans, null, null, true).list());
    }

    private void scanWithoutVin(String id, String connection, String code) throws Exception {
        StoredScans.add(bench.scans, folder.getRoot(), id, null, connection, code, NOON);
    }

    private void connectOn(String connection, String vin) {
        VehicleManager.getInstance().clearVehicle();
        bench.connection = connection;
        connect(vin);
    }

    /** No tool and no upload gave the model anything of the stored scan. */
    private void assertNoScanDataSent() throws Exception {
        for (String tool : new String[] {"analyze_dtcs", "get_scan_results", "export_report"}) {
            String output = toolOutput(tool);
            assertTrue(tool + ": " + output,
                output.contains("No scan was read") || output.contains("There is no stored scan"));
            assertFalse(tool + ": " + output, output.contains(CODE_A) || output.contains("scan_a"));
        }
        assertEquals(0, bench.client.uploads.size());
    }

    @Test
    public void aScanWithoutAVinMadeOnThisConnectionIsUsed() throws Exception {
        connectOn("connection 1", null);
        scanWithoutVin("scan_a", "connection 1", CODE_A);

        String analysis = toolOutput("analyze_dtcs");

        assertEquals(1, bench.client.uploads.size());
        assertTrue(analysis, analysis.contains(CODE_A));
        assertTrue(analysis, analysis.contains(
            "Scan of 2016 Invented Model scan_a, VIN not known, made on this connection, taken 2023-11-1"));
        String results = toolOutput("get_scan_results");
        assertTrue(results, results.contains("Scan Results for scan_a"));
    }

    @Test
    public void aScanWithoutAVinFromAnEarlierConnectionIsNotUsed() throws Exception {
        connectOn("connection 1", null);
        scanWithoutVin("scan_a", "connection 1", CODE_A);

        connectOn("connection 2", null);

        assertNoScanDataSent();
        assertNull(new VehicleScans(bench.scans, null, "connection 2", true).byId("scan_a"));
    }

    @Test
    public void aScanWithoutAVinIsNotUsedOnceItsConnectionIsOver() throws Exception {
        connectOn("connection 1", null);
        scanWithoutVin("scan_a", "connection 1", CODE_A);

        bench.connection = null;

        assertNoScanDataSent();
    }

    /** The conversation still open is the one about the car of the first connection. */
    @Test
    public void aScanOfTheNextCarStaysOutOfTheSessionOfTheLastOne() throws Exception {
        connectOn("connection 1", null);
        bench.send("about the first car");

        bench.connection = "connection 2";
        scanWithoutVin("scan_a", "connection 2", CODE_A);

        assertNoScanDataSent();
    }

    @Test
    public void aScanStoredWithoutItsConnectionIsNotUsed() throws Exception {
        connectOn("connection 1", null);
        scanWithoutVin("scan_a", null, CODE_A);

        assertNoScanDataSent();
    }

    @Test
    public void aScanWithoutAVinStaysOutOfAnOpenedConversation() throws Exception {
        connectOn("connection 1", null);
        scanWithoutVin("scan_a", "connection 1", CODE_A);

        bench.controller.startSession(CAR_B, new JSONObject());

        assertNoScanDataSent();
    }

    @Test
    public void aScanMadeBeforeTheVinWasReadIsStillOfTheConnectedCar() throws Exception {
        connectOn("connection 1", CAR_B);
        scanWithoutVin("scan_a", "connection 1", CODE_A);

        assertTrue(toolOutput("analyze_dtcs").contains(CODE_A));
    }

    @Test
    public void aScanWithAnotherCarsVinIsNotUsedOnTheSameConnection() throws Exception {
        connectOn("connection 1", null);
        StoredScans.add(bench.scans, folder.getRoot(), "scan_a", CAR_A, "connection 1", CODE_A, NOON);

        assertNoScanDataSent();
    }

    /** Every blank control unit reports the same filler, so two such cars would share a conversation. */
    @Test
    public void aBlankControlUnitsFillerIsNoVin() throws Exception {
        String filler = "00000000000000000";
        connectOn("connection 1", filler);
        StoredScans.add(bench.scans, folder.getRoot(), "scan_a", filler, "connection 1", CODE_A, NOON);
        String analysis = toolOutput("analyze_dtcs");
        assertTrue(analysis, analysis.contains(CODE_A));
        assertTrue(analysis, analysis.contains("VIN not known"));

        connectOn("connection 2", filler);
        bench.client.uploads.clear();
        assertNoScanDataSent();
        assertEquals("one conversation for each car", 2, bench.client.createdWith.size());
    }

    @Test
    public void withAttachScanReportsOffNeitherTheFileNorTheToolsSendScanData() throws Exception {
        bench.attachingScans(false);
        scan("scan_a", CAR_A, CODE_A);
        connect(CAR_A);

        for (String tool : new String[] {"analyze_dtcs", "get_scan_results"}) {
            String output = toolOutput(tool);
            assertTrue(tool + ": " + output, output.contains("turned off"));
            assertFalse(tool + ": " + output, output.contains(CODE_A) || output.contains(CAR_A));
        }
        assertEquals(0, bench.client.uploads.size());
    }
}
