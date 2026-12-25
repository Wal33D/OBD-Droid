package com.obddroid.ui.activities;

import static com.obddroid.services.FakeDtcLink.NONE;
import static com.obddroid.services.FakeDtcLink.PERMANENT;
import static com.obddroid.services.FakeDtcLink.STORED;
import static com.obddroid.services.FakeDtcLink.error;
import static org.junit.Assert.assertEquals;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.services.FakeDtcLink;

import org.junit.Test;

import java.util.concurrent.TimeUnit;

/** obd-qu5: what the scan after a clear says; "all cleared" only when the lists were answered. */
public class FaultCodesVerificationTest {

    @Test
    public void allClearedNeedsTheStoredAndThePendingList() throws Exception {
        String allCleared = "✓ All fault codes cleared successfully!";
        assertEquals(allCleared, message(NONE, NONE, NONE));
        assertEquals(allCleared, message(NONE, NONE, error(ObdError.NOT_SUPPORTED)));
        assertEquals("Could not check that all codes are cleared; pending not read (BUS_ERROR)",
            message(NONE, error(ObdError.BUS_ERROR), NONE));
        assertEquals("Could not check that all codes are cleared; confirmed not read (NO_DATA)",
            message(error(ObdError.NO_DATA), NONE, NONE));
        assertEquals("Confirmed and pending codes cleared; permanent not read (BUS_ERROR)",
            message(NONE, NONE, error(ObdError.BUS_ERROR)));
    }

    @Test
    public void codesThatRemainAreCounted() throws Exception {
        assertEquals("1 code still present after clearing", message(STORED, NONE, NONE));
        assertEquals("1 permanent code remain (can't be cleared with scan tool); pending not read (BUS_ERROR)",
            message(NONE, error(ObdError.BUS_ERROR), PERMANENT));
    }

    private static String message(ObdResult<?> stored, ObdResult<?> pending, ObdResult<?> permanent)
            throws Exception {
        return FaultCodesActivity.verificationMessage(new FakeDtcLink().lists(stored, pending, permanent)
            .service().scanAllCodes().get(10, TimeUnit.SECONDS));
    }
}
