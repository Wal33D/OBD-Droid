package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;

import com.obddroid.connection.LiveSelection;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

/** The saved Live Data reports write a value that stopped answering as "n/a" (obd-ypmk). */
public class LiveDataReportTest {

    private static final String HEADER = "PID,Description,Value,Units\n";
    private static final String SPEED_LINE = "\"01/0D/value@7E8\",\"Speed\",\"60.0\",\"km/h\"\n";

    private final ValueStore store = new ValueStore(null, () -> 1000);
    private final LiveDataReport report = new LiveDataReport(store, LiveSelection.all());

    @Test
    public void csvWritesNotAvailableUntilTheValueAnswersAgain() {
        put(0x0C, "Engine \"speed\"", "rpm", 3200);
        put(0x0D, "Speed", "km/h", 60);
        assertEquals(HEADER + rpmLine("3200.0") + SPEED_LINE, report.csv());

        store.markUnavailable(0x01, 0x0C);
        assertEquals(HEADER + rpmLine("n/a") + SPEED_LINE, report.csv());

        put(0x0C, "Engine \"speed\"", "rpm", 900);
        assertEquals(HEADER + rpmLine("900.0") + SPEED_LINE, report.csv());
    }

    @Test
    public void jsonWritesNotAvailableUntilTheValueAnswersAgain() {
        put(0x0C, "Engine speed", "rpm", 3200);
        assertEquals(3200.0, report.pids().get("01/0C/value@7E8").get("value"));

        store.markUnavailable(0x01, 0x0C);
        assertEquals("n/a", report.pids().get("01/0C/value@7E8").get("value"));
        assertEquals("rpm", report.pids().get("01/0C/value@7E8").get("units"));

        put(0x0C, "Engine speed", "rpm", 900);
        assertEquals(900.0, report.pids().get("01/0C/value@7E8").get("value"));
    }

    private static String rpmLine(String value) {
        return "\"01/0C/value@7E8\",\"Engine \"\"speed\"\"\",\"" + value + "\",\"rpm\"\n";
    }

    private void put(int pid, String name, String unit, double value) {
        store.put(DecodedValue.replayed(0x01, pid, "value", name, unit, 0, value, null, 0x7E8));
    }
}
