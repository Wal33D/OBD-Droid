package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;

import org.junit.Test;

import java.util.Locale;

/** obd-jzbs: the freeze frame of a fault code follows the Units setting, as Live Data does. */
public class FreezeFrameTextTest {

    private static final Units.UnitSystem METRIC = Units.UnitSystem.METRIC;
    private static final Units.UnitSystem IMPERIAL = Units.UnitSystem.IMPERIAL;

    @Test
    public void numbersAreInTheChosenUnits() {
        DecodedValue speed = value(0x0D, "km/h", 0, 100, null);
        assertEquals("100 km/h", FaultCodeUiHelper.freezeFrameText(speed, METRIC, Locale.US));
        assertEquals("62 mph", FaultCodeUiHelper.freezeFrameText(speed, IMPERIAL, Locale.US));

        DecodedValue coolant = value(0x05, "°C", 0, 95, null);
        assertEquals("95 °C", FaultCodeUiHelper.freezeFrameText(coolant, METRIC, Locale.US));
        assertEquals("203 °F", FaultCodeUiHelper.freezeFrameText(coolant, IMPERIAL, Locale.US));
    }

    @Test
    public void numbersAreWrittenAsThePhonesLanguageDoes() {
        DecodedValue trim = value(0x06, "%", 1, -2.5, null);
        assertEquals("-2,5 %", FaultCodeUiHelper.freezeFrameText(trim, METRIC, Locale.GERMANY));
    }

    @Test
    public void textAndUnitlessValuesStayAsTheyAre() {
        assertEquals("Closed loop",
                FaultCodeUiHelper.freezeFrameText(value(0x03, "", 0, Double.NaN, "Closed loop"), IMPERIAL, Locale.US));
        assertEquals("3", FaultCodeUiHelper.freezeFrameText(value(0x1C, "", 0, 3, null), IMPERIAL, Locale.US));
    }

    private static DecodedValue value(int pid, String unit, int decimals, double number, String text) {
        return DecodedValue.replayed(0x02, pid, "value", "Test value", unit, decimals, number, text, 0x7E8);
    }
}
