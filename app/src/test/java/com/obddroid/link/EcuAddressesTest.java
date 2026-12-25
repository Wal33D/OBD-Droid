package com.obddroid.link;

import static com.obddroid.link.TestSupport.client;
import static com.obddroid.link.TestSupport.expectAdapterInit;
import static com.obddroid.link.TestSupport.expectCanVehicleAgain;
import static com.obddroid.link.TestSupport.expectEcuAddresses;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.transport.ScriptedTransport.Reply;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * The ECU addresses are learned while connecting (spec 4.5): after the supported-PID walk with
 * headers off, {@code 0100} goes out once more with headers on. Without an answer the connection
 * goes on and the addresses stay unknown. Scripted adapter only: no device, no car.
 */
public class EcuAddressesTest {

    private static final Set<Integer> NONE = Collections.emptySet();
    private static final String OK = "OK\r\r>";
    private static final String ONE_ECU = "7E8 06 41 00 BE 3E B8 10\r\r>";
    private static final String TWO_ECUS = "7E8 06 41 00 BE 3E B8 10\r7E9 06 41 00 98 18 00 10\r\r>";
    private static final List<String> ASKED = Arrays.asList("ATDPN", "ATH1", "0100", "ATH0");

    private final ScriptedTransport t = TestSupport.transport();

    private static LinkOptions.Builder noVin() {
        return LinkOptions.builder().readVinAtInit(false);
    }

    private static Set<Integer> ecus(Integer... addresses) {
        return new HashSet<>(Arrays.asList(addresses));
    }

    /** What was sent from the last ATDPN on. */
    private List<String> sentAfterDetection() {
        List<String> all = t.sent();
        return new ArrayList<>(all.subList(all.lastIndexOf("ATDPN"), all.size()));
    }

    /** Connects against the script queued so far, which must be used up. */
    private ObdClient connect(LinkOptions options) {
        ObdClient client = client(t, options);
        InitResult r = client.initialize();
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(0, t.remainingExpectations());
        assertEquals("the result says the same", client.supportedPids().ecus(), r.supportedPids().ecus());
        return client;
    }

    private void assertPidsKnown(SupportedPids sp) {
        assertTrue(sp.isSupported(0x0C));
        assertFalse(sp.isSupported(0x02));
        assertArrayEquals(SupportedPids.fromBitmap(0x00, new int[] {0xBE, 0x3E, 0xB8, 0x10}), sp.all());
        assertFalse(sp.isEmpty());
    }

    /** The adapter is back to headers off and the client knows it. */
    private void assertPlainRequestWorks(ObdClient client) {
        t.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
    }

    @Test
    public void oneCanEcu() {
        expectAdapterInit(t);
        expectEcuAddresses(expectCanVehicleAgain(t), ONE_ECU);
        ObdClient client = connect(noVin().build());

        assertEquals(ASKED, sentAfterDetection());
        assertEquals(ecus(0x7E8), client.supportedPids().ecus());
        assertPidsKnown(client.supportedPids());
        assertPlainRequestWorks(client);
    }

    @Test
    public void twoCanEcus() {
        expectAdapterInit(t);
        t.expect("0100", "41 00 BE 3E B8 10\r41 00 98 18 00 10\r\r>").expect("ATDPN", "A6\r\r>");
        expectEcuAddresses(t, TWO_ECUS);
        ObdClient client = connect(noVin().build());

        assertEquals(ASKED, sentAfterDetection());
        assertEquals(ecus(0x7E8, 0x7E9), client.supportedPids().ecus());
        assertPidsKnown(client.supportedPids());
        assertPlainRequestWorks(client);
    }

    @Test
    public void oneKLineEcu() {
        expectAdapterInit(t);
        t.expect("0100", "BUS INIT: ...OK\r41 00 BE 3E B8 10\r\r>").expect("ATDPN", "A3\r\r>");
        expectEcuAddresses(t, "48 6B 10 41 00 BE 3E B8 10 C8\r\r>");
        assertEquals(ecus(0x10), connect(noVin().build()).supportedPids().ecus());
    }

    @Test
    public void noDataWithHeadersOnLeavesTheAddressesUnknown() {
        expectAdapterInit(t);
        expectEcuAddresses(expectCanVehicleAgain(t), "NO DATA\r\r>");
        ObdClient client = connect(noVin().build());

        assertEquals(ASKED, sentAfterDetection());
        assertEquals(NONE, client.supportedPids().ecus());
        assertPidsKnown(client.supportedPids());
        assertPlainRequestWorks(client);
    }

    @Test
    public void silenceWithHeadersOnDoesNotCountTowardsALostLink() {
        expectAdapterInit(t);
        expectCanVehicleAgain(t).expect("ATH1", OK).expect("0100", Reply.silence()).expect("0100", Reply.silence())
                .expect("ATH0", OK);
        ObdClient client = connect(noVin().build());

        assertEquals(Arrays.asList("ATDPN", "ATH1", "0100", "0100", "ATH0"), sentAfterDetection());
        assertEquals(NONE, client.supportedPids().ecus());
        // Two timeouts in a row after it are not yet three (spec 9).
        for (int i = 0; i < 4; i++) {
            t.expect("010C", Reply.silence());
        }
        assertEquals(ObdError.TIMEOUT, client.readCurrent(0x0C).error());
        assertEquals(ObdError.TIMEOUT, client.readCurrent(0x0C).error());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    @Test
    public void anErrorWithHeadersOnStartsNothingElse() {
        for (String error : new String[] {"CAN ERROR\r\r>", "BUFFER FULL\r\r>", "UNABLE TO CONNECT\r\r>"}) {
            ScriptedTransport adapter = TestSupport.transport();
            expectAdapterInit(adapter);
            expectEcuAddresses(expectCanVehicleAgain(adapter), error);
            ObdClient client = client(adapter, noVin().build());
            assertTrue(error, client.initialize().vehicleConnected());
            assertEquals(error, 0, adapter.remainingExpectations());
            assertEquals(error, NONE, client.supportedPids().ecus());
            assertFalse(error, client.isPollingSlowed());
        }
    }

    @Test
    public void refusedHeadersOnLeavesTheAddressesUnknown() {
        expectAdapterInit(t);
        expectCanVehicleAgain(t).expect("ATH1", "?\r\r>");
        ObdClient client = connect(noVin().build());

        assertEquals("headers were never on", Arrays.asList("ATDPN", "ATH1"), sentAfterDetection());
        assertEquals(NONE, client.supportedPids().ecus());
        assertPidsKnown(client.supportedPids());
        assertPlainRequestWorks(client);
    }

    /** The adapter may have done what ATH1 says and only its reply got lost. */
    @Test
    public void unansweredHeadersOnIsStillSwitchedOffAgain() {
        expectAdapterInit(t);
        expectCanVehicleAgain(t).expect("ATH1", Reply.silence()).expect("ATH0", OK);
        ObdClient client = connect(noVin().build());

        assertEquals(Arrays.asList("ATDPN", "ATH1", "ATH0"), sentAfterDetection());
        assertEquals(NONE, client.supportedPids().ecus());
        assertPlainRequestWorks(client);
    }

    @Test
    public void notAskedWhenHeadersCouldNotBeSwitchedOffAgain() {
        expectAdapterInit(t, "ATAT1", "ATH0", null);
        expectCanVehicleAgain(t);
        ObdClient client = connect(noVin().disableCommand("ATH0").build());
        assertEquals(Collections.singletonList("ATDPN"), sentAfterDetection());
        assertEquals(NONE, client.supportedPids().ecus());
    }

    @Test
    public void notAskedAfterAnIncompleteWalk() {
        expectAdapterInit(t);
        t.expect("0100", "41 00 BE 3E B8 11\r\r>").expect("ATDPN", "A6\r\r>").expect("0120", "NO DATA\r\r>");
        ObdClient client = connect(noVin().build());
        assertEquals(Arrays.asList("ATDPN", "0120"), sentAfterDetection());
        assertEquals(NONE, client.supportedPids().ecus());
    }

    /** Live data discovers the PIDs again each time it starts. */
    @Test
    public void aLaterDiscoveryKeepsTheAddresses() {
        expectAdapterInit(t);
        expectEcuAddresses(expectCanVehicleAgain(t), TWO_ECUS);
        ObdClient client = connect(noVin().build());

        t.expect("0100", "41 00 98 18 00 10\r\r>");
        ObdResult<SupportedPids> r = client.discoverSupported(0x01);
        assertEquals(ecus(0x7E8, 0x7E9), client.supportedPids().ecus());
        assertArrayEquals("PIDs of the new discovery only",
                SupportedPids.fromBitmap(0x00, new int[] {0x98, 0x18, 0x00, 0x10}), r.value().all());
    }

    @Test
    public void anAdapterResetKeepsTheAddressesAndDoesNotAskAgain() {
        expectAdapterInit(t);
        expectEcuAddresses(expectCanVehicleAgain(t), TWO_ECUS);
        ObdClient client = connect(noVin().build());

        t.expect("010C", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(Collections.singletonList("ATDPN"), sentAfterDetection());
        assertEquals(ecus(0x7E8, 0x7E9), client.supportedPids().ecus());
    }

    @Test
    public void unknownIsNeverListedAsAnEcu() {
        SupportedPids sp = new SupportedPids();
        sp.add(EcuMessage.UNKNOWN_ECU, 0x00, new int[] {0xBE, 0x3E, 0xB8, 0x10});
        assertEquals(NONE, sp.ecus());
        assertEquals(ecus(EcuMessage.UNKNOWN_ECU), sp.sources());
        sp.addEcus(ecus(EcuMessage.UNKNOWN_ECU, 0x7E8));
        assertEquals(ecus(0x7E8), sp.ecus());
        assertEquals("only its address is known", 0, sp.forEcu(0x7E8).length);
        assertPidsKnown(sp);
    }

    /** A listener that asks inside the VEHICLE_CONNECTED event gets the discovery and the addresses. */
    @Test
    public void theLinkHasTheSupportedPidsWhenItReportsTheVehicle() throws Exception {
        expectAdapterInit(t);
        expectEcuAddresses(expectCanVehicleAgain(t), TWO_ECUS);
        assertEquals(Collections.singletonList("VEHICLE_CONNECTED [2024, 2025] rpm=true protocol=6"), seenOnConnect());
    }

    @Test
    public void theLinkHasTheSupportedPidsWithoutAddressesToo() throws Exception {
        expectAdapterInit(t);
        expectCanVehicleAgain(t).expect("ATH1", "?\r\r>");
        assertEquals(Collections.singletonList("VEHICLE_CONNECTED [] rpm=true protocol=6"), seenOnConnect());
    }

    /** What a listener reads from the link inside each event with a vehicle. */
    private List<String> seenOnConnect() throws Exception {
        final List<String> seen = new CopyOnWriteArrayList<>();
        final VehicleLink link = new VehicleLink(new ValueStore(TestSupport.table(), t.clock()), null, t.clock(),
                TestSupport.table(), null, (lock, ms) -> t.clock().advance(ms));
        try {
            link.addListener(new LinkListener() {
                @Override
                public void onStateChanged(LinkState previous, LinkState current) {
                    if (current == LinkState.VEHICLE_CONNECTED) {
                        SupportedPids sp = link.supportedPids();
                        seen.add(current + (sp == null ? " nothing" : " " + sp.ecus() + " rpm=" + sp.isSupported(0x0C)
                                + " protocol=" + link.protocol().code()));
                    }
                }

                @Override
                public void onInitStep(int step, String command, String outcome) {
                }
            });
            assertTrue(link.connect(t, noVin().build(), null).get(5, TimeUnit.SECONDS).vehicleConnected());
        } finally {
            link.shutdown().get(5, TimeUnit.SECONDS);
        }
        return seen;
    }
}
