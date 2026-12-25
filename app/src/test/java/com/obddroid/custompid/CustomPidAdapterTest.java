package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.connection.ObdLink.CustomValue;

import org.junit.Test;

/**
 * Which custom PIDs become custom values (obd-c7s): those whose request the link sends, by the
 * link's own rule, {@link CustomPidRequest}.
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

    private static void assertConverts(String request, CustomPid pid) {
        assertTrue(request, CustomPidAdapter.isValid(pid));
        CustomValue value = CustomPidAdapter.toCustomValue(pid, RESERVED_PID);
        assertEquals(request, value.request());
        assertEquals(RESERVED_PID, value.definition().pid());
    }
}
