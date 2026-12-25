package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.services.VehicleManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * Which connection a VIN request belongs to: when it may still act, and what ends it. And what
 * an adapter reset does to the Service 09 requests that follow the VIN.
 */
public class VinDataHelperTest {

    private static final ObdResult<?> RESET = ObdResult.failure(ObdError.ADAPTER_RESET);

    private final Object request = new Object();

    /** The Service 09 requests in the order they were sent: "list", or the INFOTYPE in hex. */
    private final List<String> sent = new ArrayList<>();
    private final Deque<ObdResult<?>> answers = new ArrayDeque<>();
    private boolean wanted = true;

    @Before
    @After
    public void forgetVehicleInfo() {
        VehicleManager.getInstance().clearVehicleInfo();
    }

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

    @Test
    public void anAdapterResetIsAskedAboutOnceMore() {
        assertTrue(VinDataHelper.shouldAskAgain(ObdError.ADAPTER_RESET, false));
        assertFalse(VinDataHelper.shouldAskAgain(ObdError.ADAPTER_RESET, true));
    }

    @Test
    public void anAnswerOrAnyOtherErrorIsNotAskedAboutAgain() {
        assertFalse("answered", VinDataHelper.shouldAskAgain(null, false));
        for (ObdError error : ObdError.values()) {
            assertEquals(error.name(), error == ObdError.ADAPTER_RESET,
                    VinDataHelper.shouldAskAgain(error, false));
        }
    }

    @Test
    public void aResetDuringTheSupportListAsksForTheListOnceMore() {
        read(RESET, supported(), info(VehicleInfo.IPT_SPARK), info(VehicleInfo.IPT_COMPRESSION));
        assertEquals(Arrays.asList("list", "list", "08", "0B"), sent);
        assertEquals(Arrays.asList(VehicleInfo.IPT_SPARK, VehicleInfo.IPT_COMPRESSION), stored());
    }

    @Test
    public void aSecondResetDuringTheSupportListEndsTheReading() {
        read(RESET, RESET);
        assertEquals(Arrays.asList("list", "list"), sent);
        assertTrue(stored().isEmpty());
    }

    @Test
    public void aResetDuringAnInfoTypeAsksForThatOneOnceMore() {
        read(supported(), RESET, info(VehicleInfo.IPT_SPARK), info(VehicleInfo.IPT_COMPRESSION));
        assertEquals(Arrays.asList("list", "08", "08", "0B"), sent);
        assertEquals(Arrays.asList(VehicleInfo.IPT_SPARK, VehicleInfo.IPT_COMPRESSION), stored());
    }

    @Test
    public void aSecondResetDuringAnInfoTypeSkipsItAndTheNextHasItsOwnRepeat() {
        read(RESET, supported(), RESET, RESET, RESET, info(VehicleInfo.IPT_COMPRESSION));
        assertEquals(Arrays.asList("list", "list", "08", "08", "0B", "0B"), sent);
        assertEquals(Collections.singletonList(VehicleInfo.IPT_COMPRESSION), stored());
    }

    @Test
    public void anyOtherErrorDuringTheOtherInfoIsNotAskedAboutAgain() {
        read(supported(), ObdResult.failure(ObdError.NO_DATA), info(VehicleInfo.IPT_COMPRESSION));
        assertEquals(Arrays.asList("list", "08", "0B"), sent);
        sent.clear();
        read(ObdResult.failure(ObdError.TIMEOUT));
        assertEquals(Collections.singletonList("list"), sent);
    }

    @Test
    public void aResetIsNotAskedAboutAgainOnceTheRequestIsNotWanted() {
        wanted = false;
        read(RESET);
        assertEquals(Collections.singletonList("list"), sent);
    }

    /** Reads the other Service 09 data over a link that gives these answers, all of them needed. */
    @SuppressWarnings("unchecked")
    private void read(ObdResult<?>... results) {
        answers.addAll(Arrays.asList(results));
        ObdLink link = (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(),
            new Class<?>[] {ObdLink.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "discoverSupported":
                        assertEquals(0x09, args[0]);
                        sent.add("list");
                        break;
                    case "vehicleInfo":
                        sent.add(String.format("%02X", (Integer) args[0]));
                        break;
                    default:
                        throw new UnsupportedOperationException(method.getName());
                }
                ((ObdLink.Callback<Object>) args[1]).onResult(answers.remove());
                return null;
            });
        VinDataHelper.readOtherInfo(() -> wanted, link);
        assertTrue("answers left over", answers.isEmpty());
    }

    /** A vehicle with both kinds of in-use performance tracking and nothing else after the VIN. */
    private static ObdResult<SupportedPids> supported() {
        SupportedPids pids = new SupportedPids();
        pids.set(0x7E8, VehicleInfo.VIN);
        pids.set(0x7E8, VehicleInfo.IPT_SPARK);
        pids.set(0x7E8, VehicleInfo.IPT_COMPRESSION);
        return ObdResult.ok(pids);
    }

    private static ObdResult<List<VehicleInfo>> info(int infoType) {
        return ObdResult.ok(VehicleInfoDecoder.decode(infoType, Collections.singletonList(
                EcuMessage.of(0x7E8, new int[] {0x49, infoType, 0x02, 0x00, 0x01, 0x00, 0x02})), true));
    }

    private static List<Integer> stored() {
        List<Integer> types = new ArrayList<>();
        for (VehicleInfo info : VehicleManager.getInstance().getVehicleInfo()) {
            types.add(info.infoType());
        }
        return types;
    }
}
