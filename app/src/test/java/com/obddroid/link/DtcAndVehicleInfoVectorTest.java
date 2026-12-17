package com.obddroid.link;

import static com.obddroid.link.TestSupport.headed;
import static com.obddroid.link.TestSupport.lines;
import static com.obddroid.link.TestSupport.msg;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.DtcDecoder;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.decode.Vin;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.FrameAssembler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Layer L1: DTC decoding (DTC-*, SIM-10, SIM-11, M03-*, M07-01, M0A-01), VIN checks (VIN-*)
 * and Service 09 (M09-*, SIM-12, SIM-13) from docs/protocol-spec.md section 14.3.
 */
public class DtcAndVehicleInfoVectorTest {

    private static final ElmProtocol CAN11 = ElmProtocol.ISO_15765_4_CAN_11_500;
    private static final String TEST_VIN = "1HGBH41JXMN109186";

    private static List<String> codes(DtcDecoder.Result r) {
        List<String> out = new ArrayList<>();
        for (Dtc d : r.dtcs()) {
            out.add(d.code());
        }
        return out;
    }

    private static List<String> list(String... s) {
        List<String> out = new ArrayList<>();
        Collections.addAll(out, s);
        return out;
    }

    @Test
    @Vector({"DTC-02", "DTC-03", "DTC-04", "DTC-05"})
    public void dtc01_to_dtc06_twoByteEncoding() {
        assertEquals("P0133", DtcDecoder.code(0x01, 0x33)); // DTC-01
        assertEquals("C0123", DtcDecoder.code(0x41, 0x23)); // DTC-02
        assertEquals("B0118", DtcDecoder.code(0x81, 0x18)); // DTC-03
        assertEquals("U0100", DtcDecoder.code(0xC1, 0x00)); // DTC-04
        assertEquals("B1A3F", DtcDecoder.code(0x9A, 0x3F)); // DTC-05
        assertEquals("P3000", DtcDecoder.code(0x30, 0x00)); // DTC-06
    }

    @Test
    public void sim10_noStoredDtcs() {
        DtcDecoder.Result r = DtcDecoder.decode(headed(CAN11, "7E8 02 43 00"), Dtc.Kind.STORED, true);
        assertTrue(r.dtcs().isEmpty());
        assertEquals(0, r.declaredCount());
        assertFalse(r.countMismatch());
    }

    @Test
    public void sim11_twoStoredDtcs() {
        DtcDecoder.Result r = DtcDecoder.decode(headed(CAN11, "7E8 06 43 02 01 00 02 00"), Dtc.Kind.STORED, true);
        assertEquals(list("P0100", "P0200"), codes(r));
        assertEquals(0x7E8, r.dtcs().get(0).ecu());
        assertEquals(Dtc.Kind.STORED, r.dtcs().get(0).kind());
    }

    @Test
    public void m03_01_multiFrameCanDtcs() {
        EcuMessage m = headed(CAN11, "7E8 10 0A 43 04 01 33 03 00", "7E8 21 04 20 C1 00");
        DtcDecoder.Result r = DtcDecoder.decode(m, Dtc.Kind.STORED, true);
        assertEquals(list("P0133", "P0300", "P0420", "U0100"), codes(r));
        assertFalse(r.countMismatch());
    }

    @Test
    public void m03_02_kLineFillIsNotACode() {
        assertEquals(list("P0133"), codes(DtcDecoder.decode(msg("43 01 33 00 00 00 00"), Dtc.Kind.STORED, false)));
        // protocol unknown: the even length after 43 means no count byte
        assertEquals(list("P0133"), codes(DtcDecoder.decode(msg("43 01 33 00 00 00 00"), Dtc.Kind.STORED, null)));
    }

    @Test
    public void m07_01_pendingDtc() {
        DtcDecoder.Result r = DtcDecoder.decode(msg("47 01 01 71"), Dtc.Kind.PENDING, true);
        assertEquals(list("P0171"), codes(r));
        assertEquals(Dtc.Kind.PENDING, r.dtcs().get(0).kind());
        assertEquals(list("P0171"), codes(DtcDecoder.decode(msg("47 01 01 71"), Dtc.Kind.PENDING, null)));
    }

    @Test
    public void m0a_01_permanentDtc() {
        DtcDecoder.Result r = DtcDecoder.decode(msg("4A 01 04 20"), Dtc.Kind.PERMANENT, true);
        assertEquals(list("P0420"), codes(r));
        assertEquals(Dtc.Kind.PERMANENT, r.dtcs().get(0).kind());
    }

    @Test
    public void countByteMismatchTrustsTheCodes() {
        DtcDecoder.Result r = DtcDecoder.decode(msg("43 03 01 33"), Dtc.Kind.STORED, true);
        assertEquals(list("P0133"), codes(r));
        assertTrue(r.countMismatch());
    }

    @Test
    public void vin01_checkDigitValid() {
        Vin.Check c = Vin.check(TEST_VIN);
        assertTrue(c.wellFormed);
        assertEquals('X', c.expectedCheckDigit);
        assertTrue(c.checkDigitValid);
        assertFalse(c.shouldFlag());
    }

    @Test
    public void vin02_checkDigitInvalidIsFlagged() {
        Vin.Check c = Vin.check("1HGBH41J0MN109186");
        assertTrue(c.wellFormed);
        assertEquals('X', c.expectedCheckDigit);
        assertFalse(c.checkDigitValid);
        assertTrue(c.shouldFlag());
    }

    @Test
    public void vinWithForbiddenLettersIsNotWellFormed() {
        assertFalse(Vin.check("1HGBH41JXMN10918O").wellFormed);
        assertFalse(Vin.check("1HGBH41JXMN10918").wellFormed);
    }

    @Test
    public void m09_01_vinOverIsoTpWithFlowControl() {
        List<EcuMessage> messages = FrameAssembler.assemble(lines(
                "7E8 10 14 49 02 01 31 48 47",
                "7E0 30 00 00",
                "7E8 21 42 48 34 31 4A 58 4D",
                "7E8 22 4E 31 30 39 31 38 36"), true, CAN11);
        assertEquals(1, messages.size());
        List<VehicleInfo> info = VehicleInfoDecoder.decode(VehicleInfo.VIN, messages, true);
        assertEquals(TEST_VIN, info.get(0).text());
        assertEquals(0x7E8, info.get(0).ecu());
    }

    @Test
    public void m09_02_vinElmMultiLineHeadersOff() {
        List<EcuMessage> messages = FrameAssembler.assemble(lines(
                "014", "0: 49 02 01 31 48 47", "1: 42 48 34 31 4A 58 4D", "2: 4E 31 30 39 31 38 36"), false, CAN11);
        assertEquals(1, messages.size());
        assertEquals(20, messages.get(0).length());
        assertEquals(TEST_VIN, VehicleInfoDecoder.decode(VehicleInfo.VIN, messages, true).get(0).text());
    }

    @Test
    public void m09_03_vinNonCanNumberedMessages() {
        List<EcuMessage> messages = FrameAssembler.assemble(lines(
                "49 02 03 34 31 4A 58",  // out of order on purpose: ordered by message number
                "49 02 01 00 00 00 31",
                "49 02 02 48 47 42 48",
                "49 02 04 4D 4E 31 30",
                "49 02 05 39 31 38 36"), false, ElmProtocol.ISO_9141_2);
        assertEquals(TEST_VIN, VehicleInfoDecoder.decode(VehicleInfo.VIN, messages, false).get(0).text());
        assertEquals(TEST_VIN, VehicleInfoDecoder.decode(VehicleInfo.VIN, messages, null).get(0).text());
    }

    @Test
    public void m09_04_calibrationId() {
        EcuMessage m = headed(CAN11, "7E8 10 13 49 04 01 54 45 53", "7E8 21 54 43 41 4C 30 30 30",
                "7E8 22 30 30 30 30 30 31 00");
        VehicleInfo info = VehicleInfoDecoder.decode(VehicleInfo.CALIBRATION_ID, Collections.singletonList(m), true)
                .get(0);
        assertEquals(list("TESTCAL000000001"), info.items());
    }

    @Test
    public void m09_05_cvn() {
        VehicleInfo info = VehicleInfoDecoder.decode(VehicleInfo.CVN,
                Collections.singletonList(msg("49 06 01 12 34 AB CD")), true).get(0);
        assertEquals(list("1234ABCD"), info.items());
    }

    @Test
    public void sim12_supportedInfoTypes() {
        VehicleInfo info = VehicleInfoDecoder.decode(VehicleInfo.SUPPORTED,
                Collections.singletonList(headed(CAN11, "7E8 06 49 00 55 40 10 00")), true).get(0);
        assertArrayEquals(new int[] {0x02, 0x04, 0x06, 0x08, 0x0A, 0x14}, info.numbers());
    }

    @Test
    public void sim13_ecuName() {
        EcuMessage m = headed(CAN11, "7E8 10 17 49 0A 01 45 43 4D", "7E8 21 00 2D 45 6E 67 69 6E",
                "7E8 22 65 43 6F 6E 74 72 6F", "7E8 23 6C 00 00 00 00 00 00");
        VehicleInfo info = VehicleInfoDecoder.decode(VehicleInfo.ECU_NAME, Collections.singletonList(m), true).get(0);
        assertEquals("ECM-EngineControl", info.text());
    }

    @Test
    public void inUsePerformanceCounters() {
        VehicleInfo info = VehicleInfoDecoder.decode(VehicleInfo.IPT_SPARK,
                Collections.singletonList(msg("49 08 02 00 10 01 00")), true).get(0);
        assertArrayEquals(new int[] {0x0010, 0x0100}, info.numbers());
    }
}
