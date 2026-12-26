package com.obddroid.ecu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.TimeZone;

/** An ECU report keeps the VIN of the car it was read from (obd-6kgq). The VINs are invented. */
public class EcuReportTest {
    private static final String CAR_A = "TESTVINCARA000001";
    private static final String CAR_B = "TESTVINCARB000002";
    private static final Date NOW = new GregorianCalendar(2026, 11, 26, 13, 5, 9).getTime();

    private static List<EcuInfo> engine() {
        EcuInfo ecu = new EcuInfo(0x7E8);
        ecu.setName("ECM, \"front\"");
        ecu.setCalibrationId("CAL-A");
        ecu.setCalibrationVerification("0011AABB");
        return List.of(ecu);
    }

    private static String csv(EcuReport report) throws Exception {
        StringBuilder text = new StringBuilder();
        report.writeCsv(text);
        return text.toString();
    }

    @Test
    public void aScanKeepsTheVinItStartedWith() throws Exception {
        EcuReport report = EcuReport.scanned(CAR_A, CAR_B, engine());
        assertEquals(CAR_A, new JSONObject(report.toJson(NOW)).getString("vin"));
        assertEquals("000001-ecu_modules-20261226_130509.json", report.exportName(NOW, "json"));
        assertEquals(CAR_A, report.asScan().getVin());
        assertFalse(report.isFromFile());
        assertNull(report.fileLabel());
        assertEquals("after a disconnect", CAR_A, EcuReport.scanned(CAR_A, null, engine()).vin());
    }

    /** obd-z8di: local time was written with a 'Z', which says UTC. */
    @Test
    public void theJsonTimeIsTheMomentOfTheExport() throws Exception {
        Instant moment = Instant.parse("2026-01-02T22:13:20Z");
        TimeZone zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-5"));
        try {
            JSONObject json = new JSONObject(
                    EcuReport.scanned(CAR_A, null, engine()).toJson(Date.from(moment)));
            assertEquals(moment, OffsetDateTime.parse(json.getString("export_date")).toInstant());
        } finally {
            TimeZone.setDefault(zone);
        }
    }

    @Test
    public void aVinReadDuringTheScanIsUsed() {
        assertEquals(CAR_A, EcuReport.scanned(null, CAR_A, engine()).vin());
        assertEquals(CAR_A, EcuReport.scanned("", CAR_A, engine()).vin());
        assertNull(EcuReport.scanned(null, "", engine()).vin());
    }

    @Test
    public void anImportedJsonKeepsItsOwnVinAndItsEcus() throws Exception {
        EcuReport first = EcuReport.scanned(CAR_A, null, engine());
        EcuReport read = EcuReport.fromJson(first.toJson(NOW), first.exportName(NOW, "json"));
        assertEquals(CAR_A, read.vin());
        assertTrue(read.isFromFile());
        assertEquals("Dec 26, 2026 13:05", read.fileLabel());
        assertEquals(first.toJson(NOW), read.toJson(NOW));
    }

    @Test
    public void aJsonWithoutAVinIsUnknown() throws Exception {
        for (String vin : new String[] {"", "\"vin\":\"\",", "\"vin\":null,"}) {
            EcuReport read = EcuReport.fromJson("{" + vin + "\"ecus\":[{\"address_decimal\":2024}]}", "a.json");
            assertNull(vin, read.vin());
            assertEquals(2024, read.ecus().get(0).getAddress());
        }
    }

    @Test
    public void aJsonWithABadAddressIsRefused() {
        try {
            EcuReport.fromJson("{\"ecus\":[{\"address\":\"engine\"}]}", "a.json");
            fail("read");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("ECU 1"));
        }
    }

    @Test
    public void anImportedCsvIsUnknownAndKeepsItsEcus() throws Exception {
        EcuReport read = EcuReport.fromCsv(csv(EcuReport.scanned(CAR_A, null, engine())) + "bad,,,,\n\n", "b.csv");
        assertNull(read.vin());
        assertEquals("UNKNOWN-ecu_modules-20261226_130509.csv", read.exportName(NOW, "csv"));
        assertEquals("", new JSONObject(read.toJson(NOW)).getString("vin"));
        assertEquals(1, read.ecus().size());
        assertEquals("CAL-A", read.ecus().get(0).getCalibrationId());
        assertEquals("0011AABB", read.ecus().get(0).getCalibrationVerification());
    }

    @Test
    public void anImportedBaselineHasTheTimeInItsNameOrNone() {
        String text = "header\n0x7E8,ECM,Engine,CAL-A,0011AABB\n";
        EcuScan dated = EcuReport.fromCsv(text, "000001-ecu_modules-20251018_213443.csv").asScan();
        assertNull(dated.getVin());
        assertEquals("Oct 18, 2025 21:34", dated.dateText());

        EcuScan renamed = EcuReport.fromCsv(text, "my car.csv").asScan();
        assertEquals(EcuScan.NO_DATE, renamed.getTimestamp());
        assertEquals("my car.csv", renamed.dateText());
        assertEquals("Unknown", EcuReport.fromCsv(text, null).asScan().dateText());
    }

    @Test
    public void aComparisonNamesTheCarOfEachSide() throws Exception {
        EcuScan baseline = EcuReport.fromCsv("header\n0x7E8,,,,\n", "my car.csv").asScan();
        StringBuilder live = new StringBuilder();
        EcuReport.writeComparisonHeader(live, baseline, CAR_A, null);
        assertEquals("# ECU Comparison Report\n# Baseline Scan: my car.csv\n# Baseline VIN: Unknown\n"
                + "# Current Scan: Live Data\n# Current VIN: " + CAR_A + "\n\n", live.toString());

        StringBuilder file = new StringBuilder();
        EcuReport.writeComparisonHeader(file, new EcuScan(CAR_B, engine()), null, "Oct 18, 2025 21:34");
        assertTrue(file.toString(), file.toString().contains("# Baseline VIN: " + CAR_B + "\n"));
        assertTrue(file.toString(), file.toString().contains("# Current Scan: Oct 18, 2025 21:34\n# Current VIN: Unknown\n"));
    }

    @Test
    public void aVinThatIsNoFileNameIsLeftOutOfTheName() {
        assertEquals("UNKNOWN-ecu_comparison-20261226_130509.csv",
                EcuReport.exportName("../../TEST/VIN", "ecu_comparison", NOW, "csv"));
        assertEquals("UNKNOWN-ecu_comparison-20261226_130509.csv",
                EcuReport.exportName("A1", "ecu_comparison", NOW, "csv"));
    }
}
