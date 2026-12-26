package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * An import offers the settings of the file for the PIDs that are there already (obd-d0bi). The
 * PIDs are invented.
 */
public class CustomPidImportSettingsTest {

    private static final String OLD_HEADER = "Name,PID Hex,Formula,Units,Make,Model,Years,Description\n";
    private static final String HEADER =
            "Name,PID Hex,Formula,Units,Make,Model,Years,Description,Minimum,Maximum,Update Period (ms),Enabled\n";

    /** Works like the database: what it hands out are copies, and only an update changes a saved PID. */
    private static final class Phone extends CustomPidManager {
        final List<CustomPid> saved = new ArrayList<>();
        final List<Integer> offered = new ArrayList<>();
        int updates;
        boolean noNumberLeft;

        @Override
        long insert(CustomPid pid) {
            pid.setId(saved.size() + 1);
            pid.setReservedPid(0xF180 + saved.size());
            saved.add(copy(pid));
            return pid.getId();
        }

        @Override
        int update(CustomPid pid) {
            for (int i = 0; i < saved.size(); i++) {
                if (saved.get(i).getId() == pid.getId()) {
                    saved.set(i, copy(pid));
                    updates++;
                    return 1;
                }
            }
            return 0;
        }

        @Override
        void giveReservedPid(CustomPid pid) throws CustomPidNumbers.NoneLeftException {
            if (noNumberLeft) {
                throw new CustomPidNumbers.NoneLeftException();
            }
            pid.setReservedPid(0xF1F0);
        }

        @Override
        public CustomPid getPid(long id) {
            for (CustomPid pid : saved) {
                if (pid.getId() == id) {
                    return copy(pid);
                }
            }
            return null;
        }

        @Override
        public List<CustomPid> getAllPids() {
            List<CustomPid> copies = new ArrayList<>();
            for (CustomPid pid : saved) {
                copies.add(copy(pid));
            }
            return copies;
        }

        @Override
        void offerValue(int reservedPid) {
            offered.add(reservedPid);
        }

        private static CustomPid copy(CustomPid pid) {
            CustomPid copy = new CustomPid(pid.getName(), pid.getPidHex(), pid.getFormula(), pid.getUnits());
            copy.setId(pid.getId());
            copy.setReservedPid(pid.getReservedPid());
            copy.setVehicleMake(pid.getVehicleMake());
            copy.setVehicleModel(pid.getVehicleModel());
            copy.setVehicleYears(pid.getVehicleYears());
            copy.setMinValue(pid.getMinValue());
            copy.setMaxValue(pid.getMaxValue());
            copy.setUpdatePeriod(pid.getUpdatePeriod());
            copy.setEnabled(pid.isEnabled());
            return copy;
        }
    }

    private final Phone from = new Phone();
    private final Phone to = new Phone();

    private static CustomPid pid(String name, String make) {
        CustomPid pid = new CustomPid(name, "221634", "(A*256+B)/10", "kPa");
        pid.setVehicleMake(make);
        return pid;
    }

    private static CustomPid changed(CustomPid pid, int max) {
        pid.setMinValue(-20);
        pid.setMaxValue(max);
        pid.setUpdatePeriod(250);
        pid.setEnabled(true);
        return pid;
    }

    /** The settings of each saved PID. */
    private static List<String> settings(Phone phone) {
        List<String> all = new ArrayList<>();
        for (CustomPid pid : phone.saved) {
            all.add(pid.getMinValue() + " to " + pid.getMaxValue() + ", " + pid.getUpdatePeriod() + " ms, "
                    + pid.isEnabled());
        }
        return all;
    }

    /** A backup with two samples changed, for a phone where all three samples are untouched. */
    private void backUpChangedSamples() throws Exception {
        from.addPid(changed(pid("Boost", "Madeup"), 300));
        from.addPid(changed(pid("Knock", "Madeup"), 90));
        from.addPid(pid("Oil", "Madeup"));
        for (String name : new String[] {"Boost", "Knock", "Oil"}) {
            to.addPid(pid(name, "Madeup"));
        }
    }

    @Test
    public void yesGivesTheUntouchedSamplesTheSettingsOfTheFile() throws Exception {
        backUpChangedSamples();
        CustomPidManager.ImportResult result = to.importFromCSV(from.exportToCSV());
        assertEquals("2 PIDs are already here with other settings. Use the settings from the file?",
                result.question());

        result = to.useSettingsFromFile(result);
        assertEquals(settings(from), settings(to));
        assertEquals("the untouched one is not written", 2, to.updates);
        assertEquals("the values are read now", List.of(0xF180, 0xF181), to.offered);
        assertEquals(2, result.changed);
        assertNull("asked once", result.question());
        assertEquals("Imported 0 PIDs from CSV. 3 were already there. "
                + "2 were changed to the settings from the file.", result.message("CSV"));
        assertNull("the same settings ask nothing", to.importFromCSV(from.exportToCSV()).question());
    }

    @Test
    public void noKeepsWhatIsHere() throws Exception {
        backUpChangedSamples();
        List<String> before = settings(to);
        CustomPidManager.ImportResult result = to.importFromCSV(from.exportToCSV());
        assertEquals(before, settings(to));
        assertEquals(0, to.updates);
        assertEquals("Imported 0 PIDs from CSV. 3 were already there. "
                + "0 were changed to the settings from the file.", result.message("CSV"));
    }

    @Test
    public void aJsonBackupAsksToo() throws Exception {
        backUpChangedSamples();
        to.useSettingsFromFile(to.importFromJSON(from.exportToJSON()));
        assertEquals(settings(from), settings(to));
    }

    @Test
    public void eachSettingAloneIsAskedAbout() throws Exception {
        to.addPid(pid("Boost", ""));
        for (String settings : new String[] {"1,0,1000,false", "0,1,1000,false", "0,0,999,false", "0,0,1000,true"}) {
            assertEquals(settings, "1 PID is already here with other settings. Use the settings from the file?",
                    to.importFromCSV(HEADER + "Boost,221634,(A*256+B)/10,kPa,,,,," + settings + "\n").question());
        }
        assertNull(to.importFromCSV(HEADER + "Boost,221634,(A*256+B)/10,kPa,,,,,0,0,1000,false\n").question());
    }

    @Test
    public void aSettingTheFileDoesNotGiveIsKept() throws Exception {
        to.addPid(changed(pid("Boost", ""), 300));
        assertNull(to.importFromCSV(OLD_HEADER + "Boost,221634,(A*256+B)/10,kPa,,,,\n").question());
        to.useSettingsFromFile(to.importFromCSV(HEADER + "Boost,221634,(A*256+B)/10,kPa,,,,,,400,,\n"));
        assertEquals(List.of("-20 to 400, 250 ms, true"), settings(to));
    }

    @Test
    public void pidsThatDifferInTheVehicleGetTheirOwnSettings() throws Exception {
        from.addPid(changed(pid("Boost", "Invented"), 100));
        from.addPid(changed(pid("Boost", "Madeup"), 200));
        to.addPid(pid("Boost", "Madeup"));
        to.addPid(pid("Boost", "Invented"));
        to.useSettingsFromFile(to.importFromCSV(from.exportToCSV()));
        assertEquals(List.of("-20 to 200, 250 ms, true", "-20 to 100, 250 ms, true"), settings(to));
    }

    // ---- the same PID for another vehicle (obd-1om3) --------------------------------------------

    /** The vehicle and the highest value of each saved PID. */
    private static List<String> vehicles(Phone phone) {
        List<String> all = new ArrayList<>();
        for (CustomPid pid : phone.saved) {
            all.add(pid.getVehicleMake() + " " + pid.getMaxValue());
        }
        return all;
    }

    /** Imports what {@link #from} has a second time: every PID is there now, with the same settings. */
    private void assertASecondImportAddsNothing() throws Exception {
        List<String> before = vehicles(to);
        CustomPidManager.ImportResult again = to.importFromCSV(from.exportToCSV());
        assertEquals(0, again.imported);
        assertEquals(from.saved.size(), again.alreadyThere);
        assertNull(again.question());
        assertEquals(before, vehicles(to));
    }

    @Test
    public void aBackupGivesBackThePidOfTheVehicleThatIsNotHere() throws Exception {
        from.addPid(pid("Boost", "Madeup"));
        from.addPid(pid("Boost", "Invented"));
        to.addPid(pid("Boost", "Madeup"));
        CustomPidManager.ImportResult result = to.importFromCSV(from.exportToCSV());
        assertEquals("Imported 1 PIDs from CSV. 1 was already there.", result.message("CSV"));
        assertNull(result.question());
        assertEquals(List.of("Madeup 0", "Invented 0"), vehicles(to));
        assertASecondImportAddsNothing();
    }

    @Test
    public void aPidForAnotherVehicleIsAddedAndLeavesTheOneHereAlone() throws Exception {
        from.addPid(changed(pid("Boost", "Invented"), 200));
        to.addPid(pid("Boost", "Madeup"));
        CustomPidManager.ImportResult result = to.importFromJSON(from.exportToJSON());
        assertNull(result.question());
        assertEquals(1, result.imported);
        assertEquals(0, result.alreadyThere);
        assertEquals(List.of("Madeup 0", "Invented 200"), vehicles(to));
        assertASecondImportAddsNothing();
    }

    @Test
    public void aPidForOneVehicleDoesNotGetTheSettingsForAnother() throws Exception {
        from.addPid(changed(pid("Boost", "Invented"), 100));
        from.addPid(changed(pid("Boost", "Madeup"), 200));
        to.addPid(pid("Boost", "Madeup"));
        CustomPidManager.ImportResult result = to.useSettingsFromFile(to.importFromCSV(from.exportToCSV()));
        assertEquals(1, result.changed);
        assertEquals(List.of("Madeup 200", "Invented 100"), vehicles(to));
        assertASecondImportAddsNothing();
    }

    @Test
    public void theModelAndTheYearsAreOfTheVehicleToo() throws Exception {
        to.addPid(pid("Boost", "Madeup"));
        String file = HEADER + "Boost,221634,(A*256+B)/10,kPa,Madeup,One,,,,,,\n"
                + "Boost,221634,(A*256+B)/10,kPa,Madeup,,2001,,,,,\n"
                + "Boost,221634,(A*256+B)/10,kPa,Madeup,,,,,,,\n";
        assertEquals(2, to.importFromCSV(file).imported);
        assertEquals(0, to.importFromCSV(file).imported);
        assertEquals(3, to.saved.size());
    }

    @Test
    public void aPidThatNamesNoVehicleIsTheSameAsOneThatDoes() throws Exception {
        for (String[] makes : new String[][] {{"", "Madeup"}, {"Madeup", ""}}) {
            Phone phone = new Phone();
            phone.addPid(pid("Boost", makes[0]));
            CustomPidManager.ImportResult result = phone.importFromCSV(HEADER
                    + "Boost,221634,(A*256+B)/10,kPa," + makes[1] + ",,,,0,200,,\n");
            assertEquals(0, result.imported);
            assertEquals(1, phone.useSettingsFromFile(result).changed);
            assertEquals(List.of(makes[0] + " 200"), vehicles(phone));
        }
    }

    @Test
    public void aLaterLineForTheSameVehicleGoesFirst() throws Exception {
        from.addPid(changed(pid("Boost", "Invented"), 100));
        from.addPid(changed(pid("Boost", ""), 200));
        to.addPid(pid("Boost", ""));
        to.useSettingsFromFile(to.importFromCSV(from.exportToCSV()));
        assertEquals(List.of(" 200", "Invented 100"), vehicles(to));
        assertASecondImportAddsNothing();
    }

    @Test
    public void aPidThatNamesNoVehicleStandsForOneVehicleOnly() throws Exception {
        from.addPid(changed(pid("Boost", "Invented"), 100));
        from.addPid(changed(pid("Boost", "Madeup"), 200));
        to.addPid(pid("Boost", ""));
        to.useSettingsFromFile(to.importFromCSV(from.exportToCSV()));
        assertEquals(List.of(" 100", "Madeup 200"), vehicles(to));
        assertASecondImportAddsNothing();
    }

    @Test
    public void aPidThatCannotBeSwitchedOnIsSkippedWithTheReason() throws Exception {
        backUpChangedSamples();
        to.saved.get(0).setReservedPid(CustomPid.NO_RESERVED_PID);
        to.noNumberLeft = true;
        CustomPidManager.ImportResult result = to.useSettingsFromFile(to.importFromCSV(from.exportToCSV()));
        assertEquals(1, result.changed);
        assertFalse(result.isComplete());
        assertEquals(1, result.skipped.size());
        assertTrue(result.skipped.get(0), result.skipped.get(0).startsWith("Line 2 (Boost): "));
        assertTrue(result.skipped.get(0), result.skipped.get(0).contains("Delete a custom PID first"));
        assertEquals("0 to 0, 1000 ms, false", settings(to).get(0));
    }
}
