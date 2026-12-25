package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.connection.ObdLink.CustomValue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A custom PID keeps its reserved number (obd-zwm). The rows are held in a list here, with the
 * rules {@link CustomPidDatabase} applies to its tables; the SQL itself is not run.
 */
public class CustomPidNumbersTest {

    private static final int FIRST = CustomPidIntegration.FIRST_CUSTOM_PID;
    private static final int COUNT = CustomPidIntegration.MAX_CUSTOM_VALUES;

    private final List<CustomPid> rows = new ArrayList<>();
    private final List<Integer> freed = new ArrayList<>();
    private long lastId;

    private static CustomPid pid(long id, String name, boolean enabled) {
        CustomPid pid = new CustomPid(name, "221634", "A", "kPa");
        pid.setId(id);
        pid.setEnabled(enabled);
        return pid;
    }

    private CustomPid add(String name) throws Exception {
        List<Integer> used = new ArrayList<>();
        for (CustomPid row : rows) {
            used.add(row.getReservedPid());
        }
        CustomPid pid = pid(++lastId, name, true);
        pid.setReservedPid(CustomPidNumbers.next(used, freed));
        freed.remove((Integer) pid.getReservedPid());
        rows.add(pid);
        return pid;
    }

    private void delete(CustomPid pid) {
        rows.remove(pid);
        freed.add(pid.getReservedPid());
    }

    /** The numbers the enabled custom PIDs are loaded under, by label, in name order. */
    private Map<String, Integer> loaded() {
        List<CustomPid> enabled = new ArrayList<>();
        for (CustomPid row : rows) {
            if (row.isEnabled()) {
                enabled.add(row);
            }
        }
        enabled.sort(Comparator.comparing(CustomPid::getName));
        Map<String, Integer> numbers = new LinkedHashMap<>();
        for (CustomValue value : CustomPidIntegration.toCustomValues(enabled)) {
            numbers.put(value.definition().label(), value.definition().pid());
        }
        return numbers;
    }

    // ---- the numbers stay ----------------------------------------------------------------------

    @Test
    public void addingLeavesTheOtherNumbersAlone() throws Exception {
        add("Boost");
        add("Oil");
        add("Ambient");
        assertEquals(Map.of("Boost", FIRST, "Oil", FIRST + 1, "Ambient", FIRST + 2), loaded());
    }

    @Test
    public void disablingAndEnablingLeavesEveryNumberAlone() throws Exception {
        CustomPid boost = add("Boost");
        add("Oil");
        add("Speed");
        boost.setEnabled(false);
        assertEquals(Map.of("Oil", FIRST + 1, "Speed", FIRST + 2), loaded());
        boost.setEnabled(true);
        assertEquals(Map.of("Boost", FIRST, "Oil", FIRST + 1, "Speed", FIRST + 2), loaded());
    }

    @Test
    public void renamingLeavesEveryNumberAlone() throws Exception {
        CustomPid boost = add("Boost");
        add("Oil");
        boost.setName("Turbo");
        assertEquals(Map.of("Turbo", FIRST, "Oil", FIRST + 1), loaded());
    }

    @Test
    public void deletingLeavesTheOtherNumbersAlone() throws Exception {
        CustomPid boost = add("Boost");
        add("Oil");
        delete(boost);
        assertEquals(Map.of("Oil", FIRST + 1), loaded());
        add("Boost");
        assertEquals(Map.of("Oil", FIRST + 1, "Boost", FIRST + 2), loaded());
    }

    @Test
    public void aCustomPidWithoutANumberIsNotLoaded() {
        rows.add(pid(1, "Boost", true));
        assertTrue(loaded().isEmpty());
    }

    // ---- which number a new one gets -----------------------------------------------------------

    @Test
    public void deletedNumbersAreReusedLastAndTheFirstDeletedFirst() throws Exception {
        CustomPid a = add("a");
        CustomPid b = add("b");
        delete(b);
        delete(a);
        for (int i = 2; i < COUNT; i++) {
            assertEquals(FIRST + i, add("n" + i).getReservedPid());
        }
        assertEquals(FIRST + 1, add("c").getReservedPid());
        assertEquals(FIRST, add("d").getReservedPid());
    }

    @Test
    public void withEveryNumberTakenANewOneIsRefusedWithTheReason() throws Exception {
        CustomPid first = add("first");
        for (int i = 1; i < COUNT; i++) {
            add("n" + i);
        }
        try {
            add("one too many");
            fail("added");
        } catch (CustomPidNumbers.NoneLeftException expected) {
            assertEquals("All 128 places for custom PIDs are taken. Delete a custom PID first.",
                    expected.getMessage());
        }
        delete(first);
        assertEquals(FIRST, add("fits now").getReservedPid());
    }

    // ---- the upgrade ---------------------------------------------------------------------------

    @Test
    public void theUpgradeKeepsTheNumbersOfTheOnesThatWereRead() {
        CustomPid invalid = pid(4, "Broken", true);
        invalid.setPidHex("1A90");
        Map<Long, Integer> numbers = CustomPidNumbers.numberExisting(List.of(
                pid(7, "Ambient", false), pid(2, "Boost", true), invalid,
                pid(9, "Gear", false), pid(1, "Oil", true)));
        assertEquals(Map.of(2L, FIRST, 1L, FIRST + 1, 7L, FIRST + 2, 4L, FIRST + 3, 9L, FIRST + 4),
                numbers);
    }

    @Test
    public void theUpgradeLeavesOutOnlyWhatIsPastTheLastNumber() {
        List<CustomPid> byName = new ArrayList<>();
        for (int i = 0; i < COUNT + 5; i++) {
            byName.add(pid(i + 1, "disabled " + i, false));
        }
        byName.add(pid(1000, "read", true));
        Map<Long, Integer> numbers = CustomPidNumbers.numberExisting(byName);
        assertEquals(COUNT, numbers.size());
        assertEquals((Integer) FIRST, numbers.get(1000L));
        assertEquals((Integer) (FIRST + COUNT - 1), numbers.get((long) COUNT - 1));
        assertEquals(COUNT, numbers.values().stream().distinct().count());
    }
}
