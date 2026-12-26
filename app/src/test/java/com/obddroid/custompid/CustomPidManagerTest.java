package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * What the custom PID manager saves (obd-4vw): only a request the link sends. The link's rule is
 * {@link CustomPidRequest#wireRequest}; CustomValuePollerTest pins which requests it lets through.
 */
public class CustomPidManagerTest {

    /** A manager that keeps what it saves in a list instead of the database. */
    private static final class ListManager extends CustomPidManager {
        final List<String> saved = new ArrayList<>();
        /** The values offered to a saved "Values to read" selection. */
        final List<String> offered = new ArrayList<>();
        /** What the database holds before an update; null for the PID {@link #getPid} makes up. */
        CustomPid before;
        boolean full;

        @Override
        long insert(CustomPid pid) throws CustomPidNumbers.NoneLeftException {
            if (full) {
                throw new CustomPidNumbers.NoneLeftException();
            }
            pid.setReservedPid(0xF184);
            saved.add("insert " + pid.getPidHex());
            return saved.size();
        }

        @Override
        int update(CustomPid pid) {
            saved.add("update " + pid.getPidHex());
            return 1;
        }

        @Override
        void giveReservedPid(CustomPid pid) throws CustomPidNumbers.NoneLeftException {
            if (full) {
                throw new CustomPidNumbers.NoneLeftException();
            }
            pid.setReservedPid(0xF185);
            saved.add("number");
        }

        @Override
        public CustomPid getPid(long id) {
            if (before != null) {
                return before;
            }
            CustomPid pid = pid("221634");
            pid.setReservedPid(id == 1 ? 0xF181 : CustomPid.NO_RESERVED_PID);
            return pid;
        }

        @Override
        public List<CustomPid> getAllPids() {
            return new ArrayList<>();
        }

        @Override
        int delete(long id) {
            saved.add("delete " + id);
            return id == 3 ? 0 : 1;
        }

        @Override
        void offerValue(int reservedPid) {
            offered.add(Integer.toHexString(reservedPid));
        }

        @Override
        void removeSavedKeys(int reservedPid) {
            saved.add("keys " + Integer.toHexString(reservedPid));
        }
    }

    private final ListManager manager = new ListManager();

    private static CustomPid pid(String request) {
        return new CustomPid("Boost", request, "(A*256+B)/10", "kPa");
    }

    // ---- requests the link sends ---------------------------------------------------------------

    @Test
    public void aService22RequestIsAdded() throws Exception {
        assertEquals(1L, manager.addPid(pid("221634")));
        assertEquals(List.of("insert 221634"), manager.saved);
    }

    @Test
    public void aService22RequestIsUpdated() throws Exception {
        assertTrue(manager.updatePid(pid("221634")));
        assertEquals(List.of("update 221634"), manager.saved);
    }

    @Test
    public void everyReadServiceIsSaved() throws Exception {
        for (String request : new String[] {"015C", "020C00", "0902", "2101", "22F190"}) {
            manager.addPid(pid(request));
            manager.updatePid(pid(request));
        }
        assertEquals(10, manager.saved.size());
    }

    @Test
    public void aRequestIsSavedInTheFormTheLinkSends() throws Exception {
        manager.addPid(pid("22 16 34"));
        manager.updatePid(pid(" 22 f1 90 "));
        assertEquals(List.of("insert 221634", "update 22F190"), manager.saved);
    }

    @Test
    public void aRequestOfFiveToSevenBytesIsSaved() throws Exception {
        manager.addPid(pid("2216341635"));
        manager.updatePid(pid("22 16 34 16 35 16 36"));
        assertEquals(List.of("insert 2216341635", "update 22163416351636"), manager.saved);
    }

    // ---- requests the link refuses -------------------------------------------------------------

    @Test
    public void anOddNumberOfHexDigitsIsRefused() {
        assertRefused("221");
        assertRefused("22163");
    }

    @Test
    public void oneByteIsRefused() {
        assertRefused("22");
        assertRefused("01");
    }

    @Test
    public void eightBytesAreRefused() {
        assertRefused("2216341635163616");
        assertRefused("22 16 34 16 35 16 36 16");
    }

    @Test
    public void textThatIsNotHexIsRefused() {
        assertRefused(null);
        assertRefused("");
        assertRefused("22GG");
    }

    @Test
    public void aServiceThatIsNotAReadRequestIsRefused() {
        assertRefused("1A90");
        assertRefused("23001000");
        assertRefused("0400");
    }

    @Test
    public void service01WithAReservedPidNumberIsRefused() {
        assertRefused("01F100");
        assertRefused("01F180");
        assertRefused("01F1FF");
    }

    @Test
    public void aSavedRequestTheLinkRefusesCanBeSwitchedOffButNotOn() {
        CustomPid saved = pid("1A90");
        saved.setEnabled(true);
        assertTrue(manager.disablePid(saved));
        assertFalse(saved.isEnabled());
        assertEquals(List.of("update 1A90"), manager.saved);

        saved.setEnabled(true);
        try {
            manager.updatePid(saved);
            fail("switched on");
        } catch (PidFormulaParser.FormulaException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("service 1A"));
        }
        assertEquals(List.of("update 1A90"), manager.saved);
    }

    @Test
    public void theReasonIsTheOneTheLinkGives() {
        for (String request : new String[] {"221", "22", "1A90", "01F100"}) {
            String reason = CustomPidRequest.refusal(request);
            assertNotNull(request, reason);
            assertEquals(reason, addFailure(request));
            assertEquals(reason, updateFailure(request));
        }
        assertTrue(addFailure("1A90"), addFailure("1A90").contains("service 1A"));
        assertTrue(addFailure("01F100"), addFailure("01F100").contains("F100"));
        assertNull(CustomPidRequest.refusal("221634"));
    }

    @Test
    public void aFormulaThatIsNotValidIsRefusedOnAddAndOnUpdate() {
        CustomPid broken = new CustomPid("Boost", "221634", "(A*", "kPa");
        try {
            manager.addPid(broken);
            fail("added");
        } catch (PidFormulaParser.FormulaException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().startsWith("Invalid formula"));
        }
        try {
            manager.updatePid(broken);
            fail("updated");
        } catch (PidFormulaParser.FormulaException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().startsWith("Invalid formula"));
        }
        assertTrue(manager.saved.isEmpty());
    }

    // ---- reserved numbers (obd-zwm) ------------------------------------------------------------

    @Test
    public void aDeletedPidsSavedKeysGoWithIt() {
        assertTrue(manager.deletePid(1));
        assertEquals(List.of("delete 1", "keys f181"), manager.saved);
    }

    @Test
    public void noKeysAreRemovedWithoutANumberOrWithoutADeletion() {
        assertTrue(manager.deletePid(2));
        assertFalse(manager.deletePid(3));
        assertEquals(List.of("delete 2", "delete 3"), manager.saved);
    }

    @Test
    public void aPidWithoutANumberGetsOneWhenItIsSwitchedOn() throws Exception {
        CustomPid pid = pid("221634");
        manager.updatePid(pid);
        pid.setEnabled(true);
        manager.updatePid(pid);
        manager.updatePid(pid);
        assertEquals(List.of("update 221634", "number", "update 221634", "update 221634"), manager.saved);
    }

    @Test
    public void withoutRoomNothingIsSavedAndAnImportSaysWhyItStopped() {
        manager.full = true;
        assertTrue(addFailure("221634"), addFailure("221634").contains("Delete a custom PID first"));
        CustomPid pid = pid("221634");
        pid.setEnabled(true);
        try {
            manager.updatePid(pid);
            fail("switched on");
        } catch (PidFormulaParser.FormulaException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("Delete a custom PID first"));
        }
        CustomPidManager.ImportResult result = manager.importFromCSV("header\nOil,221634,A,kPa,,,,\n");
        assertEquals(0, result.imported);
        assertTrue(result.stopReason, result.stopReason.contains("Delete a custom PID first"));
        assertTrue(manager.saved.isEmpty());
    }

    @Test
    public void anImportWithRoomSkipsABadLineAndGoesOn() {
        CustomPidManager.ImportResult result = manager.importFromCSV(
                "header\nBad,1A90,A,kPa,,,,x\nOil,221634,A,kPa,,,,x\n");
        assertEquals(1, result.imported);
        assertNull(result.stopReason);
    }

    // ---- a saved "Values to read" selection (obd-md5) ------------------------------------------

    private static CustomPid numbered(boolean enabled) {
        CustomPid pid = pid("221634");
        pid.setReservedPid(0xF181);
        pid.setEnabled(enabled);
        return pid;
    }

    @Test
    public void aPidIsOfferedWhenItIsSwitchedOn() throws Exception {
        manager.before = numbered(false);
        manager.updatePid(numbered(true));
        assertEquals(List.of("f181"), manager.offered);
    }

    @Test
    public void aPidThatGetsItsNumberWhenItIsSwitchedOnIsOfferedUnderIt() throws Exception {
        CustomPid pid = pid("221634");
        pid.setEnabled(true);
        manager.updatePid(pid);
        assertEquals(List.of("f185"), manager.offered);
    }

    @Test
    public void anEditIsNotOffered() throws Exception {
        for (boolean enabled : new boolean[] {true, false}) {
            manager.before = numbered(enabled);
            manager.updatePid(numbered(enabled));
        }
        manager.before = numbered(true);
        manager.disablePid(numbered(true));
        assertTrue(manager.offered.isEmpty());
    }

    @Test
    public void aNewPidIsOfferedOnlyIfItIsOn() throws Exception {
        manager.addPid(pid("221634"));
        assertTrue(manager.offered.isEmpty());
        CustomPid on = pid("221634");
        on.setEnabled(true);
        manager.addPid(on);
        assertEquals(List.of("f184"), manager.offered);
    }

    @Test
    public void aPidThatIsNotSavedIsNotOffered() {
        CustomPid refused = pid("1A90");
        refused.setEnabled(true);
        try {
            manager.updatePid(refused);
            fail("switched on");
        } catch (PidFormulaParser.FormulaException expected) {
            assertTrue(manager.offered.isEmpty());
        }
    }

    /** Neither addPid nor updatePid saves the request, and each gives a reason. */
    private void assertRefused(String request) {
        String onAdd = addFailure(request);
        String onUpdate = updateFailure(request);
        assertNotNull("\"" + request + "\" was added", onAdd);
        assertNotNull("\"" + request + "\" was updated", onUpdate);
        assertTrue(onAdd.length() > 0 && onUpdate.length() > 0);
        assertTrue("saved " + manager.saved, manager.saved.isEmpty());
    }

    /** The reason addPid gives for refusing the request, or null if it saved it. */
    private String addFailure(String request) {
        try {
            manager.addPid(pid(request));
            return null;
        } catch (PidFormulaParser.FormulaException e) {
            return e.getMessage();
        }
    }

    /** The reason updatePid gives for refusing the request, or null if it saved it. */
    private String updateFailure(String request) {
        try {
            manager.updatePid(pid(request));
            return null;
        } catch (PidFormulaParser.FormulaException e) {
            return e.getMessage();
        }
    }
}
