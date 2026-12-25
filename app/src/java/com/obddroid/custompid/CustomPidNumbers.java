package com.obddroid.custompid;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which reserved PID number a custom PID gets (docs/protocol-spec.md 6.4). The number is part of
 * the key under which the app saves choices about the value ("Values to read", the remote
 * telemetry selection, its label, colour and scale), so a custom PID gets one when it is created
 * and keeps it until it is deleted. {@link CustomPidDatabase} stores the numbers.
 *
 * @author Wal33D
 */
final class CustomPidNumbers {

    private static final int FIRST = CustomPidIntegration.FIRST_CUSTOM_PID;
    private static final int COUNT = CustomPidIntegration.MAX_CUSTOM_VALUES;

    private CustomPidNumbers() {
    }

    /** Every number belongs to a custom PID. */
    static final class NoneLeftException extends PidFormulaParser.FormulaException {
        NoneLeftException() {
            super("All " + COUNT + " places for custom PIDs are taken. Delete a custom PID first.");
        }
    }

    /**
     * The number for a new custom PID: the lowest one no custom PID ever had, and once there is
     * none, the one whose custom PID was deleted the longest ago.
     *
     * @param used  the numbers custom PIDs have now
     * @param freed the numbers of deleted custom PIDs, the first deleted first
     */
    static int next(Collection<Integer> used, List<Integer> freed) throws NoneLeftException {
        Set<Integer> taken = new HashSet<>(used);
        taken.addAll(freed);
        for (int number = FIRST; number < FIRST + COUNT; number++) {
            if (!taken.contains(number)) {
                return number;
            }
        }
        for (int number : freed) {
            if (!used.contains(number)) {
                return number;
            }
        }
        throw new NoneLeftException();
    }

    /**
     * The numbers for custom PIDs saved before numbers were stored. Until then the ones that were
     * read (enabled and valid) were numbered in name order at every load; they come first here, so
     * each keeps the number it had and what is saved under it. The others follow in the same order.
     * Any past the last number are left out: they stay saved, without a number.
     *
     * @param byName every saved custom PID, in name order
     * @return the numbers by row id
     */
    static Map<Long, Integer> numberExisting(List<CustomPid> byName) {
        Map<Long, Integer> numbers = new LinkedHashMap<>();
        for (boolean read : new boolean[] {true, false}) {
            for (CustomPid pid : byName) {
                if (wasRead(pid) == read && numbers.size() < COUNT) {
                    numbers.put(pid.getId(), FIRST + numbers.size());
                }
            }
        }
        return numbers;
    }

    private static boolean wasRead(CustomPid pid) {
        return pid.isEnabled() && CustomPidIntegration.toCustomValue(pid, FIRST) != null;
    }
}
