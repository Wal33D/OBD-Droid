package com.obddroid.link;

import static com.obddroid.link.TestSupport.assertNumber;
import static com.obddroid.link.TestSupport.headed;
import static com.obddroid.link.TestSupport.msg;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.PidDecoder;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.Units;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.FrameAssembler;

import org.junit.Test;

import java.util.List;

/**
 * Layer L1: Service 01 and 02 decoding and unit conversion, one test per vector of
 * docs/protocol-spec.md section 14.3 (M01-*, SIM-01 to SIM-09, M02-*, UNIT-*). Expected
 * values are the spec's, computed from the J1979-DA formulas.
 */
public class PidVectorTest {

    private static final ElmProtocol CAN11 = ElmProtocol.ISO_15765_4_CAN_11_500;
    private final PidDecoder decoder = new PidDecoder(TestSupport.table());

    private List<DecodedValue> decode(EcuMessage m) {
        PidDecoder.Result r = decoder.decodeService01(m);
        assertFalse(r.malformedReason(), r.isMalformed());
        return r.values();
    }

    private DecodedValue one(String hex) {
        List<DecodedValue> values = decode(msg(hex));
        assertEquals(1, values.size());
        return values.get(0);
    }

    private DecodedValue field(String hex, String field) {
        for (DecodedValue v : decode(msg(hex))) {
            if (v.field().equals(field)) {
                return v;
            }
        }
        throw new AssertionError("no field " + field + " in " + hex);
    }

    private static int[] pids(int... p) {
        return p;
    }

    @Test
    public void m01_01_supportedPids00() {
        assertArrayEquals(pids(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11, 0x13, 0x14,
                0x15, 0x1C, 0x20), one("41 00 BE 3E B8 11").supportedPids());
    }

    @Test
    public void m01_02_supportedPids20() {
        assertArrayEquals(pids(0x21, 0x30, 0x31, 0x33, 0x40), one("41 20 80 01 A0 01").supportedPids());
    }

    @Test
    public void m01_03_monitorStatusMilOn() {
        MonitorStatus s = one("41 01 83 07 65 04").monitorStatus();
        assertNotNull(s);
        assertTrue(s.milOn());
        assertEquals(3, s.dtcCount());
        assertFalse(s.compressionIgnition());
        for (String name : new String[] {"misfire", "fuel system", "components", "catalyst", "O2 sensor",
            "O2 sensor heater"}) {
            assertTrue(name, s.monitor(name).supported);
            assertTrue(name, s.monitor(name).complete);
        }
        assertTrue(s.monitor("EVAP system").supported);
        assertFalse(s.monitor("EVAP system").complete);
        for (String name : new String[] {"heated catalyst", "secondary air system", "EGR/VVT system"}) {
            assertFalse(name, s.monitor(name).supported);
        }
    }

    @Test
    public void m01_04_monitorStatusMilOff() {
        MonitorStatus s = one("41 01 00 07 65 00").monitorStatus();
        assertFalse(s.milOn());
        assertEquals(0, s.dtcCount());
        assertTrue(s.allSupportedComplete());
    }

    @Test
    public void m01_05_fuelSystemStatus() {
        assertEquals("closed loop (O2 feedback)", field("41 03 02 00", "system1").text());
        assertEquals("not present", field("41 03 02 00", "system2").text());
    }

    @Test
    @Vector({"M01-07", "M01-08", "M01-09", "M01-10", "M01-11", "M01-12", "M01-13", "M01-14", "M01-15", "M01-16", "M01-17", "M01-18", "M01-19", "M01-20", "M01-21", "M01-22", "M01-23"})
    public void m01_06_to_m01_24_oneByteFormulas() {
        assertNumber("49.80", one("41 04 7F"));   // M01-06
        assertNumber("83", one("41 05 7B"));      // M01-07
        assertNumber("-40", one("41 05 00"));     // M01-08
        assertNumber("215", one("41 05 FF"));     // M01-09
        assertNumber("0.00", one("41 06 80"));    // M01-10
        assertNumber("-100.00", one("41 06 00")); // M01-11
        assertNumber("99.22", one("41 06 FF"));   // M01-12
        assertNumber("300", one("41 0A 64"));     // M01-13
        assertNumber("33", one("41 0B 21"));      // M01-14
        assertNumber("60", one("41 0D 3C"));      // M01-15
        assertNumber("8.0", one("41 0E 90"));     // M01-16
        assertNumber("30", one("41 0F 46"));      // M01-17
        assertNumber("100.00", one("41 11 FF"));  // M01-18
        assertNumber("50.20", one("41 2F 80"));   // M01-19
        assertNumber("101", one("41 33 65"));     // M01-20
        assertNumber("20.00", one("41 45 33"));   // M01-21
        assertNumber("20", one("41 46 3C"));      // M01-22
        assertNumber("10.20", one("41 52 1A"));   // M01-23
        assertNumber("90", one("41 5C 82"));      // M01-24
        assertEquals("°C", one("41 05 7B").unit());
        assertEquals("83 °C", one("41 05 7B").display(Units.UnitSystem.METRIC));
    }

    @Test
    @Vector({"M01-26", "M01-27", "M01-28", "M01-29", "M01-30", "M01-31", "M01-32", "M01-33", "M01-34", "M01-35", "M01-36", "M01-37", "M01-38"})
    public void m01_25_to_m01_39_twoByteFormulas() {
        assertNumber("1726.00", one("41 0C 1A F8"));  // M01-25
        assertNumber("0.00", one("41 0C 00 00"));     // M01-26
        assertNumber("16383.75", one("41 0C FF FF")); // M01-27
        assertNumber("5.00", one("41 10 01 F4"));     // M01-28
        assertNumber("300", one("41 1F 01 2C"));      // M01-29
        assertNumber("100", one("41 21 00 64"));      // M01-30
        assertNumber("20.224", one("41 22 01 00"));   // M01-31
        assertNumber("1000", one("41 23 00 64"));     // M01-32
        assertNumber("1000", one("41 31 03 E8"));     // M01-33
        assertNumber("460.0", one("41 3C 13 88"));    // M01-34
        assertNumber("14.300", one("41 42 37 DC"));   // M01-35
        assertNumber("50.20", one("41 43 00 80"));    // M01-36
        assertNumber("1.000", one("41 44 80 00"));    // M01-37
        assertNumber("10", one("41 4D 00 0A"));       // M01-38
        assertNumber("40.00", one("41 5E 03 20"));    // M01-39
        assertEquals("1726.00 rpm", one("41 0C 1A F8").display(Units.UnitSystem.METRIC));
    }

    @Test
    public void m01_40_o2SensorVoltageAndTrim() {
        assertNumber("0.450", field("41 14 5A 80", "voltage"));
        assertNumber("0.00", field("41 14 5A 80", "trim"));
    }

    @Test
    public void m01_41_wideRangeO2Voltage() {
        assertNumber("1.000", field("41 24 80 00 66 66", "ratio"));
        assertNumber("3.200", field("41 24 80 00 66 66", "voltage"));
    }

    @Test
    public void m01_42_wideRangeO2Current() {
        assertNumber("1.000", field("41 34 80 00 80 00", "ratio"));
        assertNumber("0.00", field("41 34 80 00 80 00", "current"));
    }

    @Test
    public void m01_43_obdStandard() {
        assertEquals("OBD-II (CARB)", one("41 1C 01").text());
    }

    @Test
    public void m01_44_fuelType() {
        assertEquals("gasoline", one("41 51 01").text());
    }

    @Test
    public void m01_45_odometer() {
        assertNumber("12345.6", one("41 A6 00 01 E2 40"));
    }

    @Test
    public void m01_46_multiPidReply() {
        List<DecodedValue> values = decode(msg("41 0C 1A F8 0D 3C"));
        assertEquals(2, values.size());
        assertEquals(0x0C, values.get(0).pid());
        assertNumber("1726.00", values.get(0));
        assertEquals(0x0D, values.get(1).pid());
        assertNumber("60", values.get(1));
    }

    @Test
    public void unknownPidIsRawHex() {
        DecodedValue v = one("41 FD 12 34");
        assertEquals(DecodedValue.RAW_FIELD, v.field());
        assertEquals("12 34", v.text());
    }

    @Test
    public void truncatedReplyIsMalformedNotACrash() {
        assertTrue(decoder.decodeService01(msg("41 0C")).isMalformed());
    }

    // ---- obdsim rows, headers on (7E8 = engine, 7E9 = transmission) ----

    @Test
    public void sim01_engineSupportedPids() {
        EcuMessage m = headed(CAN11, "7E8 06 41 00 BF BE B8 93 00");
        assertEquals(0x7E8, m.ecu());
        assertArrayEquals(pids(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11,
                0x13, 0x14, 0x15, 0x19, 0x1C, 0x1F, 0x20), decode(m).get(0).supportedPids());
    }

    @Test
    public void sim02_twoEcusKeptApart() {
        List<EcuMessage> messages = FrameAssembler.assemble(
                TestSupport.lines("7E8 06 41 00 BF BE B8 93 00", "7E9 06 41 00 18 00 00 00"), true, CAN11);
        assertEquals(2, messages.size());
        SupportedPids sp = new SupportedPids();
        for (EcuMessage m : messages) {
            sp.add(m.ecu(), 0x00, decode(m).get(0).raw());
        }
        assertEquals(2, sp.ecus().size());
        assertArrayEquals(pids(0x04, 0x05), sp.forEcu(0x7E9));
        assertTrue(sp.isSupported(0x1F));
        assertEquals(21, sp.all().length);
    }

    @Test
    public void sim03_engineSpeed() {
        assertNumber("612.00", decode(headed(CAN11, "7E8 04 41 0C 09 90")).get(0));
    }

    @Test
    public void sim04_trimNotUsedIsNotAvailable() {
        List<DecodedValue> values = decode(headed(CAN11, "7E8 04 41 14 46 FF"));
        assertNumber("0.350", values.get(0));
        DecodedValue trim = values.get(1);
        assertEquals("trim", trim.field());
        assertFalse(trim.isAvailable());
        assertEquals("n/a", trim.display(Units.UnitSystem.METRIC));
    }

    @Test
    public void sim05_shortTermFuelTrim() {
        assertNumber("-0.78", decode(headed(CAN11, "7E8 03 41 06 7F")).get(0));
    }

    @Test
    public void sim06_negativeResponseCutByPci() {
        EcuMessage m = headed(CAN11, "7E8 03 7F 01 FF 12");
        assertEquals(3, m.length());
        assertTrue(m.isNegativeResponse());
        assertEquals(0x01, m.negativeResponseService());
        assertEquals(0xFF, m.negativeResponseCode());
        assertTrue(decoder.decodeService01(m).isMalformed()); // never decoded as a PID
    }

    // Q-13: Service 02 replies without the frame byte (SIM-07 to SIM-09) are accepted by length.
    @Test
    @Vector({"Q-13"})
    public void sim07_freezeFrameSupportedWithoutFrameByte() {
        PidDecoder.Result r = decoder.decodeService02(headed(CAN11, "7E8 06 42 00 E8 19 30 12"), 0);
        assertFalse(r.isMalformed());
        assertArrayEquals(pids(0x01, 0x02, 0x03, 0x05, 0x0C, 0x0D, 0x10, 0x13, 0x14, 0x1C, 0x1F),
                r.values().get(0).supportedPids());
        assertEquals(0, r.values().get(0).frame());
    }

    @Test
    @Vector({"Q-13"})
    public void sim08_freezeFrameRpmWithoutFrameByte() {
        DecodedValue v = decoder.decodeService02(headed(CAN11, "7E8 04 42 0C 09 9A"), 0).values().get(0);
        assertNumber("614.50", v);
        assertEquals(0, v.frame());
        assertEquals(0x02, v.service());
    }

    @Test
    @Vector({"Q-13"})
    public void sim09_freezeFrameCoolantWithoutFrameByte() {
        DecodedValue v = decoder.decodeService02(headed(CAN11, "7E8 03 42 05 87"), 1).values().get(0);
        assertNumber("95", v);
        assertEquals(1, v.frame());
    }

    @Test
    public void m02_01_freezeFrameDtc() {
        DecodedValue v = decoder.decodeService02(msg("42 02 00 01 00"), 0).values().get(0);
        assertEquals("P0100", v.dtc().code());
        assertEquals(0, v.frame());
    }

    @Test
    public void m02_02_freezeFrameRpmStandardLayout() {
        DecodedValue v = decoder.decodeService02(msg("42 0C 00 1A F8"), 0).values().get(0);
        assertNumber("1726.00", v);
    }

    @Test
    public void m02_03_noFreezeFrame() {
        DecodedValue v = decoder.decodeService02(msg("42 02 00 00 00"), 0).values().get(0);
        assertNull(v.dtc());
        assertEquals("none", v.text());
    }

    @Test
    public void service02WrongLengthIsMalformed() {
        assertTrue(decoder.decodeService02(msg("42 0C 00 1A F8 00 00"), 0).isMalformed());
    }

    // ---- units, NIST SP 811 ----

    @Test
    @Vector({"UNIT-02", "UNIT-03", "UNIT-04", "UNIT-05"})
    public void unit01_to_unit06_imperial() {
        Units.UnitSystem us = Units.UnitSystem.IMPERIAL;
        Units.Measurement m = Units.convert(60, "km/h", us);   // UNIT-01
        assertNumber("37.28", m.value);
        assertEquals("mph", m.unit);
        m = Units.convert(83, "°C", us);                       // UNIT-02
        assertNumber("181.4", m.value);
        assertEquals("°F", m.unit);
        assertNumber("14.65", Units.convert(101, "kPa", us).value);  // UNIT-03
        assertNumber("0.661", Units.convert(5.00, "g/s", us).value); // UNIT-04
        assertNumber("10.57", Units.convert(40.00, "L/h", us).value); // UNIT-05
        m = Units.convert(100, "m", us);                       // UNIT-06
        assertNumber("328.1", m.value);
        assertEquals("ft", m.unit);
        m = Units.convert(100, "m", Units.UnitSystem.METRIC);
        assertEquals(100.0, m.value, 0.0);
        assertEquals("m", m.unit);
        assertEquals(1726.0, Units.convert(1726.0, "rpm", us).value, 0.0);
        assertEquals("60 km/h", one("41 0D 3C").display(Units.UnitSystem.METRIC));
        assertEquals("37 mph", one("41 0D 3C").display(us));
    }
}
