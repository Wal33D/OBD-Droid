package com.obddroid.link;

import static com.obddroid.link.TestSupport.assertNumber;
import static com.obddroid.link.TestSupport.headed;
import static com.obddroid.link.TestSupport.msg;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.MonitorTestDecoder;
import com.obddroid.link.decode.MonitorTestTable;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.UnitAndScaling;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.transport.ScriptedTransport;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Layers L1 and L2: Service 06 monitor test results and the Service 08 supported-TID listing
 * (M06-*, M08-* of docs/protocol-spec.md section 14.3; behaviour in section 5.4).
 */
public class MonitorTestVectorTest {

    private static final ElmProtocol CAN11 = ElmProtocol.ISO_15765_4_CAN_11_500;

    private static MonitorTestTable table;

    /** The shipped tables, from the class path or, failing that, from the source tree. */
    static synchronized MonitorTestTable table() {
        if (table != null) {
            return table;
        }
        try {
            table = MonitorTestTable.standard();
        } catch (IllegalStateException e) {
            File dir = TestSupport.file("src/resources/com/obddroid/link");
            try (InputStreamReader uas = new InputStreamReader(
                            new FileInputStream(new File(dir, "j1979-uas.tsv")), StandardCharsets.UTF_8);
                    InputStreamReader ids = new InputStreamReader(
                            new FileInputStream(new File(dir, "j1979-test-ids.tsv")), StandardCharsets.UTF_8)) {
                table = MonitorTestTable.parse(uas, ids);
            } catch (IOException io) {
                throw new AssertionError("cannot load the Service 06/08 tables from " + dir.getAbsolutePath(), io);
            }
        }
        return table;
    }

    private static ObdClient client(ScriptedTransport t, LinkOptions options) {
        return new ObdClient(t, t.clock(), options, TestSupport.table(), table(), LinkLogger.NONE);
    }

    private static ObdClient connectedCanClient(ScriptedTransport t) {
        TestSupport.expectAdapterInit(t);
        TestSupport.expectCanVehicle(t);
        ObdClient c = client(t, LinkOptions.builder().readVinAtInit(false).build());
        assertTrue(c.initialize().vehicleConnected());
        return c;
    }

    private static MonitorTestDecoder.Result decode(EcuMessage m, Boolean can) {
        return MonitorTestDecoder.decode(m, can, table());
    }

    // ---- tables --------------------------------------------------------------------------------

    @Test
    public void shippedTablesLoad() {
        MonitorTestTable t = table();
        UnitAndScaling volts = t.scaling(0x0B);
        assertEquals("V", volts.unit());
        assertFalse(volts.isSigned());
        assertTrue(t.scaling(0xAF).isSigned());
        assertNull(t.scaling(0x7F));
        assertEquals("catalyst monitor bank 1", t.midName(0x21));
        assertEquals("O2 sensor monitor bank 4 sensor 4", t.midName(0x10));
        assertEquals("O2 sensor heater monitor bank 1 sensor 1", t.midName(0x41));
        assertEquals("misfire cylinder 12", t.midName(0xAD));
        assertEquals("MID E5", t.midName(0xE5));
        assertEquals("rich to lean sensor switch time", t.testName(0x05));
        assertEquals("manufacturer test 83", t.testName(0x83));
        assertEquals("TID 7E", t.testName(0x7E));
        assertEquals("evaporative system leak test", t.controlTestName(0x01));
        assertEquals("TID 05", t.controlTestName(0x05));
    }

    @Test
    public void tableRejectsBadRows() {
        String uasHeader = "uasid\tsign\tmul\tadd\tunit\tdecimals\tname\n";
        String idsHeader = "kind\tnumber\tname\n";
        String[][] bad = {
            {uasHeader + "01\tx\t1\t0\t-\t0\traw\n", idsHeader},
            {uasHeader + "01\tu\t1\t0\t-\t0\n", idsHeader},
            {uasHeader + "01\tu\t1\t0\t-\t0\traw\n01\tu\t1\t0\t-\t0\traw\n", idsHeader},
            {uasHeader, idsHeader + "mid06\t20\tbitmap\n"},
            {uasHeader, idsHeader + "pid01\t05\tcoolant\n"},
            {uasHeader, idsHeader + "tid08\t01\ta\ntid08\t01\tb\n"},
        };
        for (String[] rows : bad) {
            try {
                MonitorTestTable.parse(new StringReader(rows[0]), new StringReader(rows[1]));
                fail("accepted " + rows[0] + rows[1]);
            } catch (IOException expected) {
                // ok
            }
        }
    }

    @Test
    public void signedScalingReadsTwosComplement() {
        UnitAndScaling s = table().scaling(0x96);
        assertEquals(-1, s.raw(0xFFFF));
        assertEquals(32767, s.raw(0x7FFF));
        assertEquals(-32768, s.raw(0x8000));
        assertNumber("-0.1", s.scale(0xFFFF));
        assertEquals(65535, table().scaling(0x16).raw(0xFFFF));
    }

    // ---- decoding --------------------------------------------------------------------------------

    @Test
    public void m06_03_twoRecordsOverIsoTp() {
        EcuMessage m = headed(CAN11, "7E8 10 13 46 01 01 0B 01 C2", "7E8 21 00 00 FF FF 01 05 10",
                "7E8 22 00 64 00 00 00 96");
        MonitorTestDecoder.Result r = decode(m, true);
        assertFalse(r.malformedReason(), r.isMalformed());
        assertEquals(2, r.tests().size());

        MonitorTest threshold = r.tests().get(0);
        assertEquals(0x7E8, threshold.ecu());
        assertEquals(0x01, threshold.mid());
        assertEquals(0x01, threshold.tid());
        assertEquals(0x0B, threshold.uasId());
        assertEquals(-1, threshold.componentId());
        assertTrue(threshold.isCanFormat());
        assertTrue(threshold.isScaled());
        assertEquals("V", threshold.unit());
        assertNumber("0.450", threshold.value());
        assertNumber("0.000", threshold.min());
        assertNumber("65.535", threshold.max());
        assertEquals(MonitorTest.Outcome.PASSED, threshold.outcome());
        assertEquals("O2 sensor monitor bank 1 sensor 1", threshold.monitorName());
        assertEquals("rich to lean sensor threshold voltage", threshold.testName());

        MonitorTest switchTime = r.tests().get(1);
        assertEquals(0x05, switchTime.tid());
        assertEquals("ms", switchTime.unit());
        assertNumber("100", switchTime.value());
        assertNumber("0", switchTime.min());
        assertNumber("150", switchTime.max());
        assertEquals(MonitorTest.Outcome.PASSED, switchTime.outcome());
    }

    @Test
    public void m06_04_signedPercentPassed() {
        MonitorTest t = decode(msg("46 21 83 AF FF 38 FE 0C 00 C8"), true).tests().get(0);
        assertEquals("catalyst monitor bank 1", t.monitorName());
        assertEquals("manufacturer test 83", t.testName());
        assertEquals("%", t.unit());
        assertEquals(-200, t.rawValue());
        assertNumber("-2.00", t.value());
        assertNumber("-5.00", t.min());
        assertNumber("2.00", t.max());
        assertEquals(MonitorTest.Outcome.PASSED, t.outcome());
    }

    @Test
    public void m06_05_temperatureAboveMaximumFails() {
        MonitorTest t = decode(msg("46 41 81 16 03 E8 00 00 02 58"), true).tests().get(0);
        assertEquals("O2 sensor heater monitor bank 1 sensor 1", t.monitorName());
        assertEquals("°C", t.unit());
        assertNumber("60.0", t.value());
        assertNumber("-40.0", t.min());
        assertNumber("20.0", t.max());
        assertEquals(MonitorTest.Outcome.FAILED, t.outcome());
    }

    @Test
    public void belowMinimumFails() {
        MonitorTest t = decode(msg("46 01 05 10 00 0A 00 32 00 96"), true).tests().get(0);
        assertEquals(MonitorTest.Outcome.FAILED, t.outcome());
    }

    @Test
    public void m06_06_allZeroIsNotCompleted() {
        MonitorTest t = decode(msg("46 31 81 0C 00 00 00 00 00 00"), true).tests().get(0);
        assertEquals("EGR monitor bank 1", t.monitorName());
        assertEquals(MonitorTest.Outcome.NOT_COMPLETED, t.outcome());
    }

    @Test
    public void m06_07_unknownScalingStaysRaw() {
        MonitorTest t = decode(msg("46 A2 0B 7F 00 05 00 00 00 0A"), true).tests().get(0);
        assertEquals("misfire cylinder 1", t.monitorName());
        assertEquals("misfire counts, average of the last 10 driving cycles", t.testName());
        assertFalse(t.isScaled());
        assertNull(t.scaling());
        assertEquals("", t.unit());
        assertEquals(0, t.decimals());
        assertNumber("5", t.value());
        assertNumber("0", t.min());
        assertNumber("10", t.max());
        assertEquals(MonitorTest.Outcome.PASSED, t.outcome());
    }

    @Test
    public void m06_08_nonCanMinimumLimit() {
        MonitorTestDecoder.Result r = decode(msg("46 01 81 00 64 00 32"), false);
        assertFalse(r.isMalformed());
        MonitorTest t = r.tests().get(0);
        assertFalse(t.isCanFormat());
        assertEquals(-1, t.mid());
        assertEquals(-1, t.uasId());
        assertEquals(0x01, t.tid());
        assertEquals(0x01, t.componentId());
        assertNull(t.monitorName());
        assertFalse(t.isScaled());
        assertNumber("100", t.value());
        assertNumber("50", t.min());
        assertNull(t.max());
        assertEquals(MonitorTest.Outcome.PASSED, t.outcome());
    }

    @Test
    public void m06_09_nonCanMaximumLimitFails() {
        MonitorTest t = decode(msg("46 02 03 01 2C 00 C8"), false).tests().get(0);
        assertEquals(0x03, t.componentId());
        assertNull(t.min());
        assertNumber("200", t.max());
        assertNumber("300", t.value());
        assertEquals(MonitorTest.Outcome.FAILED, t.outcome());
        // a zero value with a zero maximum on K-line is a pass, not "not completed"
        assertEquals(MonitorTest.Outcome.PASSED, decode(msg("46 02 03 00 00 00 00"), false).tests().get(0).outcome());
    }

    @Test
    public void protocolUnknownChoosesFormatByLength() {
        assertTrue(decode(msg("46 21 83 AF FF 38 FE 0C 00 C8"), null).tests().get(0).isCanFormat());
        assertFalse(decode(msg("46 02 03 01 2C 00 C8"), null).tests().get(0).isCanFormat());
        assertTrue(decode(msg("46 01 05 10 00"), null).isMalformed());
    }

    @Test
    public void m06_10_truncatedRecordIsMalformed() {
        MonitorTestDecoder.Result r = decode(msg("46 01 05 10 00 64"), true);
        assertTrue(r.isMalformed());
        assertTrue(r.tests().isEmpty());
        // whole records are kept when only the tail is cut
        r = decode(msg("46 01 05 10 00 64 00 00 00 96 01 06"), true);
        assertTrue(r.isMalformed());
        assertEquals(1, r.tests().size());
        // a K-line message of the wrong length
        assertTrue(decode(msg("46 01 81 00 64 00"), false).isMalformed());
    }

    @Test
    public void bitmapNumbersAreNotTests() {
        assertTrue(decode(msg("46 00 C0 00 00 01 00 00 00 00"), true).isMalformed());
        assertTrue(decode(msg("46 00 01 C0 00 00 01"), false).isMalformed());
        assertTrue(decode(msg("47 01 01 71"), true).isMalformed());
    }

    // ---- through the client ----------------------------------------------------------------------

    @Test
    public void m06_01_m06_02_supportedMidsWalkTheRanges() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0600", "46 00 C0 00 00 01\r\r>").expect("0620", "46 20 80 00 00 00\r\r>");
        ObdResult<SupportedPids> r = c.discoverSupported(0x06);
        assertTrue(r.toString(), r.isOk());
        assertArrayEquals(new int[] {0x01, 0x02, 0x20, 0x21}, r.value().all());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void readMonitorTestsOverCanWithoutHeaders() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0601", "013\r0: 46 01 01 0B 01 C2\r1: 00 00 FF FF 01 05 10\r2: 00 64 00 00 00 96\r\r>");
        ObdResult<List<MonitorTest>> r = c.readMonitorTests(0x01);
        assertTrue(r.toString(), r.isOk());
        assertEquals(2, r.value().size());
        assertEquals(0x05, r.value().get(1).tid());
        assertTrue(r.ecuFailures().isEmpty());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void readMonitorTestsIdentifiesEcus() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("ATH1", "OK\r\r>")
                .expect("0621", "7E8 0A 46 21 83 AF FF 38 FE 0C 00 C8\r7E9 03 7F 06 12\r\r>")
                .expect("ATH0", "OK\r\r>");
        ObdResult<List<MonitorTest>> r = c.readMonitorTests(0x21, true);
        assertTrue(r.toString(), r.isOk());
        assertEquals(1, r.value().size());
        assertEquals(0x7E8, r.value().get(0).ecu());
        assertEquals(1, r.ecuFailures().size());
        assertEquals(0x7E9, r.ecuFailures().get(0).ecu());
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.ecuFailures().get(0).error());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void readMonitorTestsErrors() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0601", "46 01 05 10 00 64\r\r>")
                .expect("0602", "NO DATA\r\r>")
                .expect("0603", "7F 06 31\r\r>")
                .expect("0604", "46 05 05 10 00 64 00 00 00 96\r\r>");
        ObdResult<List<MonitorTest>> malformed = c.readMonitorTests(0x01);
        assertEquals(ObdError.MALFORMED_RESPONSE, malformed.error());
        assertEquals(1, malformed.ecuFailures().size());
        assertEquals(ObdError.NO_DATA, c.readMonitorTests(0x02).error());
        ObdResult<List<MonitorTest>> refused = c.readMonitorTests(0x03);
        assertEquals(ObdError.NEGATIVE_RESPONSE, refused.error());
        assertEquals(0x31, refused.nrc());
        // a reply for another MID is not taken as this one's
        assertEquals(ObdError.MALFORMED_RESPONSE, c.readMonitorTests(0x04).error());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void bitmapOrOutOfRangeNumbersAreRefused() {
        ObdClient c = client(TestSupport.transport(), LinkOptions.defaults());
        for (int bad : new int[] {0x00, 0x20, 0xE0, -1, 0x100}) {
            try {
                c.readMonitorTests(bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }

    @Test
    public void readAllMonitorTestsCollectsEverySupportedMid() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0600", "46 00 C0 00 00 01\r\r>")
                .expect("0620", "46 20 80 00 00 00\r\r>")
                .expect("0601", "46 01 05 10 00 64 00 00 00 96\r\r>")
                .expect("0602", "NO DATA\r\r>")
                .expect("0621", "46 21 83 AF FF 38 FE 0C 00 C8\r\r>");
        ObdResult<List<MonitorTest>> r = c.readAllMonitorTests(false);
        assertTrue(r.toString(), r.isOk());
        assertEquals(2, r.value().size());
        assertEquals(0x01, r.value().get(0).mid());
        assertEquals(0x21, r.value().get(1).mid());
        assertEquals(1, r.ecuFailures().size());
        assertEquals(ObdError.NO_DATA, r.ecuFailures().get(0).error());
        assertTrue(r.ecuFailures().get(0).detail().startsWith("06 02"));
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void readAllMonitorTestsReportsALaterRangeThatFails() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0600", "46 00 80 00 00 01\r\r>")
                .expect("0620", "BUS ERROR\r\r>")
                .expect("0601", "46 01 05 10 00 64 00 00 00 96\r\r>");
        ObdResult<List<MonitorTest>> r = c.readAllMonitorTests(false);
        assertTrue(r.toString(), r.isOk());
        assertEquals(1, r.value().size());
        assertEquals(0x01, r.value().get(0).mid());
        assertEquals(1, r.ecuFailures().size());
        assertEquals(ObdError.BUS_ERROR, r.ecuFailures().get(0).error());
        assertEquals(0x06, r.ecuFailures().get(0).service());
        assertEquals("06 20: BUS_ERROR", r.ecuFailures().get(0).detail());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void readAllMonitorTestsFailsWhenDiscoveryFails() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0600", "7F 06 11\r\r>");
        ObdResult<List<MonitorTest>> r = c.readAllMonitorTests(false);
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.error());
        assertEquals(0x11, r.nrc());
    }

    @Test
    public void m08_01_supportedControlTestsOnCan() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0800", "48 00 80 00 00 00\r\r>");
        ObdResult<List<ControlTestId>> r = c.readSupportedControlTests();
        assertTrue(r.toString(), r.isOk());
        assertEquals(1, r.value().size());
        assertEquals(0x01, r.value().get(0).tid());
        assertEquals("evaporative system leak test", r.value().get(0).name());
        assertEquals(0, t.remainingExpectations());
        // listing only: nothing but the bitmap request went out after init
        for (String sent : t.sent()) {
            assertFalse("a control test was started: " + sent, sent.startsWith("08") && !sent.equals("0800"));
        }
    }

    @Test
    public void supportedControlTestsKeepBitmapContinuationOutOfTheList() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = connectedCanClient(t);
        t.expect("0800", "48 00 80 00 00 01\r\r>").expect("0820", "48 20 40 00 00 00\r\r>");
        ObdResult<List<ControlTestId>> r = c.readSupportedControlTests();
        assertTrue(r.toString(), r.isOk());
        assertEquals(2, r.value().size());
        assertEquals(0x01, r.value().get(0).tid());
        assertEquals(0x22, r.value().get(1).tid());
        assertEquals("TID 22", r.value().get(1).name());
    }

    @Test
    public void m08_02_kLineRequestCarriesDataBytesAndFillComesLast() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = kLineClient(t);
        t.expect("08000000000000", "48 00 80 00 00 00 00\r\r>");
        ObdResult<List<ControlTestId>> r = c.readSupportedControlTests();
        assertTrue(r.toString(), r.isOk());
        assertEquals(1, r.value().size());
        assertEquals(0x01, r.value().get(0).tid());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void m06_08_throughTheClientOnKLine() {
        ScriptedTransport t = TestSupport.transport();
        ObdClient c = kLineClient(t);
        t.expect("0601", "46 01 81 00 64 00 32\r\r>");
        ObdResult<List<MonitorTest>> r = c.readMonitorTests(0x01);
        assertTrue(r.toString(), r.isOk());
        assertFalse(r.value().get(0).isCanFormat());
        assertNumber("50", r.value().get(0).min());
        assertEquals(0, t.remainingExpectations());
    }

    /** A client initialised on ISO 9141-2 as the preferred protocol (spec 4.2 step 8). */
    private static ObdClient kLineClient(ScriptedTransport t) {
        t.expect("ATZ", "ELM327 v1.5\r\r>").expect("ATE0", "OK\r\r>").expect("ATL0", "OK\r\r>")
                .expect("ATS1", "OK\r\r>").expect("ATH0", "OK\r\r>").expect("ATAT1", "OK\r\r>")
                .expect("ATSP3", "OK\r\r>").expect("ATI", "ELM327 v1.5\r\r>").expect("AT@1", "?\r\r>")
                .expect("ATRV", "12.6V\r\r>")
                .expect("0100", "BUS INIT: ...OK\r41 00 BE 3E B8 10\r\r>")
                .expect("ATDPN", "3\r\r>")
                .expect("ATH1", "OK\r\r>").expect("0100", "48 6B 10 41 00 BE 3E B8 10 C8\r\r>").expect("ATH0", "OK\r\r>");
        ObdClient c = client(t, LinkOptions.builder().preferredProtocol(ElmProtocol.ISO_9141_2)
                .readVinAtInit(false).build());
        InitResult r = c.initialize();
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        assertEquals(0, t.remainingExpectations());
        return c;
    }
}
