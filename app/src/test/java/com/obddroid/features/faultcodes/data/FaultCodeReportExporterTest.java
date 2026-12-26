package com.obddroid.features.faultcodes.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.services.FaultCodeScan;
import com.obddroid.services.FaultCodeService.CodeType;
import com.obddroid.services.FaultCodeService.FaultCodeInfo;
import com.obddroid.services.ScannedCar;
import com.obddroid.services.VehicleManager;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.TimeZone;

/**
 * obd-ms6t: the CSV report names the control unit of each code. obd-mk5z: a report does not claim a
 * freeze frame that nobody read. obd-89wd: it names the car the codes were read from. The VINs are invented.
 */
public class FaultCodeReportExporterTest {

    private static final String CAR_A = "TESTVINCARA000001";
    private static final String CAR_B = "TESTVINCARB000002";
    private static final Instant READ = Instant.parse("2026-01-02T22:13:20Z");
    private static final Instant SAVED = Instant.parse("2026-01-02T23:00:00Z");

    private final TimeZone zone = TimeZone.getDefault();

    @Before
    public void setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-5"));
        VehicleManager.getInstance().clearVehicle();
    }

    @After
    public void tearDown() {
        TimeZone.setDefault(zone);
        VehicleManager.getInstance().clearVehicle();
    }

    @Test
    public void aReportSavedWithAnotherCarConnectedNamesTheCarOfTheCodes() throws Exception {
        FaultCodeScan scan = scan(new ScannedCar(CAR_A, "2001 Test A", Date.from(READ)));
        VehicleManager.getInstance().setVIN(CAR_B);

        String csv = csv(scan);
        assertTrue(csv, csv.startsWith("Generated At,2026-01-02T18:00:00-05:00\n"
            + "Codes Read At,2026-01-02T17:13:20-05:00\nVIN," + CAR_A + "\nVehicle,2001 Test A\n"));
        JSONObject json = FaultCodeReportExporter.json(scan, "1 code", "", Date.from(SAVED));
        assertEquals(CAR_A, json.getString("vin"));
        assertEquals("2001 Test A", json.getString("vehicle"));
        assertEquals(READ, OffsetDateTime.parse(json.getString("codesReadAt")).toInstant());
        assertEquals(SAVED, OffsetDateTime.parse(json.getString("generatedAt")).toInstant());
        assertEquals("fault_codes_" + CAR_A + "_20260102_180000.csv",
            FaultCodeReportExporter.buildFilename(scan, Date.from(SAVED), "csv"));
    }

    @Test
    public void codesOfACarWithoutAVinDoNotGetTheVinOfTheNextCar() throws Exception {
        FaultCodeScan scan = scan(new ScannedCar(null, null, Date.from(READ)));
        VehicleManager.getInstance().setVIN(CAR_B);

        String csv = csv(scan);
        assertTrue(csv, csv.contains("\nVIN,UNKNOWN\nVehicle,Unknown Vehicle\n"));
        assertEquals("fault_codes_UNKNOWN_20260102_180000.json",
            FaultCodeReportExporter.buildFilename(scan, Date.from(SAVED), "json"));
    }

    private static FaultCodeScan scan(ScannedCar car) {
        return new FaultCodeScan(car, Collections.singletonList(code(CodeType.CONFIRMED, true, 0x7E8)),
            EnumSet.allOf(CodeType.class), Collections.emptyMap(), Collections.emptyMap());
    }

    private static String csv(FaultCodeScan scan) throws Exception {
        StringWriter text = new StringWriter();
        try (BufferedWriter writer = new BufferedWriter(text)) {
            FaultCodeReportExporter.writeCsv(writer, scan, "1 code", "", Date.from(SAVED));
        }
        return text.toString().replace("\r", "");
    }

    @Test
    public void theCsvHasTheControlUnit() {
        assertEquals("Code,Description,Status,Type,Freeze Frame,Control Unit", FaultCodeReportExporter.CSV_COLUMNS);
        assertEquals("U0100,\"Lost, no answer\",Confirmed,CONFIRMED,Not checked,7E9",
            FaultCodeReportExporter.csvRow(code(CodeType.CONFIRMED, true, 0x7E9)));
        assertEquals("U0100,\"Lost, no answer\",Permanent,PERMANENT,Not checked,",
            FaultCodeReportExporter.csvRow(code(CodeType.PERMANENT, false, -1)));
    }

    @Test
    public void confirmedCodesWithoutAReadFrameClaimNone() throws Exception {
        for (String name : new String[] {"P0300", "P0420"}) {
            FaultCodeInfo confirmed = new FaultCodeInfo(name, "Test", false, true, 0x7E8, CodeType.CONFIRMED);

            assertEquals(name + ",Test,Confirmed,CONFIRMED,Not checked,7E8",
                FaultCodeReportExporter.csvRow(confirmed));
            JSONObject item = FaultCodeReportExporter.jsonItem(confirmed);
            assertEquals(name, item.getString("code"));
            assertFalse(item.has("hasFreezeFrame"));
        }
    }

    private static FaultCodeInfo code(CodeType type, boolean mayHaveFreeze, int ecu) {
        return new FaultCodeInfo("U0100", "Lost, no answer", type == CodeType.PENDING, mayHaveFreeze, ecu, type);
    }
}
