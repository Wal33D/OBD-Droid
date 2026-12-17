package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** UI-MAIN-08: each negative-response action leads to its behaviour. */
public class HomeResponsesTest {

    private final List<String> calls = new ArrayList<>();

    private final HomeResponses.Screen screen = new HomeResponses.Screen() {
        @Override public void vinUnavailable() { calls.add("vin"); }
        @Override public void testControlUnsupported() { calls.add("testControl"); }
        @Override public void showRefusal(int nrc) { calls.add("refused " + nrc); }
        @Override public void showError(ObdError error) { calls.add("error " + error); }
    };

    private static ObdResult<Void> refusal(int nrc) {
        return ObdResult.failure(ObdError.NEGATIVE_RESPONSE, nrc, null);
    }

    @Test
    public void vinUnsupportedReportsTheVinAsUnavailable() {
        assertEquals(MainConnectionState.NrcAction.VIN_UNSUPPORTED, HomeResponses.handle(
                refusal(MainConnectionState.NRC_NOT_SUPPORTED), HomeResponses.SERVICE_VEHICLE_INFO, screen));
        assertEquals(Collections.singletonList("vin"), calls);
    }

    @Test
    public void testControlUnsupportedSaysSo() {
        assertEquals(MainConnectionState.NrcAction.TEST_CONTROL_UNSUPPORTED, HomeResponses.handle(
                refusal(MainConnectionState.NRC_NOT_SUPPORTED), HomeResponses.SERVICE_TEST_CONTROL, screen));
        assertEquals(Collections.singletonList("testControl"), calls);
    }

    @Test
    public void oneUnsupportedPidInService01SaysNothing() {
        assertEquals(MainConnectionState.NrcAction.IGNORE, HomeResponses.handle(
                refusal(MainConnectionState.NRC_NOT_SUPPORTED), HomeResponses.SERVICE_CURRENT_DATA, screen));
        assertEquals(Collections.<String>emptyList(), calls);
    }

    @Test
    public void anythingElseShowsTheResponse() {
        assertEquals(MainConnectionState.NrcAction.SHOW, HomeResponses.handle(
                refusal(0x22), HomeResponses.SERVICE_VEHICLE_INFO, screen));
        assertEquals(MainConnectionState.NrcAction.SHOW, HomeResponses.handle(
                ObdResult.failure(ObdError.NO_DATA), HomeResponses.SERVICE_TEST_CONTROL, screen));
        assertEquals(MainConnectionState.NrcAction.SHOW,
                HomeResponses.handle(null, HomeResponses.SERVICE_TEST_CONTROL, screen));
        assertEquals(java.util.Arrays.asList("refused 34", "error NO_DATA", "error null"), calls);
    }
}
