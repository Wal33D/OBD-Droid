package com.obddroid.ui.rows;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.ecu.DtcDescriptions;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.Units;
import com.obddroid.ui.model.DisplayPreferences;

import org.junit.Test;

import java.util.Locale;

/** UI-ROW-01..03 (docs/ui-spec.md 3.8): value, test and fault code row models. */
public class ListRowsTest {

    private static final int BLUE = 0xFF42A5F5;
    private static final int ECU = 0x7E8;

    // ---- UI-ROW-01: value row ---------------------------------------------------------------

    private static DecodedValue speed(double kmh) {
        return DecodedValue.computed(0x01, 0x0D, "speed", "Vehicle speed", "km/h", 0, kmh, null);
    }

    @Test
    public void valueRowGivesLabelFormattedValueUnitColourAndSelection() {
        ValueRow r = ValueRow.of(speed(88), "Speed", null, BLUE, Units.UnitSystem.METRIC, true, Locale.US);
        assertEquals("Speed", r.label());
        assertEquals("88", r.valueText());
        assertEquals("km/h", r.unit());
        assertEquals(BLUE, r.colour());
        assertTrue(r.selected());
        assertTrue(r.available());

        ValueRow off = ValueRow.of(speed(88), "Speed", null, BLUE, Units.UnitSystem.METRIC, false, Locale.US);
        assertFalse(off.selected());
    }

    @Test
    public void valueRowUsesTheChosenUnitsAndTheDeviceLocale() {
        DecodedValue hot = DecodedValue.computed(0x01, 0x05, "temp", "Coolant", "°C", 1, 90.0, null);
        ValueRow imperial = ValueRow.of(hot, null, null, BLUE, Units.UnitSystem.IMPERIAL, false, Locale.US);
        assertEquals("194.0", imperial.valueText());

        DecodedValue temp = DecodedValue.computed(0x01, 0x05, "temp", "Coolant", "°C", 1, 90.25, null);
        assertEquals("°F", imperial.unit());

        ValueRow german = ValueRow.of(temp, null, null, BLUE, Units.UnitSystem.METRIC, false, Locale.GERMANY);
        assertEquals("90,3", german.valueText());
    }

    @Test
    public void valueRowLabelPrefersTheUserLabelThenTheDefinitionThenTheName() {
        DisplayPreferences mine = new DisplayPreferences(null, "My speed", Double.NaN, Double.NaN);
        assertEquals("My speed", ValueRow.of(speed(1), "Speed", mine, BLUE, Units.UnitSystem.METRIC, false, Locale.US).label());
        assertEquals("Speed", ValueRow.of(speed(1), "Speed", DisplayPreferences.NONE, BLUE, Units.UnitSystem.METRIC, false, Locale.US).label());
        assertEquals("Vehicle speed", ValueRow.of(speed(1), null, null, BLUE, Units.UnitSystem.METRIC, false, Locale.US).label());
    }

    @Test
    public void unavailableValueShowsNotAvailableWithItsUnit() {
        DecodedValue gone = DecodedValue.computed(0x01, 0x0D, "speed", "Vehicle speed", "km/h", 0, Double.NaN, null);
        ValueRow r = ValueRow.of(gone, "Speed", null, BLUE, Units.UnitSystem.IMPERIAL, false, Locale.US);
        assertEquals(ValueRow.NOT_AVAILABLE, r.valueText());
        assertEquals("mph", r.unit());
        assertFalse(r.available());
    }

    @Test
    public void textValueIsShownAsItIs() {
        DecodedValue status = DecodedValue.computed(0x01, 0x03, "fuel", "Fuel system", "", 0, Double.NaN, "Closed loop");
        ValueRow r = ValueRow.of(status, null, null, BLUE, Units.UnitSystem.METRIC, false, Locale.US);
        assertEquals("Closed loop", r.valueText());
        assertEquals("", r.unit());
        assertTrue(r.available());
    }

    // ---- UI-ROW-02: test row ----------------------------------------------------------------

    @Test
    public void listedTestHasDescriptionNoResultAndHidesTheRunIconWhenTestsCannotRun() {
        TestRow r = TestRow.listed(new ControlTestId(ECU, 0x01, "Evaporative system leak test"), false);
        assertEquals("Evaporative system leak test", r.description());
        assertFalse(r.hasResult());
        assertNull(r.valueText());
        assertEquals(TestRow.Tone.NEUTRAL, r.tone());
        assertFalse(r.showRunIcon());

        assertTrue(TestRow.listed(new ControlTestId(ECU, 0x01, "Evaporative system leak test"), true).showRunIcon());
    }

    @Test
    public void passedTestShowsValueLimitsAndTheGoodColour() {
        TestRow r = TestRow.result("Catalyst monitor B1", 0.45, 0.0, 0.8, "V", 2, TestRow.Verdict.PASSED, false, Locale.US);
        assertTrue(r.hasResult());
        assertEquals("0.45 V", r.valueText());
        assertEquals("0.00 V", r.minText());
        assertEquals("0.80 V", r.maxText());
        assertEquals(TestRow.Tone.GOOD, r.tone());
        assertFalse(r.showRunIcon());
    }

    @Test
    public void failedTestUsesTheBadColourAndMissingLimitsStayNull() {
        TestRow r = TestRow.result("Misfire count", 12, null, 5.0, "", 0, TestRow.Verdict.FAILED, true, Locale.US);
        assertEquals("12", r.valueText());
        assertNull(r.minText());
        assertEquals("5", r.maxText());
        assertEquals(TestRow.Tone.BAD, r.tone());
        assertTrue(r.showRunIcon());

        TestRow open = TestRow.result("O2 heater", 0, 0.0, 0.0, "ms", 0, TestRow.Verdict.NOT_COMPLETED, false, Locale.US);
        assertEquals(TestRow.Tone.NEUTRAL, open.tone());
    }

    // ---- UI-ROW-03: fault code row ----------------------------------------------------------

    private static final DtcDescriptions BOOK = code -> "P0420".equals(code)
            ? "Catalyst system efficiency below threshold (bank 1)" : null;

    @Test
    public void faultCodeRowGivesCodeDescriptionAndKindForEachKind() {
        FaultCodeRow confirmed = FaultCodeRow.of(new Dtc("P0420", ECU, Dtc.Kind.STORED), BOOK);
        assertEquals("P0420", confirmed.code());
        assertEquals("Catalyst system efficiency below threshold (bank 1)", confirmed.description());
        assertEquals(FaultCodeRow.Kind.CONFIRMED, confirmed.kind());
        assertEquals(ECU, confirmed.ecu());

        FaultCodeRow pending = FaultCodeRow.of(new Dtc("P0420", ECU, Dtc.Kind.PENDING), BOOK);
        assertEquals(FaultCodeRow.Kind.PENDING, pending.kind());
        assertEquals("P0420", pending.code());

        FaultCodeRow permanent = FaultCodeRow.of(new Dtc("P0420", ECU, Dtc.Kind.PERMANENT), BOOK);
        assertEquals(FaultCodeRow.Kind.PERMANENT, permanent.kind());
        assertEquals("Catalyst system efficiency below threshold (bank 1)", permanent.description());
    }

    @Test
    public void unknownCodeHasNoDescriptionAndFreezeFrameCodesCountAsConfirmed() {
        FaultCodeRow r = FaultCodeRow.of(new Dtc("U0100", ECU, Dtc.Kind.FREEZE_FRAME), BOOK);
        assertNull(r.description());
        assertEquals(FaultCodeRow.Kind.CONFIRMED, r.kind());
        assertNull(FaultCodeRow.of("P0420", FaultCodeRow.Kind.PENDING, ECU, null).description());
    }

    @Test
    public void eachKindHasItsOwnColourAndIcon() {
        assertEquals(3, new java.util.HashSet<>(java.util.Arrays.asList(
                FaultCodeRowAdapter.kindColour(FaultCodeRow.Kind.CONFIRMED),
                FaultCodeRowAdapter.kindColour(FaultCodeRow.Kind.PENDING),
                FaultCodeRowAdapter.kindColour(FaultCodeRow.Kind.PERMANENT))).size());
        assertEquals(3, new java.util.HashSet<>(java.util.Arrays.asList(
                FaultCodeRowAdapter.kindIcon(FaultCodeRow.Kind.CONFIRMED),
                FaultCodeRowAdapter.kindIcon(FaultCodeRow.Kind.PENDING),
                FaultCodeRowAdapter.kindIcon(FaultCodeRow.Kind.PERMANENT))).size());
    }
}
