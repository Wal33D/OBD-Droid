package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Custom PIDs exported as JSON are JSON, and come back from it (obd-hcnl). The PIDs are invented. */
public class CustomPidJsonTest {

    /** A manager that keeps its PIDs in a list instead of the database. */
    private static final class ListManager extends CustomPidManager {
        final List<CustomPid> pids = new ArrayList<>();
        int room = 100;

        @Override
        long insert(CustomPid pid) throws CustomPidNumbers.NoneLeftException {
            if (pids.size() == room) {
                throw new CustomPidNumbers.NoneLeftException();
            }
            pids.add(pid);
            return pids.size();
        }

        @Override
        public List<CustomPid> getAllPids() {
            return pids;
        }
    }

    private final ListManager from = new ListManager();
    private final ListManager to = new ListManager();

    private void addTwo() throws Exception {
        CustomPid gauge = new CustomPid("6\" gauge, left", "221634", "(A*256+B)/10", "kPa");
        gauge.setVehicleMake("Madeup");
        gauge.setVehicleModel("One, Two");
        gauge.setVehicleYears("2001-2002");
        gauge.setDescription("first line\nsecond line");
        from.addPid(gauge);
        from.addPid(new CustomPid("Oil", "2101", "A-48", "°C"));
    }

    private static List<String> fields(ListManager manager) {
        List<String> all = new ArrayList<>();
        for (CustomPid pid : manager.pids) {
            for (String field : new String[] {pid.getName(), pid.getPidHex(), pid.getFormula(), pid.getUnits(),
                    pid.getVehicleMake(), pid.getVehicleModel(), pid.getVehicleYears(), pid.getDescription()}) {
                all.add(field == null ? "" : field);
            }
        }
        return all;
    }

    @Test
    public void theExportIsJsonAndComesBackEqual() throws Exception {
        addTwo();
        String text = from.exportToJSON();
        JSONArray array = new JSONArray(text);
        assertEquals(2, array.length());
        assertEquals("221634", array.getJSONObject(0).getString("pid_hex"));
        assertEquals("", array.getJSONObject(1).getString("make"));

        CustomPidManager.ImportResult result = to.importFromJSON(text);
        assertEquals(2, result.imported);
        assertNull(result.stopReason);
        assertEquals(fields(from), fields(to));
    }

    @Test
    public void anOldJsonFileWithCsvTextIsStillImported() throws Exception {
        from.addPid(new CustomPid("Boost", "221634", "(A*256+B)/10", "kPa"));
        from.addPid(new CustomPid("Oil", "2101", "A-48", "°C"));
        CustomPidManager.ImportResult result = to.importFromJSON(from.exportToCSV());
        assertEquals(2, result.imported);
        assertNull(result.stopReason);
        assertEquals(fields(from), fields(to));
    }

    @Test
    public void brokenJsonImportsNothingAndGivesAReason() throws Exception {
        addTwo();
        String text = from.exportToJSON();
        for (String broken : new String[] {"", "hello", "{}", "[1]", text.substring(0, text.length() - 5)}) {
            CustomPidManager.ImportResult result = to.importFromJSON(broken);
            assertEquals(broken, 0, result.imported);
            assertTrue(broken, result.stopReason.contains("not a JSON list"));
        }
        assertTrue(to.pids.isEmpty());
    }

    @Test
    public void aRefusedPidIsSkippedAndTheRestIsImported() {
        CustomPidManager.ImportResult result = to.importFromJSON("[{\"name\":\"Bad\",\"pid_hex\":\"1A90\",\"formula\":\"A\"},"
                + "{\"name\":\"None\",\"formula\":\"A\"},"
                + "{\"name\":\"Oil\",\"pid_hex\":\"22 16 34\",\"formula\":\"A\",\"units\":null}]");
        assertEquals(1, result.imported);
        assertNull(result.stopReason);
        assertEquals("221634", to.pids.get(0).getPidHex());
        assertEquals("", to.pids.get(0).getUnits());
    }

    @Test
    public void withoutRoomTheImportSaysWhyItStopped() throws Exception {
        addTwo();
        to.room = 1;
        CustomPidManager.ImportResult result = to.importFromJSON(from.exportToJSON());
        assertEquals(1, result.imported);
        assertTrue(result.stopReason, result.stopReason.contains("Delete a custom PID first"));
    }
}
