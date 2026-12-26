package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** Custom PIDs exported as CSV come back equal, and the user hears what did not (obd-payn). The PIDs are invented. */
public class CustomPidCsvTest {

    private static final String OLD_HEADER = "Name,PID Hex,Formula,Units,Make,Model,Years,Description\n";
    private static final String HEADER =
            "Name,PID Hex,Formula,Units,Make,Model,Years,Description,Minimum,Maximum,Update Period (ms),Enabled\n";

    private final CustomPidJsonTest.ListManager from = new CustomPidJsonTest.ListManager();
    private final CustomPidJsonTest.ListManager to = new CustomPidJsonTest.ListManager();

    private static CustomPid pid(String name) {
        return new CustomPid(name, "221634", "(A*256+B)/10", "kPa");
    }

    private void assertComesBackEqual() {
        CustomPidManager.ImportResult result = to.importFromCSV(from.exportToCSV());
        assertTrue(result.message("CSV"), result.isComplete());
        assertEquals(CustomPidJsonTest.fields(from), CustomPidJsonTest.fields(to));
    }

    // ---- a round trip --------------------------------------------------------------------------

    @Test
    public void limitsPeriodAndOnOffStateComeBack() throws Exception {
        CustomPid on = pid("On");
        on.setMinValue(-20);
        on.setMaxValue(300);
        on.setUpdatePeriod(250);
        on.setEnabled(true);
        from.addPid(on);
        from.addPid(pid("Off"));
        assertComesBackEqual();
        assertEquals("-20 to 300, 250 ms, true", CustomPidJsonTest.fields(to).get(8));
    }

    @Test
    public void quotesAndCommasComeBack() throws Exception {
        CustomPid gauge = pid("6\" gauge, \"left\"");
        gauge.setUnits("\"Hg");
        gauge.setVehicleModel("One, Two");
        gauge.setDescription("\"");
        from.addPid(gauge);
        from.addPid(pid("\""));
        assertComesBackEqual();
    }

    @Test
    public void lineBreaksComeBack() throws Exception {
        CustomPid gauge = pid("Gauge");
        gauge.setDescription("first line\nsecond, \"quoted\" line\n\nlast line\n");
        from.addPid(gauge);
        from.addPid(pid("Next"));
        assertComesBackEqual();
    }

    @Test
    public void aPidWithoutUnitsComesBackWithoutUnits() throws Exception {
        CustomPid bare = pid("Bare");
        bare.setUnits(null);
        from.addPid(bare);
        assertComesBackEqual();
    }

    @Test
    public void twoPidsThatDifferOnlyInTheVehicleBothComeBack() throws Exception {
        for (String make : new String[] {"Madeup", "Invented"}) {
            CustomPid pid = pid("Boost");
            pid.setVehicleMake(make);
            from.addPid(pid);
        }
        assertComesBackEqual();
    }

    // ---- files of earlier versions, and files written by hand ----------------------------------

    @Test
    public void anOldFileIsImportedWithTheDefaults() {
        CustomPidManager.ImportResult result = to.importFromCSV(OLD_HEADER
                + "\"6\"\" gauge\",\"221634\",\"A\",\"in\"Hg\",\"Madeup\",\"One, Two\",\"2001\",\"text\"\n"
                + "Oil,2101,A-48,C,,,,hot, engine oil\r\n");
        assertTrue(result.message("CSV"), result.isComplete());
        assertEquals(List.of("6\" gauge", "221634", "A", "in\"Hg", "Madeup", "One, Two", "2001", "text",
                "0 to 0, 1000 ms, false",
                "Oil", "2101", "A-48", "C", "", "", "", "hot", "0 to 0, 1000 ms, false"),
                CustomPidJsonTest.fields(to));
    }

    @Test
    public void aFileSavedByASpreadsheetIsImported() {
        CustomPidManager.ImportResult result = to.importFromCSV(HEADER.trim() + "\r\n"
                + "6\" gauge,221634,A,kPa, \"Madeup\" ,,,,-5,90,,TRUE\r\n\r\n"
                + "Oil,2101,A,C,,,,,,,500,0");
        assertTrue(result.message("CSV"), result.isComplete());
        assertEquals(List.of("6\" gauge", "221634", "A", "kPa", "Madeup", "", "", "", "-5 to 90, 1000 ms, true",
                "Oil", "2101", "A", "C", "", "", "", "", "0 to 0, 500 ms, false"), CustomPidJsonTest.fields(to));
    }

    // ---- what is not imported ------------------------------------------------------------------

    @Test
    public void everySkippedRowIsCountedWithItsLineAndReason() {
        CustomPidManager.ImportResult result = to.importFromCSV(HEADER
                + "Long,221634,A,kPa,,,,\"two\nlines\",0,9,1000,false\n"
                + "Short,221634,A,kPa\n"
                + "Bad,1A90,A,kPa,,,,,0,9,1000,false\n"
                + "Limit,221634,A,kPa,,,,,low,9,1000,false\n"
                + "State,221634,A,kPa,,,,,0,9,1000,maybe\n"
                + "Oil,2101,A,kPa,,,,,0,9,1000,false\n");
        assertEquals(2, result.imported);
        assertEquals(List.of("Line 4: 4 columns instead of 12",
                "Line 5 (Bad): " + CustomPidRequest.refusal("1A90"),
                "Line 6 (Limit): minimum \"low\" is not a whole number",
                "Line 7 (State): enabled \"maybe\" is not true or false"), result.skipped);
        assertNull(result.stopReason);
        assertFalse(result.isComplete());
        String message = result.message("CSV");
        assertTrue(message, message.startsWith("Imported 2 PIDs from CSV.\n\nSkipped 4:\nLine 4: 4 columns"));
    }

    @Test
    public void aQuoteThatIsNotClosedStopsTheImportWithAReason() {
        CustomPidManager.ImportResult result = to.importFromCSV(HEADER
                + "Oil,2101,A,kPa,,,,,0,9,1000,false\n"
                + "\"Open,221634,A,kPa,,,,,0,9,1000,false\n"
                + "Next,221634,A,kPa,,,,,0,9,1000,false\n");
        assertEquals(1, result.imported);
        assertTrue(result.stopReason, result.stopReason.contains("line 3 is not closed"));
        assertTrue(result.message("CSV"), result.message("CSV").endsWith("The import stopped: " + result.stopReason));
    }

    @Test
    public void aSecondImportAddsNoneEvenWithoutRoom() throws Exception {
        from.addPid(pid("6\" gauge"));
        from.addPid(pid("Boost"));
        to.importFromCSV(from.exportToCSV());
        to.room = 2;
        CustomPidManager.ImportResult result = to.importFromCSV(from.exportToCSV());
        assertEquals(0, result.imported);
        assertEquals(2, result.alreadyThere);
        assertEquals(2, to.pids.size());
        assertEquals("Imported 0 PIDs from CSV. 2 were already there.", result.message("CSV"));
    }

    @Test
    public void aPidWithAnotherNameRequestOrFormulaIsNotThereAlready() throws Exception {
        to.addPid(pid("Boost"));
        CustomPidManager.ImportResult result = to.importFromCSV(HEADER
                + "Boost,22 16 34,(A*256+B)/10,kPa,,,,,,,,\n"
                + "Boost 2,221634,(A*256+B)/10,kPa,,,,,,,,\n"
                + "Boost,221635,(A*256+B)/10,kPa,,,,,,,,\n"
                + "Boost,221634,A,kPa,,,,,,,,\n");
        assertEquals(1, result.alreadyThere);
        assertEquals(3, result.imported);
    }
}
