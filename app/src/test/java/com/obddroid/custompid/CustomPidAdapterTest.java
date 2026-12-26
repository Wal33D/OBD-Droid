package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.link.value.ValueDefinition;

import org.junit.Test;

/**
 * Which custom PIDs become custom values (obd-c7s): those whose request the link sends, by the
 * link's own rule, {@link CustomPidRequest}. Which range they carry (obd-tt4). And what the list
 * says of a saved PID that is not read (obd-yk0k).
 */
public class CustomPidAdapterTest {

    private static final int RESERVED_PID = 0xF180;

    private static CustomPid pid(String request) {
        return new CustomPid("Boost", request, "(A*256+B)/10", "kPa");
    }

    @Test
    public void aRequestTypedWithSpacesConvertsOnceSaved() throws Exception {
        CustomPid typed = pid("22 16 34");
        assertTrue(CustomPidAdapter.isValid(typed));
        new CustomPidManager() {
            @Override
            long insert(CustomPid pid) {
                return 1;
            }
        }.addPid(typed);
        assertConverts("221634", typed);
    }

    @Test
    public void requestsOfTwoToSevenBytesConvert() {
        for (String request : new String[] {
                "015C", "221634", "22163416", "2216341635", "221634163516", "22163416351636"}) {
            assertConverts(request, pid(request));
        }
    }

    @Test
    public void aRequestTheLinkRefusesDoesNotConvert() {
        for (String request : new String[] {
                null, "", "22", "221", "22GG", "1A90", "01F180", "2216341635163616"}) {
            assertFalse(request, CustomPidAdapter.isValid(pid(request)));
            try {
                CustomPidAdapter.toCustomValue(pid(request), RESERVED_PID);
                fail("converted " + request);
            } catch (IllegalArgumentException expected) {
                assertEquals(CustomPidRequest.refusal(request), expected.getMessage());
            }
        }
    }

    @Test
    public void aRefusedRequestIsTheReasonAPidIsNotRead() {
        CustomPid pid = pid("1A90");
        assertEquals(CustomPidRequest.refusal("1A90"), CustomPidAdapter.notReadReason(pid));
        pid.setFormula("A*1.8+32 F");
        assertEquals(CustomPidRequest.refusal("1A90"), CustomPidAdapter.notReadReason(pid));
    }

    @Test
    public void aFormulaAnEarlierVersionTookIsKeptAndIsTheReasonAPidIsNotRead() {
        for (String formula : new String[] {
                "A*1.8+32 F", "(A*256+B)/10;", "=A-40", "[A]-40", "A-40\u00B0", "x(A*2)"}) {
            CustomPid pid = pid("221634");
            pid.setFormula(formula);
            String reason = CustomPidAdapter.notReadReason(pid);
            assertNotNull(formula + " has no reason", reason);
            assertTrue(reason, reason.endsWith(PidFormulaParser.refusal(formula)));
            assertNull(formula, CustomPidIntegration.toCustomValue(pid, RESERVED_PID));
            assertEquals(formula, pid.getFormula());
        }
        CustomPid pid = pid("221634");
        pid.setFormula("A*1.8+32 F");
        assertEquals("the formula is not valid: Unexpected 'F' at position 10",
                CustomPidAdapter.notReadReason(pid));
    }

    @Test
    public void aPidWithoutANameSaysSo() {
        CustomPid pid = pid("221634");
        pid.setName("");
        assertEquals("the PID has no name", CustomPidAdapter.notReadReason(pid));
        assertNull(CustomPidIntegration.toCustomValue(pid, RESERVED_PID));
    }

    @Test
    public void aPidThatIsReadHasNoReason() {
        CustomPid pid = pid("221634");
        assertNull(CustomPidAdapter.notReadReason(pid));
        assertNotNull(CustomPidIntegration.toCustomValue(pid, RESERVED_PID));
    }

    @Test
    public void aRangeWithAZeroOrNegativeLimitIsKept() {
        assertRange(0, 200, 0, 200);
        assertRange(-40, 215, -40, 215);
        assertRange(-100, 0, -100, 0);
        assertRange(10, 90, 10, 90);
    }

    @Test
    public void bothLimitsZeroMeansNoRange() {
        assertRange(Double.NaN, Double.NaN, 0, 0);
    }

    @Test
    public void aMinimumAtOrAboveTheMaximumMeansNoRange() {
        assertRange(Double.NaN, Double.NaN, 200, 100);
        assertRange(Double.NaN, Double.NaN, 50, 0);
        assertRange(Double.NaN, Double.NaN, 5, 5);
    }

    private static void assertRange(double expectedMin, double expectedMax, int min, int max) {
        CustomPid pid = pid("221634");
        pid.setMinValue(min);
        pid.setMaxValue(max);
        ValueDefinition definition = CustomPidAdapter.toCustomValue(pid, RESERVED_PID).definition();
        assertEquals("minimum of " + min + " to " + max, expectedMin, definition.min(), 0);
        assertEquals("maximum of " + min + " to " + max, expectedMax, definition.max(), 0);
    }

    private static void assertConverts(String request, CustomPid pid) {
        assertTrue(request, CustomPidAdapter.isValid(pid));
        CustomValue value = CustomPidAdapter.toCustomValue(pid, RESERVED_PID);
        assertEquals(request, value.request());
        assertEquals(RESERVED_PID, value.definition().pid());
    }
}
