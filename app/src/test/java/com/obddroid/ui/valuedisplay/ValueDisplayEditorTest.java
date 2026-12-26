package com.obddroid.ui.valuedisplay;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.DisplayPreferences;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ValuePalette;
import com.obddroid.ui.valuedisplay.ValueDisplayEditor.FieldError;
import com.obddroid.ui.valuedisplay.ValueDisplayEditor.Validation;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * docs/ui-spec.md 3.6: the value display editor, tests UI-DISP-01 to UI-DISP-03, and the line
 * with the value's current reading (2.6).
 */
public class ValueDisplayEditorTest {

    private static final ValueKey RPM = ValueKey.of(0x01, 0x0C, "rpm");
    private static final ValueKey SPEED = ValueKey.of(0x01, 0x0D, "speed");
    private static final ValueKey COOLANT = new ValueKey(0x01, 0x05, "temp", 0x7E8);
    private static final ValueKey CUSTOM = ValueKey.of(0x01, 0xF101, "boost");

    private static final ValueDefinition RPM_DEF = ValueDefinition
            .builder(ValueDefinition.Source.STANDARD, 0x01, 0x0C, "rpm")
            .label("Engine speed").unitMetric("rpm").decimals(0).range(0, 16383.75).build();
    private static final ValueDefinition SPEED_DEF = ValueDefinition
            .builder(ValueDefinition.Source.STANDARD, 0x01, 0x0D, "speed")
            .label("Vehicle speed").unitMetric("km/h").decimals(0).range(0, 255).build();
    private static final ValueDefinition COOLANT_DEF = ValueDefinition
            .builder(ValueDefinition.Source.STANDARD, 0x01, 0x05, "temp")
            .label("Coolant temperature").unitMetric("°C").decimals(0).range(-40, 215).build();
    /** A custom value with no usable range (both ends 0): the scale follows the values seen. */
    private static final ValueDefinition CUSTOM_DEF = ValueDefinition
            .builder(ValueDefinition.Source.CUSTOM, 0x01, 0xF101, "boost")
            .label("Boost").unitMetric("kPa").decimals(1).range(0, 0).build();

    private final DisplayPreferencesStore store = new DisplayPreferencesStore(DisplayPreferencesStore.memoryBackend());
    private final List<ValueKey> heard = new ArrayList<>();

    {
        store.addListener(heard::add);
    }

    private ValueDisplayEditor open(ValueKey key, ValueDefinition def) {
        return new ValueDisplayEditor(key, def, store, Units.UnitSystem.METRIC, Locale.US);
    }

    private ValueDisplayEditor open(ValueKey key, ValueDefinition def, Units.UnitSystem system, Locale locale) {
        return new ValueDisplayEditor(key, def, store, system, locale);
    }

    // ---- UI-DISP-01: a key with no stored preferences shows the defaults of 2.4 ----------------

    @Test
    public void uiDisp01_nothingStoredShowsTheDefaults() {
        ValueDisplayEditor e = open(RPM, RPM_DEF);

        assertFalse(e.hasStoredPreferences());
        assertEquals("", e.labelText());
        assertEquals("", e.minText());
        assertEquals("", e.maxText());
        assertNull(e.colour());

        assertEquals("Engine speed", e.defaultLabel());
        assertEquals("Engine speed", e.effectiveLabel());
        assertEquals(ValuePalette.paletteColourFor(RPM), e.defaultColour());
        assertEquals(ValuePalette.paletteColourFor(RPM), e.effectiveColour());
        assertFalse(e.isDefaultScaleAutomatic());
        assertEquals("0", e.defaultMinText());
        assertEquals("16383.75", e.defaultMaxText());
        assertEquals("rpm", e.scaleUnit());
    }

    @Test
    public void uiDisp01_aDefinitionWithoutARangeHasAnAutomaticScale() {
        ValueDisplayEditor e = open(CUSTOM, CUSTOM_DEF);
        assertTrue(e.isDefaultScaleAutomatic());
        assertEquals("", e.defaultMinText());
        assertEquals("", e.defaultMaxText());
        assertEquals("Boost", e.defaultLabel());
    }

    @Test
    public void uiDisp01_aValueWithoutADefinitionFallsBackToItsField() {
        ValueDisplayEditor e = open(CUSTOM, null);
        assertEquals("boost", e.defaultLabel());
        assertTrue(e.isDefaultScaleAutomatic());
        assertEquals("", e.scaleUnit());
    }

    @Test
    public void uiDisp01_theDefaultScaleIsShownInTheChosenUnitsAndLocale() {
        ValueDisplayEditor mph = open(SPEED, SPEED_DEF, Units.UnitSystem.IMPERIAL, Locale.US);
        assertEquals("mph", mph.scaleUnit());
        assertEquals("0", mph.defaultMinText());
        assertEquals("158.45", mph.defaultMaxText()); // 255 km/h = 158.4496 mph

        ValueDisplayEditor fahrenheit = open(COOLANT, COOLANT_DEF, Units.UnitSystem.IMPERIAL, Locale.US);
        assertEquals("°F", fahrenheit.scaleUnit());
        assertEquals("-40", fahrenheit.defaultMinText());
        assertEquals("419", fahrenheit.defaultMaxText());

        ValueDisplayEditor german = open(RPM, RPM_DEF, Units.UnitSystem.METRIC, Locale.GERMANY);
        assertEquals("16383,75", german.defaultMaxText());
    }

    @Test
    public void storedPreferencesFillTheForm() {
        store.save(RPM, new DisplayPreferences(0xFF112233, "Revs", 500, 7000));
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        assertTrue(e.hasStoredPreferences());
        assertEquals("Revs", e.labelText());
        assertEquals("500", e.minText());
        assertEquals("7000", e.maxText());
        assertEquals(Integer.valueOf(0xFF112233), e.colour());
        assertEquals(0xFF112233, e.effectiveColour());
        assertEquals("Revs", e.effectiveLabel());
    }

    // ---- UI-DISP-02: Save stores, Reset removes, Cancel stores nothing -------------------------

    @Test
    public void uiDisp02_saveStoresLabelRangeAndColour() {
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setLabelText("  Revs  ");
        e.setMinText("500");
        e.setMaxText("7000.5");
        e.setColour(0xFF4FC3F7);

        Validation v = e.save();

        assertTrue(v.isValid());
        assertEquals(new DisplayPreferences(0xFF4FC3F7, "Revs", 500, 7000.5), store.get(RPM));
        assertEquals(Collections.singletonList(RPM), heard);
    }

    @Test
    public void uiDisp02_saveKeepsEmptyFieldsAtTheirDefaults() {
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setMaxText("6000");
        assertTrue(e.save().isValid());

        DisplayPreferences p = store.get(RPM);
        assertNull(p.label());
        assertNull(p.colour());
        assertTrue(Double.isNaN(p.scaleMin()));
        assertEquals(6000, p.scaleMax(), 0);
    }

    @Test
    public void uiDisp02_saveConvertsTheScaleToMetric() {
        ValueDisplayEditor e = open(COOLANT, COOLANT_DEF, Units.UnitSystem.IMPERIAL, Locale.US);
        e.setMinText("32");
        e.setMaxText("212");
        assertTrue(e.save().isValid());

        DisplayPreferences p = store.get(COOLANT);
        assertEquals(0, p.scaleMin(), 1e-9);
        assertEquals(100, p.scaleMax(), 1e-9);
    }

    @Test
    public void uiDisp02_anAltitudeScaleTypedInFeetIsStoredInMetres() {
        ValueKey altitude = ValueKey.of(0x01, 0xF102, "gps_altitude");
        ValueDefinition definition = ValueDefinition
                .builder(ValueDefinition.Source.SENSOR, 0x01, 0xF102, "gps_altitude")
                .label("GPS Altitude").unitMetric("m").decimals(1).range(-500, 10000).build();
        ValueDisplayEditor e = open(altitude, definition, Units.UnitSystem.IMPERIAL, Locale.US);
        assertEquals("ft", e.scaleUnit());
        assertEquals("32808.399", e.defaultMaxText());
        e.setMinText("-100");
        e.setMaxText("5000");
        assertTrue(e.save().isValid());

        DisplayPreferences p = store.get(altitude);
        assertEquals(-30.48, p.scaleMin(), 1e-9);
        assertEquals(1524, p.scaleMax(), 1e-9);
    }

    @Test
    public void uiDisp02_anUntouchedStoredEndKeepsItsExactMetricValue() {
        store.save(SPEED, DisplayPreferences.NONE.withScale(10, 100));
        ValueDisplayEditor e = open(SPEED, SPEED_DEF, Units.UnitSystem.IMPERIAL, Locale.US);
        assertEquals("62.137", e.maxText());
        e.setLabelText("Speed");
        assertTrue(e.save().isValid());

        DisplayPreferences p = store.get(SPEED);
        assertEquals(10, p.scaleMin(), 0);
        assertEquals(100, p.scaleMax(), 0);
        assertEquals("Speed", p.label());
    }

    @Test
    public void uiDisp02_aLocaleNumberIsReadInThatLocale() {
        ValueDisplayEditor e = open(RPM, RPM_DEF, Units.UnitSystem.METRIC, Locale.GERMANY);
        e.setMinText("-12,5");
        e.setMaxText("6000,25");
        assertTrue(e.save().isValid());
        assertEquals(-12.5, store.get(RPM).scaleMin(), 0);
        assertEquals(6000.25, store.get(RPM).scaleMax(), 0);
    }

    @Test
    public void uiDisp02_resetRemovesEverythingStored() {
        store.save(RPM, new DisplayPreferences(0xFF112233, "Revs", 500, 7000));
        heard.clear();
        ValueDisplayEditor e = open(RPM, RPM_DEF);

        e.reset();

        assertSame(DisplayPreferences.NONE, store.get(RPM));
        assertEquals(Collections.singletonList(RPM), heard);
        ValueDisplayEditor reopened = open(RPM, RPM_DEF);
        assertFalse(reopened.hasStoredPreferences());
        assertEquals(ValuePalette.paletteColourFor(RPM), reopened.effectiveColour());
    }

    @Test
    public void uiDisp02_cancelStoresNothing() {
        store.save(RPM, new DisplayPreferences(0xFF112233, "Revs", 500, 7000));
        heard.clear();
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setLabelText("Something else");
        e.setMinText("1");
        e.setMaxText("2");
        e.setColour(null);

        // Cancel: the screen closes without calling save() or reset().

        assertEquals(new DisplayPreferences(0xFF112233, "Revs", 500, 7000), store.get(RPM));
        assertTrue(heard.isEmpty());
    }

    @Test
    public void uiDisp02_choosingTheDefaultColourAgainClearsIt() {
        store.save(RPM, DisplayPreferences.NONE.withColour(0xFF112233).withLabel("Revs"));
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setColour(null);
        assertTrue(e.save().isValid());
        assertNull(store.get(RPM).colour());
        assertEquals("Revs", store.get(RPM).label());
    }

    @Test
    public void uiDisp02_savingAnEmptyFormLeavesNothingStored() {
        store.save(RPM, DisplayPreferences.NONE.withLabel("Revs"));
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setLabelText("   ");
        assertTrue(e.save().isValid());
        assertSame(DisplayPreferences.NONE, store.get(RPM));
    }

    // ---- UI-DISP-03: minimum >= maximum and unparsable numbers are refused ---------------------

    @Test
    public void uiDisp03_minimumNotBelowMaximumIsRefusedOnTheMaximum() {
        for (String[] pair : new String[][] {{"100", "100"}, {"200", "100"}}) {
            ValueDisplayEditor e = open(RPM, RPM_DEF);
            e.setMinText(pair[0]);
            e.setMaxText(pair[1]);
            Validation v = e.save();
            assertFalse(v.isValid());
            assertNull(v.minError());
            assertEquals(FieldError.MIN_NOT_BELOW_MAX, v.maxError());
            assertNull(v.preferences());
        }
        assertSame(DisplayPreferences.NONE, store.get(RPM));
        assertTrue(heard.isEmpty());
    }

    @Test
    public void uiDisp03_endsThatAreOneFloatNumberAreRefused() {
        // obd-n9t: the gauge takes float numbers; 100 and 100.000001 are the same one
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setMinText("100");
        e.setMaxText("100.000001");
        Validation v = e.save();
        assertFalse(v.isValid());
        assertNull(v.minError());
        assertEquals(FieldError.MIN_NOT_BELOW_MAX, v.maxError());
        assertNull(v.preferences());

        e.setMinText("16383.7499999"); // against the standard maximum 16383.75
        e.setMaxText("");
        v = e.save();
        assertEquals(FieldError.MIN_NOT_BELOW_MAX, v.minError());
        assertNull(v.maxError());
        assertSame(DisplayPreferences.NONE, store.get(RPM));
        assertTrue(heard.isEmpty());
    }

    @Test
    public void uiDisp03_oneEndIsCheckedAgainstTheStandardRange() {
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setMinText("20000"); // above the standard maximum 16383.75
        Validation v = e.save();
        assertEquals(FieldError.MIN_NOT_BELOW_MAX, v.minError());
        assertNull(v.maxError());

        e.setMinText("");
        e.setMaxText("-5"); // below the standard minimum 0
        v = e.save();
        assertNull(v.minError());
        assertEquals(FieldError.MIN_NOT_BELOW_MAX, v.maxError());
        assertSame(DisplayPreferences.NONE, store.get(RPM));
    }

    @Test
    public void uiDisp03_unparsableNumbersAreRefusedOnTheirField() {
        for (String bad : new String[] {"abc", "12x", "1.2.3", "1,5", "--3", "∞", "NaN", "1e3"}) {
            ValueDisplayEditor e = open(RPM, RPM_DEF);
            e.setMinText(bad);
            e.setMaxText("7000");
            Validation v = e.save();
            assertEquals(bad, FieldError.NOT_A_NUMBER, v.minError());
            assertNull(bad, v.maxError());

            e.setMinText("0");
            e.setMaxText(bad);
            v = e.save();
            assertNull(bad, v.minError());
            assertEquals(bad, FieldError.NOT_A_NUMBER, v.maxError());
        }
        assertSame(DisplayPreferences.NONE, store.get(RPM));
        assertTrue(heard.isEmpty());
    }

    @Test
    public void uiDisp03_bothFieldsCanBeRefusedAtOnce() {
        ValueDisplayEditor e = open(RPM, RPM_DEF);
        e.setMinText("low");
        e.setMaxText("high");
        Validation v = e.validate();
        assertEquals(FieldError.NOT_A_NUMBER, v.minError());
        assertEquals(FieldError.NOT_A_NUMBER, v.maxError());
    }

    @Test
    public void uiDisp03_withoutAStandardRangeBothEndsAreNeeded() {
        ValueDisplayEditor e = open(CUSTOM, CUSTOM_DEF);
        e.setMaxText("250");
        Validation v = e.save();
        assertEquals(FieldError.NEEDS_BOTH_ENDS, v.minError());
        assertNull(v.maxError());

        e.setMaxText("");
        e.setMinText("50");
        v = e.save();
        assertNull(v.minError());
        assertEquals(FieldError.NEEDS_BOTH_ENDS, v.maxError());

        e.setMaxText("250");
        assertTrue(e.save().isValid());
        assertEquals(50, store.get(CUSTOM).scaleMin(), 0);
        assertEquals(250, store.get(CUSTOM).scaleMax(), 0);
    }

    @Test
    public void numbersAreReadInTheDeviceLocaleWithKeyboardFallbacks() {
        ValueDisplayEditor us = open(RPM, RPM_DEF, Units.UnitSystem.METRIC, Locale.US);
        assertEquals(-5, us.parse(" -5 "), 0);
        assertEquals(1.5, us.parse("1.5"), 0);
        assertTrue(Double.isNaN(us.parse("1,000")));

        ValueDisplayEditor german = open(RPM, RPM_DEF, Units.UnitSystem.METRIC, Locale.GERMANY);
        assertEquals(1.5, german.parse("1,5"), 0);
        assertEquals(1.5, german.parse("1.5"), 0); // a keyboard with only a full stop

        // Swedish may use U+2212 as its minus sign; an ASCII hyphen still reads as minus.
        ValueDisplayEditor swedish = open(RPM, RPM_DEF, Units.UnitSystem.METRIC, Locale.forLanguageTag("sv-SE"));
        assertEquals(-5, swedish.parse("-5"), 0);
    }

    // ---- the current value (ui-spec 2.6): "n/a" when not available, numbers in the device locale

    private static final ValueKey VOLTAGE = ValueKey.of(0x01, 0x42, "voltage");
    private static final ValueDefinition VOLTAGE_DEF = ValueDefinition
            .builder(ValueDefinition.Source.STANDARD, 0x01, 0x42, "voltage")
            .label("Control module voltage").unitMetric("V").decimals(1).range(0, 65.535).build();

    private final ValueStore values = new ValueStore(null, new VirtualClock(1_000_000L));

    private static DecodedValue reading(ValueKey key, String unit, int decimals, double value, String text) {
        return DecodedValue.computed(key.service(), key.pid(), key.field(), "v", unit, decimals, value, text);
    }

    @Test
    public void current_beforeTheFirstReadingThereIsNoText() {
        assertNull(open(VOLTAGE, VOLTAGE_DEF).currentText(values));
    }

    @Test
    public void current_aReadingShowsItsNumberAndUnit() {
        values.put(reading(VOLTAGE, "V", 1, 13.8, null));

        assertEquals("13.8 V", open(VOLTAGE, VOLTAGE_DEF).currentText(values));
    }

    @Test
    public void current_aPidThatStoppedAnsweringShowsNotAvailable() {
        values.put(reading(VOLTAGE, "V", 1, 13.8, null));
        values.markUnavailable(0x01, 0x42);

        // the store keeps the last reading; it is no longer the current one
        assertEquals("n/a", open(VOLTAGE, VOLTAGE_DEF).currentText(values));
    }

    @Test
    public void current_aPidThatNeverAnsweredShowsNotAvailable() {
        values.markUnavailable(0x01, 0x42);

        assertEquals("n/a", open(VOLTAGE, VOLTAGE_DEF).currentText(values));
    }

    @Test
    public void current_aPidThatAnswersAgainShowsItsNumber() {
        values.put(reading(VOLTAGE, "V", 1, 13.8, null));
        values.markUnavailable(0x01, 0x42);
        values.put(reading(VOLTAGE, "V", 1, 14.1, null));

        assertEquals("14.1 V", open(VOLTAGE, VOLTAGE_DEF).currentText(values));
    }

    @Test
    public void current_theNumberIsWrittenInTheDeviceLocale() {
        values.put(reading(VOLTAGE, "V", 1, 13.8, null));
        values.put(reading(RPM, "rpm", 2, 1726.0, null));

        // as the scale fields and the gauges write it: the locale's separator, no grouping
        Units.UnitSystem metric = Units.UnitSystem.METRIC;
        assertEquals("13,8 V", open(VOLTAGE, VOLTAGE_DEF, metric, Locale.GERMANY).currentText(values));
        assertEquals("1726,00 rpm", open(RPM, RPM_DEF, metric, Locale.GERMANY).currentText(values));
        assertEquals("1726.00 rpm", open(RPM, RPM_DEF).currentText(values));
    }

    @Test
    public void current_theNumberIsShownInTheChosenUnitSystem() {
        values.put(reading(SPEED, "km/h", 0, 60, null));

        assertEquals("60 km/h", open(SPEED, SPEED_DEF).currentText(values));
        assertEquals("37 mph", open(SPEED, SPEED_DEF, Units.UnitSystem.IMPERIAL, Locale.US).currentText(values));
    }

    @Test
    public void current_aReadingMarkedNotAvailableShowsNotAvailable() {
        values.put(reading(VOLTAGE, "V", 1, Double.NaN, null));

        assertEquals("n/a", open(VOLTAGE, VOLTAGE_DEF).currentText(values));
    }

    @Test
    public void current_aTextReadingShowsItsText() {
        ValueKey status = ValueKey.of(0x01, 0x03, "status");
        values.put(reading(status, "", 0, Double.NaN, "Closed loop"));

        assertEquals("Closed loop", open(status, null, Units.UnitSystem.METRIC, Locale.GERMANY).currentText(values));
    }

    @Test
    public void current_aKeyWithoutAnEcuTakesTheNewestReadingFromAnyEcu() {
        values.put(DecodedValue.replayed(0x01, 0x05, "temp", "v", "°C", 0, 83, null, 0x7E8));
        values.put(DecodedValue.replayed(0x01, 0x05, "temp", "v", "°C", 0, 85, null, 0x7E9));

        assertEquals("85 °C", open(ValueKey.of(0x01, 0x05, "temp"), COOLANT_DEF).currentText(values));
        assertEquals("83 °C", open(COOLANT, COOLANT_DEF).currentText(values));
        assertNull(open(new ValueKey(0x01, 0x05, "temp", 0x7EA), COOLANT_DEF).currentText(values));
    }

    @Test
    public void currentObserver_tellsWhenTheLineMayHaveChanged() {
        int[] told = {0};
        ValueDisplayEditor editor = open(VOLTAGE, VOLTAGE_DEF);
        ValueStore.Observer observer = editor.currentObserver(() -> told[0]++);
        ValueStore.Subscription s = values.observe(0x01, 0x42, observer);

        values.put(reading(VOLTAGE, "V", 1, 13.8, null));
        assertEquals("a reading of the value", 1, told[0]);

        values.put(reading(ValueKey.of(0x01, 0x42, "other"), "V", 1, 1.0, null));
        assertEquals("another field of the same PID", 1, told[0]);

        values.markUnavailable(0x01, 0x42);
        assertEquals("the PID stopped answering", 2, told[0]);

        values.clear(0x01);
        assertEquals("the store was cleared", 3, told[0]);

        values.put(reading(VOLTAGE, "V", 1, 13.7, null));
        assertEquals("a reading after the clear", 4, told[0]);
        values.clearVehicleValues();
        assertEquals("the connection to the vehicle ended", 5, told[0]);
        assertNull("no reading is left to show", editor.currentText(values));

        s.cancel();
        values.put(reading(VOLTAGE, "V", 1, 13.9, null));
        assertEquals("after the subscription ended", 5, told[0]);
    }
}
