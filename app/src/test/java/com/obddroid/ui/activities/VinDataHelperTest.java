package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ConnectionState;

import org.junit.Test;

/** Which connection a VIN request belongs to: when it may still act, and what ends it. */
public class VinDataHelperTest {

    private final Object request = new Object();

    @Test
    public void theLatestRequestActsWhileItsLinkIsUp() {
        assertTrue(VinDataHelper.isWanted(request, request, ConnectionState.CONNECTED, false));
    }

    @Test
    public void aRequestDoesNothingOnceTheLinkIsNotUp() {
        for (ConnectionState state : ConnectionState.values()) {
            assertEquals(state.name(), state == ConnectionState.CONNECTED,
                    VinDataHelper.isWanted(request, request, state, false));
        }
    }

    @Test
    public void aDroppedOrReplacedRequestDoesNothingOnTheNextConnection() {
        assertFalse(VinDataHelper.isWanted(request, null, ConnectionState.CONNECTED, false));
        assertFalse(VinDataHelper.isWanted(request, new Object(), ConnectionState.CONNECTED, false));
        assertFalse(VinDataHelper.isWanted(request, new Object(), ConnectionState.NONE, true));
        assertFalse(VinDataHelper.isWanted(null, null, ConnectionState.CONNECTED, false));
    }

    @Test
    public void theDemoCountsAsUpWithoutAnAdapterConnection() {
        assertTrue(VinDataHelper.isWanted(request, request, ConnectionState.NONE, true));
        assertTrue(VinDataHelper.isWanted(request, request, ConnectionState.OFFLINE, true));
    }

    @Test
    public void theEndOfAConnectionAndTheStartOfAnotherEndTheRequest() {
        assertTrue(VinDataHelper.endsRequest(ConnectionState.OFFLINE, false));
        assertTrue(VinDataHelper.endsRequest(ConnectionState.CONNECTING, false));
        assertFalse(VinDataHelper.endsRequest(ConnectionState.CONNECTED, false));
        assertFalse(VinDataHelper.endsRequest(ConnectionState.NONE, false));
    }

    @Test
    public void anAdapterEventHeardDuringTheDemoDoesNotEndTheDemosRequest() {
        for (ConnectionState event : ConnectionState.values()) {
            assertFalse(event.name(), VinDataHelper.endsRequest(event, true));
        }
    }
}
