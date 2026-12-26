package com.obddroid.link;

import static com.obddroid.link.TestSupport.assertNumber;
import static com.obddroid.link.TestSupport.client;
import static com.obddroid.link.TestSupport.connectedCan;
import static com.obddroid.link.TestSupport.expectAdapterInit;
import static com.obddroid.link.TestSupport.expectCanVehicle;
import static com.obddroid.link.TestSupport.expectCanVehicleAgain;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.ElmStatus;
import com.obddroid.link.elm.RawLineListener;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.transport.ScriptedTransport.Reply;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Layer L3: the client over a scripted adapter. Initialisation (spec 4.2), error handling
 * (section 9), link states (section 10), multi-ECU requests (4.5) and the adapter quirks of
 * 4.7 that need more than one exchange. Strict scripts: every command the client sends is
 * checked in order.
 */
public class ObdClientTest {

    private static final String TEST_VIN = "1HGBH41JXMN109186";
    private static final String VIN_HEADERS_OFF =
            "014\r0: 49 02 01 31 48 47\r1: 42 48 34 31 4A 58 4D\r2: 4E 31 30 39 31 38 36\r\r>";

    private final ScriptedTransport t = TestSupport.transport();

    private static final class Recorder implements LinkListener {
        final List<String> states = new ArrayList<>();
        final List<Integer> steps = new ArrayList<>();

        @Override
        public void onStateChanged(LinkState previous, LinkState current) {
            states.add(previous + ">" + current);
        }

        @Override
        public void onInitStep(int step, String command, String outcome) {
            steps.add(step);
        }
    }

    private static LinkOptions noVin() {
        return LinkOptions.builder().readVinAtInit(false).build();
    }

    private static List<String> tail(List<String> list, int n) {
        return new ArrayList<>(list.subList(list.size() - n, list.size()));
    }

    private static List<String> list(String... s) {
        List<String> out = new ArrayList<>();
        for (String x : s) {
            out.add(x);
        }
        return out;
    }

    // ---- initialisation ------------------------------------------------------------------------

    @Test
    public void fullInitOnCan_elm01_elm03_elm04_elm07_elm08_m09_02() {
        expectAdapterInit(t)
                .expect("0100", "SEARCHING...\r41 00 BE 3E B8 11\r\r>")
                .expect("ATDPN", "A6\r\r>")
                .expect("0120", "41 20 80 01 A0 01\r\r>")
                .expect("0140", "41 40 00 00 00 00\r\r>")
                .expect("ATH1", "OK\r\r>").expect("0100", "7E8 06 41 00 BE 3E B8 11\r\r>").expect("ATH0", "OK\r\r>")
                .expect("0902", VIN_HEADERS_OFF);
        ObdClient client = client(t, LinkOptions.defaults());
        Recorder rec = new Recorder();
        client.addListener(rec);

        InitResult r = client.initialize();

        assertEquals(0, t.remainingExpectations());
        assertTrue(r.vehicleConnected());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(list("DISCONNECTED>ADAPTER_INIT", "ADAPTER_INIT>ADAPTER_READY", "ADAPTER_READY>SEARCHING",
                "SEARCHING>VEHICLE_CONNECTED"), rec.states);
        for (int step = 1; step <= 13; step++) {
            if (step != 9) { // no custom commands configured
                assertTrue("progress for step " + step, rec.steps.contains(step));
            }
        }
        AdapterInfo a = r.adapter();
        assertEquals("ELM327 v1.5", a.identity());
        assertEquals("ELM327", a.chip());
        assertEquals("1.5", a.version());
        assertEquals(12.6, a.voltage(), 0.001);
        assertEquals(ElmProtocol.ISO_15765_4_CAN_11_500, a.protocol());
        assertTrue(a.protocolAutomatic());
        assertTrue(a.unsupportedCommands().contains("AT@1"));
        assertEquals(LinkOptions.AdaptiveTiming.ADAPTER, a.adaptiveTiming());
        assertTrue(r.supportedPids().isSupported(0x0C));
        assertTrue(r.supportedPids().isSupported(0x21));
        assertTrue(r.supportedPids().isSupported(0x40));
        assertFalse(r.supportedPids().isSupported(0x41));
        assertEquals(TEST_VIN, r.vin().get(0).text());
        assertEquals("ATZ", t.sent().get(0)); // Q-16: no wait for a banner after connect
    }

    @Test
    public void q01_versionIsOnlyAHint() {
        expectAdapterInit(t, "ATAT1", "ATZ", "ELM327 v2.1\r\r>", "ATAT1", "?\r\r>", "ATI", "ELM327 v2.1\r\r>");
        expectCanVehicle(t);
        InitResult r = client(t, noVin()).initialize();
        assertTrue(r.vehicleConnected());
        assertEquals("2.1", r.adapter().version());
        assertEquals(LinkOptions.AdaptiveTiming.APP, r.adapter().adaptiveTiming());
        assertTrue(r.adapter().unsupportedCommands().contains("ATAT1"));
    }

    @Test
    public void q08_garbageBeforeResetBanner() {
        expectAdapterInit(t, "ATAT1", "ATZ", "\u00FE\u00FE\r\rELM327 v1.5\r\r>", "ATI", "?\r\r>");
        expectCanVehicle(t);
        InitResult r = client(t, noVin()).initialize();
        assertEquals("ELM327 v1.5", r.adapter().identity());
        assertEquals("1.5", r.adapter().version());
    }

    @Test
    public void q11_voltageUnsupportedIsNotAnError() {
        expectAdapterInit(t, "ATAT1", "ATRV", "?\r\r>");
        expectCanVehicle(t);
        InitResult r = client(t, noVin()).initialize();
        assertTrue(r.vehicleConnected());
        assertNull(r.adapter().voltage());
        assertTrue(r.adapter().spacesControlSupported());
    }

    @Test
    public void oldAdapterWithoutSpacesControl() {
        expectAdapterInit(t, "ATAT1", "ATS1", "?\r\r>");
        expectCanVehicle(t);
        InitResult r = client(t, noVin()).initialize();
        assertTrue(r.vehicleConnected());
        assertFalse(r.adapter().spacesControlSupported());
    }

    @Test
    public void q16_wifiAdapterSilentUntilFirstCommand() {
        expectAdapterInit(t);
        expectCanVehicle(t);
        assertTrue(client(t, noVin()).initialize().vehicleConnected());
        assertEquals("ATZ", t.sent().get(0));
    }

    @Test
    public void q17_stnAdapterIsTreatedAsElm() {
        expectAdapterInit(t, "ATAT1", "ATI", "ELM327 v1.4b\r\r>");
        expectCanVehicle(t);
        InitResult r = client(t, noVin()).initialize();
        assertEquals("ELM327 v1.4b", r.adapter().identity());
        assertEquals("ELM327", r.adapter().chip());
        assertEquals("1.4b", r.adapter().version());
    }

    @Test
    public void silentResetFallsBackToWarmStart() {
        t.expect("ATZ", Reply.silence()).expect("ATWS", "\r\rELM327 v1.5\r\r>");
        t.expect("ATE0", "OK\r\r>").expect("ATL0", "OK\r\r>").expect("ATS1", "OK\r\r>").expect("ATH0", "OK\r\r>")
                .expect("ATAT1", "OK\r\r>").expect("ATSP0", "OK\r\r>").expect("ATI", "ELM327 v1.5\r\r>")
                .expect("AT@1", "?\r\r>").expect("ATRV", "12.6V\r\r>");
        expectCanVehicle(t);
        InitResult r = client(t, noVin()).initialize();
        assertTrue(r.vehicleConnected());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void adapterNotResponding() {
        t.expect("ATZ", Reply.silence()).expect("ATWS", Reply.silence());
        ObdClient client = client(t, noVin());
        InitResult r = client.initialize();
        assertEquals(ObdError.ADAPTER_NOT_RESPONDING, r.error());
        assertFalse(r.adapterReady());
        assertEquals(LinkState.DISCONNECTED, client.state());
        assertTrue("the transport is closed", t.isClosed());
        assertEquals(ElmStatus.LINK_LOST, client.raw("ATRV", 1_000).status());
        assertEquals("nothing more is sent", Arrays.asList("ATZ", "ATWS"), t.sent());
    }

    @Test
    public void theTransportIsClosedBeforeTheFailureIsReported() {
        t.expect("ATZ", Reply.silence()).expect("ATWS", Reply.silence());
        ObdClient client = client(t, noVin());
        List<String> seen = new ArrayList<>();
        client.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                seen.add(previous + ">" + current + (t.isClosed() ? " closed" : " open"));
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        client.initialize();
        assertEquals(Arrays.asList("DISCONNECTED>ADAPTER_INIT open", "ADAPTER_INIT>DISCONNECTED closed"), seen);
    }

    @Test
    public void adapterSilentAfterAResetClosesTheTransport() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "LV RESET\r\r>").expect("ATZ", Reply.silence()).expect("ATWS", Reply.silence());
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals(LinkState.DISCONNECTED, client.state());
        assertTrue(t.isClosed());
        assertEquals(ObdError.LINK_LOST, client.readCurrent(0x0C).error());
        assertEquals(LinkState.DISCONNECTED, client.state());
    }

    /** The third timeout in a row comes while the vehicle is being detected again. */
    @Test
    public void adapterThatHangsWhileDetectingTheVehicleStaysLost() {
        expectAdapterInit(t);
        for (int i = 0; i < 6; i++) {
            t.expect("0100", Reply.silence());
        }
        ObdClient client = client(t, noVin());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.initialize().state());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.connectVehicle().state());
        InitResult r = client.connectVehicle();
        assertEquals(LinkState.LINK_LOST, r.state());
        assertEquals(ObdError.LINK_LOST, r.error());
        assertEquals(LinkState.LINK_LOST, client.state());
        assertTrue(t.isClosed());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void elm09_noVehicleBusKeepsTheAdapter() {
        expectAdapterInit(t).expect("0100", "SEARCHING...\rUNABLE TO CONNECT\r\r>");
        ObdClient client = client(t, noVin());
        InitResult r = client.initialize();
        assertEquals(LinkState.NO_VEHICLE_DATA, r.state());
        assertEquals(ObdError.NO_VEHICLE_BUS, r.error());
        assertTrue(r.adapterReady());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
    }

    @Test
    public void elm12_busInitFailed() {
        expectAdapterInit(t).expect("0100", "BUS INIT: ...ERROR\r\r>");
        InitResult r = client(t, noVin()).initialize();
        assertEquals(ObdError.BUS_INIT_FAILED, r.error());
        assertEquals(LinkState.NO_VEHICLE_DATA, r.state());
    }

    @Test
    public void q07_kLineInitPreferredProtocolDisabledAndCustomCommands() {
        LinkOptions options = LinkOptions.builder()
                .preferredProtocol(ElmProtocol.ISO_9141_2)
                .disableCommand("AT @1")
                .customInitCommand("AT KEY 5EC2E7")
                .readVinAtInit(false)
                .build();
        // steps 8 and 9: the preferred protocol, then the custom command; AT@1 is disabled
        List<String> order = list("ATSP3", "ATKEY5EC2E7");
        ScriptedTransport real = TestSupport.transport();
        real.expect("ATZ", "ELM327 v1.5\r\r>").expect("ATE0", "OK\r\r>").expect("ATL0", "OK\r\r>")
                .expect("ATS1", "OK\r\r>").expect("ATH0", "OK\r\r>").expect("ATAT1", "OK\r\r>")
                .expect("ATSP3", "OK\r\r>").expect("ATKEY5EC2E7", "OK\r\r>")
                .expect("ATI", "ELM327 v1.5\r\r>").expect("ATRV", "12.6V\r\r>")
                .expect("0100", "BUS INIT: ...OK\r41 00 BE 3E B8 10\r\r>")
                .expect("ATDPN", "3\r\r>")
                .expect("ATH1", "OK\r\r>").expect("0100", "48 6B 10 41 00 BE 3E B8 10 C8\r\r>").expect("ATH0", "OK\r\r>");
        final List<String> logged = new ArrayList<>();
        ObdClient client = new ObdClient(real, real.clock(), options, TestSupport.table(), new LinkLogger() {
            @Override
            public void debug(String message) {
                logged.add(message);
            }
        });
        client.addRawListener(new RawLineListener() {
            @Override
            public void onLine(String command, String line) {
                logged.add(command + " " + line);
            }
        });
        InitResult r = client.initialize();
        assertTrue(r.vehicleConnected());
        assertEquals(0, real.remainingExpectations());
        assertEquals(ElmProtocol.ISO_9141_2, r.adapter().protocol());
        assertFalse(r.adapter().protocolAutomatic());
        for (String line : logged) {
            assertFalse("custom init command leaked into the log: " + line, line.contains("5EC2E7"));
        }
        assertFalse(logged.isEmpty());
        assertEquals(order, list(real.sent().get(6), real.sent().get(7)));
    }

    @Test
    public void refusedPreferredProtocolFallsBackToAuto() {
        LinkOptions options = LinkOptions.builder().preferredProtocol(ElmProtocol.ISO_14230_4_KWP_FAST)
                .readVinAtInit(false).build();
        t.expect("ATZ", "ELM327 v1.5\r\r>").expect("ATE0", "OK\r\r>").expect("ATL0", "OK\r\r>")
                .expect("ATS1", "OK\r\r>").expect("ATH0", "OK\r\r>").expect("ATAT1", "OK\r\r>")
                .expect("ATSP5", "?\r\r>").expect("ATSP0", "OK\r\r>")
                .expect("ATI", "ELM327 v1.5\r\r>").expect("AT@1", "OBDII to RS232 Interpreter\r\r>")
                .expect("ATRV", "12.6V\r\r>");
        expectCanVehicle(t);
        InitResult r = client(t, options).initialize();
        assertTrue(r.vehicleConnected());
        assertEquals("OBDII to RS232 Interpreter", r.adapter().description());
    }

    // ---- requests and errors -----------------------------------------------------------------

    @Test
    public void elm10_noDataIsNotLinkLoss() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "NO DATA\r\r>");
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C);
        assertEquals(ObdError.NO_DATA, r.error());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    @Test
    public void elm11_canErrorDetectsProtocolAgain() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "CAN ERROR\r\r>")
                .expect("0100", "41 00 BE 3E B8 10\r\r>")
                .expect("ATDPN", "A6\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>");
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C);
        assertTrue(r.toString(), r.isOk());
        assertNumber("1726.00", r.value().get(0));
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void elm13_unsupportedCommandRemembered() {
        ObdClient client = connectedCan(t);
        t.expect("ATXYZ", "?\r\r>");
        assertEquals(ElmStatus.UNKNOWN_COMMAND, client.raw("ATXYZ", 1_000).status());
        int sent = t.sent().size();
        assertEquals(ElmStatus.UNKNOWN_COMMAND, client.raw("AT XYZ", 1_000).status());
        assertEquals(sent, t.sent().size());
        assertTrue(client.adapterInfo().unsupportedCommands().contains("ATXYZ"));
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    @Test
    public void elm14_stoppedIsResentOnce() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "STOPPED\r\r>").expect("010C", "41 0C 1A F8\r\r>");
        assertNumber("1726.00", client.readCurrent(0x0C).value().get(0));
    }

    @Test
    public void elm15_bufferFullSlowsPolling() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "BUFFER FULL\r\r>");
        assertEquals(ObdError.BUFFER_FULL, client.readCurrent(0x0C).error());
        assertTrue(client.isPollingSlowed());
    }

    @Test
    public void nrc01_responsePendingThenAnswer() {
        ObdClient client = connectedCan(t);
        t.expect("010C", Reply.text("7F 01 78\r").then(1_000, "41 0C 1A F8\r\r>"));
        assertNumber("1726.00", client.readCurrent(0x0C).value().get(0));
    }

    @Test
    public void nrc02_serviceNotSupported() {
        ObdClient client = connectedCan(t);
        t.expect("0902", "7F 09 11\r\r>");
        ObdResult<List<VehicleInfo>> r = client.readVehicleInfo(VehicleInfo.VIN);
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.error());
        assertEquals(ObdError.NRC_SERVICE_NOT_SUPPORTED, r.nrc());
    }

    @Test
    public void nrc03_requestOutOfRange() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "7F 01 31\r\r>");
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C);
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.error());
        assertEquals(ObdError.NRC_REQUEST_OUT_OF_RANGE, r.nrc());
    }

    @Test
    public void sim06_negativeResponseWithHeadersDoesNotCrash() {
        ObdClient client = connectedCan(t);
        t.expect("ATH1", "OK\r\r>").expect("01FF", "7E8 03 7F 01 FF 12\r\r>");
        assertTrue(client.raw("ATH1", 1_000).isOk());
        ObdResult<List<DecodedValue>> r = client.readCurrent(0xFF);
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.error());
        assertEquals(0xFF, r.nrc());
        assertEquals(1, r.ecuFailures().size());
        assertEquals(0x01, r.ecuFailures().get(0).service());
        assertEquals(0x7E8, r.ecuFailures().get(0).ecu());
    }

    @Test
    public void m01_46_multiPidOnCan() {
        ObdClient client = connectedCan(t);
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C, 0x0D);
        assertEquals(2, r.value().size());
        assertNumber("1726.00", r.value().get(0));
        assertNumber("60", r.value().get(1));
        assertEquals(Boolean.TRUE, client.multiPidAccepted());
    }

    @Test
    public void q09_multiPidRefusedFallsBackForTheSession() {
        ObdClient client = connectedCan(t);
        t.expect("010C0D", "NO DATA\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>")
                .expect("010D", "41 0D 3C\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>")
                .expect("010D", "41 0D 3C\r\r>");
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C, 0x0D);
        assertEquals(2, r.value().size());
        assertNumber("1726.00", r.value().get(0));
        assertEquals(Boolean.FALSE, client.multiPidAccepted());
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void multiPidOnlyFirstAnsweredFetchesTheRestSingly() {
        ObdClient client = connectedCan(t);
        t.expect("010C0D05", "41 0C 1A F8\r\r>")
                .expect("010D", "41 0D 3C\r\r>")
                .expect("0105", "41 05 7B\r\r>");
        assertEquals(3, client.readCurrent(0x0C, 0x0D, 0x05).value().size());
        assertEquals(Boolean.FALSE, client.multiPidAccepted());
    }

    @Test
    public void noDataWithTheIgnitionOffKeepsMultiPidForAnEcuThatAcceptedIt() {
        // obd-z8e: the ECU took a shared request, then the ignition goes off and every request
        // gets NO DATA. That says nothing about multi-PID requests (spec 5.2, quirk Q-09).
        ObdClient client = connectedCan(t);
        int start = t.sent().size();
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>")
                .expect("010C0D", "NO DATA\r\r>")
                .expect("010C", "NO DATA\r\r>")
                .expect("010D", "NO DATA\r\r>");
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(Boolean.TRUE, client.multiPidAccepted());

        assertEquals(ObdError.NO_DATA, client.readCurrent(0x0C, 0x0D).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(Boolean.TRUE, client.multiPidAccepted());

        // Ignition back on: the two PIDs share one request again.
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C, 0x0D);
        assertEquals(2, r.value().size());
        assertNumber("1726.00", r.value().get(0));
        assertNumber("60", r.value().get(1));
        assertEquals(0, t.remainingExpectations());
        assertEquals(list("010C0D", "010C0D", "010C", "010D", "010C0D"), tail(t.sent(), t.sent().size() - start));
        assertEquals(Boolean.TRUE, client.multiPidAccepted());
    }

    @Test
    public void sharedRequestThatFailsWithItsSinglePidRetriesDecidesNothing() {
        // obd-z8e: no shared request was accepted yet and the single-PID requests fail as well,
        // so the ECU has not shown that it answers one PID at a time only.
        ObdClient client = connectedCan(t);
        int start = t.sent().size();
        t.expect("010C0D", "NO DATA\r\r>")
                .expect("010C", "NO DATA\r\r>")
                .expect("010D", "NO DATA\r\r>");
        assertEquals(ObdError.NO_DATA, client.readCurrent(0x0C, 0x0D).error());
        assertEquals(0, t.remainingExpectations());
        assertNull(client.multiPidAccepted());

        // The next round asks for both in one request again, and this ECU answers it.
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(0, t.remainingExpectations());
        assertEquals(list("010C0D", "010C", "010D", "010C0D"), tail(t.sent(), t.sent().size() - start));
        assertEquals(Boolean.TRUE, client.multiPidAccepted());
    }

    @Test
    public void q09_fallBackIsDecidedOnceASinglePidRequestAnswersWhatTheSharedOneDidNot() {
        // A Q-09 ECU with the ignition off at first: undecided while nothing answers, single-PID
        // requests for the session from the first round where one PID alone is answered.
        ObdClient client = connectedCan(t);
        int start = t.sent().size();
        t.expect("010C0D", "NO DATA\r\r>")
                .expect("010C", "NO DATA\r\r>")
                .expect("010D", "NO DATA\r\r>");
        assertFalse(client.readCurrent(0x0C, 0x0D).isOk());
        assertNull(client.multiPidAccepted());

        t.expect("010C0D", "NO DATA\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>")
                .expect("010D", "41 0D 3C\r\r>");
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(Boolean.FALSE, client.multiPidAccepted());

        t.expect("010C", "41 0C 1A F8\r\r>")
                .expect("010D", "41 0D 3C\r\r>");
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(0, t.remainingExpectations());
        assertEquals(list("010C0D", "010C", "010D", "010C0D", "010C", "010D", "010C", "010D"),
                tail(t.sent(), t.sent().size() - start));
        assertEquals(Boolean.FALSE, client.multiPidAccepted());
    }

    @Test
    public void incompleteSharedReplyDecidesNothingWhenTheMissingPidsFailSinglyToo() {
        // The ECU answered only the first PID of three; the other two get NO DATA alone as well
        // (it does not support them), so nothing shows that it refuses shared requests.
        ObdClient client = connectedCan(t);
        t.expect("010C0D05", "41 0C 1A F8\r\r>")
                .expect("010D", "NO DATA\r\r>")
                .expect("0105", "NO DATA\r\r>");
        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C, 0x0D, 0x05);
        assertEquals(1, r.value().size());
        assertNumber("1726.00", r.value().get(0));
        assertEquals(0, t.remainingExpectations());
        assertNull(client.multiPidAccepted());
    }

    @Test
    public void anEcuThatAcceptedAMultiPidRequestKeepsBatchingAfterOneFailedSharedRequest() {
        // Spec 5.2: batching is on once the ECU accepted a multi-PID request. A later shared
        // request that fails while the single-PID retries answer does not turn it off.
        ObdClient client = connectedCan(t);
        int start = t.sent().size();
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>")
                .expect("010C0D", "NO DATA\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>")
                .expect("010D", "41 0D 3C\r\r>")
                .expect("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(Boolean.TRUE, client.multiPidAccepted());
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(0, t.remainingExpectations());
        assertEquals(list("010C0D", "010C0D", "010C", "010D", "010C0D"), tail(t.sent(), t.sent().size() - start));
    }

    @Test
    public void pidOfUnknownLengthIsRequestedAloneAndBatchingStaysOn() {
        // obd-cj3: the PID table lists neither 64 nor 66, so nothing says where their data ends
        // in a shared reply. The vehicle supports 0C, 0D, 64 and 66.
        ObdClient client = connectedCan(t);
        assertTrue(client.canBatch(0x0C));
        assertFalse(client.canBatch(0x64));
        assertFalse(client.canBatch(0x66));
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>")
                .expect("0164", "41 64 7D 7E 7F 80 81\r\r>")
                .expect("0166", "41 66 01 0A 0B 0C 0D\r\r>");

        ObdResult<List<DecodedValue>> r = client.readCurrent(0x0C, 0x0D, 0x64, 0x66);

        assertEquals(0, t.remainingExpectations());
        assertEquals(list("010C0D", "0164", "0166"), tail(t.sent(), 3));
        assertEquals(Boolean.TRUE, client.multiPidAccepted());
        assertEquals(4, r.value().size());
        assertNumber("1726.00", r.value().get(0));
        assertNumber("60", r.value().get(1));
        // Each unknown PID holds its own bytes and nothing of the other.
        assertEquals(0x64, r.value().get(2).pid());
        assertArrayEquals(new int[] {0x7D, 0x7E, 0x7F, 0x80, 0x81}, r.value().get(2).raw());
        assertEquals(0x66, r.value().get(3).pid());
        assertArrayEquals(new int[] {0x01, 0x0A, 0x0B, 0x0C, 0x0D}, r.value().get(3).raw());

        // The next round still shares one request.
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>");
        assertEquals(2, client.readCurrent(0x0C, 0x0D).value().size());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void pidOfUnknownLengthBetweenKnownOnesDoesNotSplitTheirRequest() {
        ObdClient client = connectedCan(t);
        t.expect("010C0D", "41 0C 1A F8 0D 3C\r\r>")
                .expect("0164", "41 64 7D 7E 7F 80 81\r\r>");
        assertEquals(3, client.readCurrent(0x0C, 0x64, 0x0D).value().size());
        assertEquals(0, t.remainingExpectations());
        assertEquals(Boolean.TRUE, client.multiPidAccepted());
    }

    @Test
    public void oneKnownAndOneUnknownPidGoSinglyAndDecideNothingAboutBatching() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "41 0C 1A F8\r\r>")
                .expect("0164", "41 64 7D 7E 7F 80 81\r\r>");
        assertEquals(2, client.readCurrent(0x0C, 0x64).value().size());
        assertEquals(0, t.remainingExpectations());
        // No multi-PID request was made, so the ECU has neither accepted nor refused one.
        assertNull(client.multiPidAccepted());
    }

    @Test
    public void q10_appTimingRaisesAtstAfterNoDataOnAnAnsweredPid() {
        LinkOptions.Builder options = LinkOptions.builder().adaptiveTiming(LinkOptions.AdaptiveTiming.APP);
        expectAdapterInit(t, "ATAT0");
        expectCanVehicle(t);
        ObdClient client = client(t, options.readVinAtInit(false).build());
        assertTrue(client.initialize().vehicleConnected());
        t.expect("010C", "41 0C 1A F8\r\r>")
                .expect("010C", "NO DATA\r\r>")
                .expect("ATST64", "OK\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(ObdError.NO_DATA, client.readCurrent(0x0C).error());
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(list("010C", "ATST64", "010C"), tail(t.sent(), 3));
        assertEquals(0x64, client.appTimingValue());
    }

    /** Spec 4.4: the reset put the adapter back on its default wait; the raise was for this car. */
    @Test
    public void raisedAtstIsSentAgainAfterEveryRunOfTheInitialisation() {
        ObdClient client = appTimedWithRaisedAtst();
        for (int run = 0; run < 2; run++) {
            t.unsolicited("LV RESET\r\r>");
            expectAdapterInit(t, "ATAT0", "AT@1", null);
            t.expect("ATST64", "OK\r\r>");
            expectCanVehicleAgain(t);
            t.expect("010C", "41 0C 1A F8\r\r>");
            assertTrue(client.readCurrent(0x0C).isOk());
            assertEquals(0, t.remainingExpectations());
            assertEquals(0x64, client.appTimingValue());
        }
        // The next raise starts from the value that is set in the adapter.
        t.expect("010C", "NO DATA\r\r>").expect("ATSTC8", "OK\r\r>").expect("010C", "41 0C 1A F8\r\r>");
        assertEquals(ObdError.NO_DATA, client.readCurrent(0x0C).error());
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    /** The reset meets the ATST command itself: that value was taken, but never set. */
    @Test
    public void atstThatMeetsAnAdapterResetIsSentAgain() {
        ObdClient client = appTimedClient(t);
        t.expect("010C", "41 0C 1A F8\r\r>")
                .expect("010C", "NO DATA\r\r>")
                .expect("ATST64", "ELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT0", "AT@1", null);
        t.expect("ATST64", "OK\r\r>");
        expectCanVehicleAgain(t);
        t.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(ObdError.NO_DATA, client.readCurrent(0x0C).error());
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void defaultAtstIsNotSentAfterAnAdapterReset() {
        ObdClient client = appTimedClient(t);
        t.unsolicited("LV RESET\r\r>");
        expectAdapterInit(t, "ATAT0", "AT@1", null);
        expectCanVehicleAgain(t);
        t.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
        assertEquals(AppTiming.DEFAULT_ATST, client.appTimingValue());
    }

    /** A new connection is a new client: nothing of the last car's value is left. */
    @Test
    public void newConnectionStartsFromTheDefaultAtst() {
        appTimedWithRaisedAtst();
        ObdClient next = appTimedClient(TestSupport.transport()); // no ATST among its expected commands
        assertEquals(AppTiming.DEFAULT_ATST, next.appTimingValue());
    }

    private static ObdClient appTimedClient(ScriptedTransport s) {
        expectAdapterInit(s, "ATAT0");
        expectCanVehicle(s);
        ObdClient client = client(s, LinkOptions.builder()
                .adaptiveTiming(LinkOptions.AdaptiveTiming.APP).readVinAtInit(false).build());
        assertTrue(client.initialize().vehicleConnected());
        assertEquals(0, s.remainingExpectations());
        return client;
    }

    /** One NO DATA on a PID that answered before: ATST 64 is set in the adapter. */
    private ObdClient appTimedWithRaisedAtst() {
        ObdClient client = appTimedClient(t);
        t.expect("010C", "41 0C 1A F8\r\r>")
                .expect("010C", "NO DATA\r\r>")
                .expect("ATST64", "OK\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(ObdError.NO_DATA, client.readCurrent(0x0C).error());
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
        return client;
    }

    @Test
    public void appTimingLowersTowardObservedTimePlusMarginNeverBelowTwentyMilliseconds() {
        AppTiming timing = new AppTiming();
        for (int i = 0; i < AppTiming.SAMPLES; i++) {
            timing.onAnswer(0);
        }
        int expected = Math.max(AppTiming.MIN_ATST, (int) Math.ceil(AppTiming.MARGIN_MILLIS / 4.0));
        assertEquals(expected, timing.takePending());
        assertTrue(timing.current() >= AppTiming.MIN_ATST);
        assertEquals(-1, timing.takePending());
        timing.onAdapterReset();
        assertEquals("a lowered value too", expected, timing.takePending());
        timing.onNoDataAfterAnswer();
        assertEquals(2 * expected, timing.takePending());
    }

    @Test
    public void q12_interleavedMultiEcuReplies() {
        ObdClient client = connectedCan(t);
        t.expect("ATH1", "OK\r\r>")
                .expect("0902", "7E8 10 14 49 02 01 31 48 47\r7E9 03 7F 09 11\r7E8 21 42 48 34 31 4A 58 4D\r"
                        + "7E8 22 4E 31 30 39 31 38 36\r\r>")
                .expect("ATH0", "OK\r\r>");
        ObdResult<List<VehicleInfo>> r = client.readVehicleInfo(VehicleInfo.VIN, true);
        assertTrue(r.toString(), r.isOk());
        assertEquals(1, r.value().size());
        assertEquals(0x7E8, r.value().get(0).ecu());
        assertEquals(TEST_VIN, r.value().get(0).text());
        assertEquals(1, r.ecuFailures().size());
        assertEquals(0x7E9, r.ecuFailures().get(0).ecu());
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.ecuFailures().get(0).error());
        assertEquals(0x11, r.ecuFailures().get(0).nrc());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void headersRestoredAfterAFailedRequest() {
        ObdClient client = connectedCan(t);
        t.expect("ATH1", "OK\r\r>").expect("03", "NO DATA\r\r>").expect("ATH0", "OK\r\r>");
        assertEquals(ObdError.NO_DATA, client.readDtcs(Dtc.Kind.STORED, true).error());
        assertEquals("ATH0", t.sent().get(t.sent().size() - 1));
    }

    @Test
    public void storedDtcsMultiLineHeadersOff() {
        ObdClient client = connectedCan(t);
        t.expect("03", "00A\r0: 43 04 01 33 03 00\r1: 04 20 C1 00\r\r>");
        ObdResult<List<Dtc>> r = client.readDtcs(Dtc.Kind.STORED);
        assertEquals(4, r.value().size());
        assertEquals("U0100", r.value().get(3).code());
    }

    @Test
    public void pendingAndPermanentDtcs() {
        ObdClient client = connectedCan(t);
        t.expect("07", "47 01 01 71\r\r>").expect("0A", "4A 01 04 20\r\r>");
        assertEquals("P0171", client.readDtcs(Dtc.Kind.PENDING).value().get(0).code());
        assertEquals(Dtc.Kind.PERMANENT, client.readDtcs(Dtc.Kind.PERMANENT).value().get(0).kind());
    }

    @Test
    public void m04_01_clearAcceptedAndConfirmed() {
        ObdClient client = connectedCan(t);
        t.expect("04", "44\r\r>")
                .expect("03", "43 01 01 33\r\r>")
                .expect("07", "47 00\r\r>")
                .expect("0A", "4A 00\r\r>")
                .expect("0101", "41 01 00 07 65 00\r\r>");
        ClearResult r = client.clearDtcs(ClearConfirmation.userConfirmed());
        assertEquals(ClearResult.Outcome.ACCEPTED, r.outcome());
        assertEquals(1, r.remainingDtcs().size());
        assertFalse(r.monitorStatus().get(0).monitorStatus().milOn());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void m04_02_clearRefusedIsNotRetried() {
        ObdClient client = connectedCan(t);
        t.expect("04", "7F 04 22\r\r>");
        ClearResult r = client.clearDtcs(ClearConfirmation.userConfirmed());
        assertEquals(ClearResult.Outcome.REFUSED, r.outcome());
        assertEquals(0x22, r.nrc());
        assertTrue(r.message(), r.message().contains("engine off"));
        int clears = 0;
        for (String s : t.sent()) {
            if (s.equals("04")) {
                clears++;
            }
        }
        assertEquals(1, clears);
    }

    @Test
    public void q14_clearWaitsWhileResponsePendingRepeats() {
        ObdClient client = connectedCan(t);
        t.expect("04", Reply.text("7F 04 78\r\r").then(1_000, "7F 04 78\r\r").then(1_000, "44\r\r>"))
                .expect("03", "43 00\r\r>")
                .expect("07", "47 00\r\r>")
                .expect("0A", "4A 00\r\r>")
                .expect("0101", "41 01 00 07 65 00\r\r>");
        ClearResult r = client.clearDtcs(ClearConfirmation.userConfirmed());
        assertEquals(ClearResult.Outcome.ACCEPTED, r.outcome());
        assertTrue(r.remainingDtcs().isEmpty());
    }

    @Test
    public void clearWithoutConfirmationIsRefusedByTheLayer() {
        ObdClient client = connectedCan(t);
        try {
            client.clearDtcs(null);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals(0, t.remainingExpectations());
        }
    }

    @Test
    public void freezeFrameSnapshot() {
        ObdClient client = connectedCan(t);
        t.expect("020200", "42 02 00 01 00\r\r>")
                .expect("020000", "42 00 00 40 10 00 00\r\r>")
                .expect("020C00", "42 0C 00 1A F8\r\r>");
        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);
        assertTrue(r.toString(), r.isOk());
        assertEquals("P0100", r.value().dtc().code());
        DecodedValue rpm = r.value().values().get(1);
        assertEquals(0x0C, rpm.pid());
        assertNumber("1726.00", rpm);
        assertNotNull(client.cachedFreezeFrame());
    }

    @Test
    public void aFreezeFramePidThatFailsIsReportedAndTheOthersKept() {
        ObdClient client = connectedCan(t);
        t.expect("020200", "42 02 00 01 00\r\r>")
                .expect("020000", "42 00 00 08 18 00 00\r\r>") // PIDs 05, 0C and 0D
                .expect("020500", "BUS ERROR\r\r>")
                .expect("020C00", "42 0C 00 1A F8\r\r>")
                .expect("020D00", "NO DATA\r\r>");
        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);
        assertTrue(r.toString(), r.isOk());
        assertEquals("P0100", r.value().dtc().code());
        assertEquals(2, r.value().values().size());
        assertNumber("1726.00", r.value().values().get(1));
        assertEquals(2, r.ecuFailures().size());
        assertRequestFailure(ObdError.BUS_ERROR, "02 05: BUS_ERROR", r.ecuFailures().get(0));
        assertRequestFailure(ObdError.NO_DATA, "02 0D: NO_DATA", r.ecuFailures().get(1));
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void aFailedWalkOfTheFreezeFramePidsIsReportedAndTheDtcKept() {
        ObdClient client = connectedCan(t);
        t.expect("020200", "42 02 00 01 00\r\r>").expect("020000", "BUS ERROR\r\r>");
        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);
        assertTrue(r.toString(), r.isOk());
        assertEquals("P0100", r.value().dtc().code());
        assertEquals(1, r.value().values().size());
        assertEquals(1, r.ecuFailures().size());
        assertRequestFailure(ObdError.BUS_ERROR, "02 00: BUS_ERROR", r.ecuFailures().get(0));
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void aFreezeFramePidThatAnEcuRefusesIsReportedOnce() {
        ObdClient client = connectedCan(t);
        t.expect("020200", "42 02 00 01 00\r\r>")
                .expect("020000", "42 00 00 08 00 00 00\r\r>")
                .expect("020500", "7F 02 12\r\r>");
        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);
        assertTrue(r.toString(), r.isOk());
        assertEquals(1, r.ecuFailures().size());
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.ecuFailures().get(0).error());
        assertEquals(0x12, r.ecuFailures().get(0).nrc());
    }

    @Test
    public void aLaterRangeOfTheFreezeFramePidsThatFailsIsReportedAndTheValuesKept() {
        ObdClient client = connectedCan(t);
        t.expect("020200", "42 02 00 01 00\r\r>")
                .expect("020000", "42 00 00 00 10 00 01\r\r>") // PID 0C, and the range 20
                .expect("022000", "BUS ERROR\r\r>")
                .expect("020C00", "42 0C 00 1A F8\r\r>");
        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);
        assertTrue(r.toString(), r.isOk());
        assertEquals(2, r.value().values().size());
        assertNumber("1726.00", r.value().values().get(1));
        assertEquals(1, r.ecuFailures().size());
        assertRequestFailure(ObdError.BUS_ERROR, "02 20: BUS_ERROR", r.ecuFailures().get(0));
        assertEquals(0, t.remainingExpectations());
    }

    /** Services 01, 06, 08 and 09 share the walk; NO DATA for an announced range is a failure too. */
    @Test
    public void aLaterRangeThatFailsIsReportedForEveryService() {
        for (int service : new int[] {0x01, 0x06, 0x08, 0x09}) {
            String request = String.format("%02X", service);
            String answer = String.format("%02X", service + 0x40);
            String[][] replies = {{"NO DATA", "NO_DATA"}, {"BUFFER FULL", "BUFFER_FULL"},
                    {answer + " 20 80", "MALFORMED_RESPONSE"}}; // the last is too short for a bitmap
            for (String[] reply : replies) {
                ScriptedTransport s = TestSupport.transport();
                ObdClient client = connectedCan(s);
                s.expect(request + "00", answer + " 00 40 00 00 01\r\r>") // 02, and the range 20
                        .expect(request + "20", reply[0] + "\r\r>");
                ObdResult<com.obddroid.link.decode.SupportedPids> r = client.discoverSupported(service);
                String at = request + " " + reply[1] + ": " + r;
                assertTrue(at, r.isOk());
                assertTrue(at, r.value().isSupported(0x02));
                assertEquals(at, 1, r.ecuFailures().size());
                assertRequestFailure(ObdError.valueOf(reply[1]), service, request + " 20: " + reply[1],
                        r.ecuFailures().get(0));
                assertEquals(at, 0, s.remainingExpectations());
            }
        }
    }

    @Test
    public void aLaterRangeThatAnEcuRefusesIsReportedOnce() {
        ObdClient client = connectedCan(t);
        t.expect("0900", "49 00 40 00 00 01\r\r>").expect("0920", "7F 09 12\r\r>");
        ObdResult<com.obddroid.link.decode.SupportedPids> r = client.discoverSupported(0x09);
        assertTrue(r.toString(), r.isOk());
        assertEquals(1, r.ecuFailures().size());
        assertEquals(ObdError.NEGATIVE_RESPONSE, r.ecuFailures().get(0).error());
        assertEquals(0x12, r.ecuFailures().get(0).nrc());
    }

    private static void assertRequestFailure(ObdError error, String detail, EcuFailure f) {
        assertRequestFailure(error, 0x02, detail, f);
    }

    private static void assertRequestFailure(ObdError error, int service, String detail, EcuFailure f) {
        assertEquals(EcuMessage.UNKNOWN_ECU, f.ecu());
        assertEquals(error, f.error());
        assertEquals(service, f.service());
        assertEquals(detail, f.detail());
    }

    @Test
    public void noFreezeFrameStored() {
        ObdClient client = connectedCan(t);
        t.expect("020200", "42 02 00 00 00\r\r>");
        ObdResult<FreezeFrame> r = client.snapshotFreezeFrame(0);
        assertFalse(r.value().exists());
    }

    @Test
    public void supportedInfoTypes() {
        ObdClient client = connectedCan(t);
        t.expect("0900", "49 00 55 40 10 00\r\r>");
        ObdResult<com.obddroid.link.decode.SupportedPids> r = client.discoverSupported(0x09);
        assertTrue(r.value().isSupported(0x02));
        assertTrue(r.value().isSupported(0x14));
    }

    @Test
    public void threeTimeoutsInARowLoseTheLink() {
        ObdClient client = connectedCan(t);
        for (int i = 0; i < 6; i++) {
            t.expect("010C", Reply.silence());
        }
        assertEquals(ObdError.TIMEOUT, client.readCurrent(0x0C).error());
        assertEquals(ObdError.TIMEOUT, client.readCurrent(0x0C).error());
        assertEquals(ObdError.LINK_LOST, client.readCurrent(0x0C).error());
        assertEquals(LinkState.LINK_LOST, client.state());
        assertTrue("the transport is closed", t.isClosed());
        assertEquals(0, t.remainingExpectations()); // one resend per request
        assertEquals(ObdError.LINK_LOST, client.readCurrent(0x0D).error());
    }

    @Test
    public void endOfStreamIsLinkLost() {
        ObdClient client = connectedCan(t);
        t.expect("010C", Reply.text("41 0C").thenEndOfStream());
        assertEquals(ObdError.LINK_LOST, client.readCurrent(0x0C).error());
        assertEquals(LinkState.LINK_LOST, client.state());
        assertTrue("the transport is closed", t.isClosed());
    }

    @Test
    public void dataDisableMaxSuspendsAPid() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "NO DATA\r\r>").expect("010C", "NO DATA\r\r>").expect("010C", "7F 01 31\r\r>");
        client.readCurrent(0x0C);
        client.readCurrent(0x0C);
        assertFalse(client.isSuspended(0x0C));
        client.readCurrent(0x0C);
        assertTrue(client.isSuspended(0x0C));
        client.resume(0x0C);
        assertFalse(client.isSuspended(0x0C));
    }

    @Test
    public void noAnswerToSupportedPidsIsNoVehicleData() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "NO DATA\r\r>").expect("0100", "NO DATA\r\r>");
        client.readCurrent(0x0C);
        assertEquals("one PID without data says nothing about the vehicle", LinkState.VEHICLE_CONNECTED,
                client.state());
        assertEquals(ObdError.NO_DATA, client.discoverSupported(0x01).error());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());

        // Any answer from an ECU, even a refusal, brings the vehicle back.
        t.expect("010C", "7F 01 22\r\r>");
        client.readCurrent(0x0C);
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void unreachableVehicleBusIsNoVehicleData() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "UNABLE TO CONNECT\r\r>").expect("010C", "BUS INIT: ...ERROR\r\r>")
                .expect("010C", "41 0C 1A F8\r\r>");
        client.readCurrent(0x0C);
        client.readCurrent(0x0C);
        client.readCurrent(0x0C); // an answer: the count starts again
        for (int i = 0; i < 3; i++) {
            assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
            t.expect("010C", "UNABLE TO CONNECT\r\r>");
            client.readCurrent(0x0C);
        }
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
    }

    /** Spec 9: CAN ERROR counts when the detection after it fails too, whatever that one gets. */
    @Test
    public void canErrorOnEveryRequestIsNoVehicleData() {
        for (String second : new String[] {"CAN ERROR\r\r>", "UNABLE TO CONNECT\r\r>", "NO DATA\r\r>"}) {
            ScriptedTransport script = TestSupport.transport();
            ObdClient client = connectedCan(script);
            for (int i = 0; i < 3; i++) {
                assertEquals(second + i, LinkState.VEHICLE_CONNECTED, client.state());
                script.expect("010C", "CAN ERROR\r\r>")
                        .expect("0100", "CAN ERROR\r\r>").expect("0100", second);
                assertEquals(second + i, ObdError.BUS_ERROR, client.readCurrent(0x0C).error());
            }
            assertEquals(second, LinkState.NO_VEHICLE_DATA, client.state());

            script.expect("0100", "41 00 BE 3E B8 10\r\r>");
            client.checkVehicle();
            assertEquals(second, LinkState.VEHICLE_CONNECTED, client.state());
            assertEquals(second, 0, script.remainingExpectations());
        }
    }

    @Test
    public void canErrorWithAWorkingDetectionDoesNotCount() {
        ObdClient client = connectedCan(t);
        for (int i = 0; i < 5; i++) {
            t.expect("010C", "CAN ERROR\r\r>")
                    .expect("0100", "41 00 BE 3E B8 10\r\r>").expect("ATDPN", "A6\r\r>")
                    .expect("010C", "CAN ERROR\r\r>");
            assertEquals(ObdError.BUS_ERROR, client.readCurrent(0x0C).error());
            assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        }
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void canErrorWithADetectionThatAnEcuRefusesDoesNotCount() {
        ObdClient client = connectedCan(t);
        for (int i = 0; i < 5; i++) {
            t.expect("010C", "CAN ERROR\r\r>").expect("0100", "7F 01 22\r\r>");
            assertEquals(ObdError.BUS_ERROR, client.readCurrent(0x0C).error());
            assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        }
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void anAnswerBetweenCanErrorsStartsTheCountAgain() {
        ObdClient client = connectedCan(t);
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 2; i++) {
                t.expect("010C", "CAN ERROR\r\r>")
                        .expect("0100", "CAN ERROR\r\r>").expect("0100", "CAN ERROR\r\r>");
                client.readCurrent(0x0C);
            }
            t.expect("010C", "41 0C 1A F8\r\r>");
            assertTrue(client.readCurrent(0x0C).isOk());
            assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        }
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void selectingAnEcuDoesNotMakeASilentVehicleConnected() {
        ObdClient client = connectedCan(t);
        t.expect("0100", "NO DATA\r\r>");
        client.checkVehicle();
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
        t.expect("0100", "41 00 BE 3E B8 10\r\r>");
        client.checkVehicle();
        assertEquals(LinkState.ECU_SELECTED, client.state());
    }

    @Test
    public void resetOnErrorCountRunsInitAgain() {
        ObdClient client = connectedCan(t, LinkOptions.builder().resetOnErrorCount(2));
        t.expect("010C", "7F 01 22\r\r>").expect("010C", "7F 01 22\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null); // "?" once: not sent again this session
        expectCanVehicleAgain(t);
        client.readCurrent(0x0C);
        client.readCurrent(0x0C);
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    @Test
    public void adapterResetRunsInitAgain() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    /** Spec 9: the adapter restarts while a request is under way; its banner ends that request. */
    @Test
    public void startBannerInAReplyRunsInitAgain() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "\r\rELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals("at once, not before the next request", 0, t.remainingExpectations());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());

        t.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue("one reset, one initialisation", client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    /** The adapter takes longer to start than the app waits: init runs before the request is resent. */
    @Test
    public void startBannerAfterTheTimeoutRunsInitBeforeTheResend() {
        ObdClient client = connectedCan(t);
        t.expect("010C", "\r\rELM327 v1.5\r"); // no prompt in time
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        t.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void unsolicitedLvResetRunsInitBeforeTheNextRequest() {
        ObdClient client = connectedCan(t);
        t.unsolicited("LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        t.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    /** ATI, ATZ and ATWS sent raw answer with the banner; to any other raw command it is a restart. */
    @Test
    public void startBannerInAReplyToARawCommand() {
        ObdClient client = connectedCan(t);
        for (String command : new String[] {"ATI", "ATWS", "ATZ"}) {
            t.expect(command, "ELM327 v1.5\r\r>");
            assertTrue(command, client.raw(command, 1_000).isOk());
        }
        t.expect("ATRV", "ELM327 v1.5\r\r>");
        assertEquals(ElmStatus.ADAPTER_RESET, client.raw("ATRV", 1_000).status());
        assertEquals(0, t.remainingExpectations());

        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        t.expect("ATRV", "12.6V\r\r>");
        assertEquals("12.6V", client.raw("ATRV", 1_000).firstLine());
        assertEquals(0, t.remainingExpectations());
    }

    /** Q-16 and custom commands: a banner in the reply to an init step changes nothing. */
    @Test
    public void startBannerInAReplyToACustomInitCommandIsNoReset() {
        expectInitWithSettings("AT@1", "?\r\r>", "ELM327 v1.5\r\r>");
        expectCanVehicle(t);
        ObdClient client = client(t, LinkOptions.builder().readVinAtInit(false)
                .preferredProtocol(ElmProtocol.ISO_15765_4_CAN_11_500).customInitCommand("ATSTFF").build());
        assertTrue(client.initialize().vehicleConnected());
        t.expect("0105", "41 05 7B\r\r>");
        assertTrue(client.readCurrent(0x05).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    /** Spec 9: a reset during the first detection; the vehicle that the new initialisation finds counts. */
    @Test
    public void resetDuringTheFirstDetectionEndsInTheResultOfTheNewInit() {
        for (String reset : new String[] {"\r\rELM327 v1.5\r\r>", "LV RESET\r\r>"}) {
            ScriptedTransport s = TestSupport.transport();
            expectAdapterInit(s).expect("0100", reset);
            expectAdapterInit(s, "ATAT1", "AT@1", null);
            expectCanVehicle(s).expect("0902", VIN_HEADERS_OFF);
            ObdClient client = client(s, LinkOptions.defaults());
            Recorder recorder = new Recorder();
            client.addListener(recorder);

            InitResult r = client.initialize();

            assertEquals(0, s.remainingExpectations());
            assertTrue(r.vehicleConnected());
            assertNull(r.error());
            assertEquals(ElmProtocol.ISO_15765_4_CAN_11_500, r.adapter().protocol());
            assertTrue(r.supportedPids().isSupported(0x0C));
            assertEquals(TEST_VIN, r.vin().get(0).text());
            assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
            assertTrue(client.isVehicleReached());
            assertEquals(list("DISCONNECTED>ADAPTER_INIT", "ADAPTER_INIT>ADAPTER_READY", "ADAPTER_READY>SEARCHING",
                    "SEARCHING>ADAPTER_INIT", "ADAPTER_INIT>ADAPTER_READY", "ADAPTER_READY>SEARCHING",
                    "SEARCHING>VEHICLE_CONNECTED"), recorder.states);

            s.expect("010C", "41 0C 1A F8\r\r>");
            assertTrue(client.readCurrent(0x0C).isOk());
            assertEquals(0, s.remainingExpectations());
        }
    }

    /** The same reset, but the new initialisation finds no vehicle either. */
    @Test
    public void resetDuringTheFirstDetectionWithoutAVehicleIsNoVehicleData() {
        expectAdapterInit(t).expect("0100", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null).expect("0100", "SEARCHING...\rUNABLE TO CONNECT\r\r>");
        ObdClient client = client(t, noVin());
        InitResult r = client.initialize();
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.NO_VEHICLE_DATA, r.state());
        assertEquals(ObdError.ADAPTER_RESET, r.error());
        assertTrue(r.adapterReady());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
        assertFalse(client.isVehicleReached());
    }

    /** A vehicle asked for later, on a link that is open but never reached one. */
    @Test
    public void resetDuringALaterDetectionEndsInTheResultOfTheNewInit() {
        expectAdapterInit(t).expect("0100", "UNABLE TO CONNECT\r\r>");
        ObdClient client = client(t, noVin());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.initialize().state());

        t.expect("0100", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicle(t);
        assertTrue(client.discoverSupported(0x01).value().isSupported(0x0C));
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    /** 0100 and ATDPN of a vehicle whose supported PIDs go on to 0140. */
    private static ScriptedTransport expectWalkingVehicle(ScriptedTransport s) {
        return s.expect("0100", "SEARCHING...\r41 00 BE 3E B8 11\r\r>").expect("ATDPN", "A6\r\r>");
    }

    /** The ranges after 0100 of the same vehicle: PIDs 21 and 42 are the ones to look for. */
    private static ScriptedTransport expectWalk(ScriptedTransport s) {
        return s.expect("0120", "41 20 80 01 A0 01\r\r>").expect("0140", "41 40 40 00 00 00\r\r>");
    }

    /** Spec 9: a reset on a later range; the full set of the new initialisation is not replaced. */
    @Test
    public void resetDuringTheWalkOfTheConnectKeepsTheSetOfTheNewInit() {
        for (String reset : new String[] {"\r\rELM327 v1.5\r\r>", "LV RESET\r\r>"}) {
            for (String range : new String[] {"0120", "0140"}) {
                ScriptedTransport s = TestSupport.transport();
                expectWalkingVehicle(expectAdapterInit(s));
                if (range.equals("0140")) {
                    s.expect("0120", "41 20 80 01 A0 01\r\r>");
                }
                s.expect(range, reset);
                expectAdapterInit(s, "ATAT1", "AT@1", null);
                expectWalk(expectWalkingVehicle(s));
                TestSupport.expectEcuAddresses(s, "7E8 06 41 00 BE 3E B8 11\r\r>").expect("0902", VIN_HEADERS_OFF);
                ObdClient client = client(s, LinkOptions.defaults());
                Recorder recorder = new Recorder();
                client.addListener(recorder);

                InitResult r = client.initialize();

                assertEquals(range, 0, s.remainingExpectations()); // and the VIN is read once
                assertTrue(range, r.vehicleConnected());
                assertNull(range, r.error());
                assertTrue(range, r.supportedPids().isSupported(0x21));
                assertTrue(range, r.supportedPids().isSupported(0x42));
                assertTrue(range, client.supportedPids().isSupported(0x42));
                assertEquals(range, TEST_VIN, r.vin().get(0).text());
                assertEquals(range, LinkState.VEHICLE_CONNECTED, client.state());
                assertEquals(range, list("SEARCHING>ADAPTER_INIT", "ADAPTER_INIT>ADAPTER_READY",
                        "ADAPTER_READY>SEARCHING", "SEARCHING>VEHICLE_CONNECTED"), tail(recorder.states, 4));
            }
        }
    }

    /** The same in a discovery that the app asks for on a connected vehicle. */
    @Test
    public void resetDuringALaterDiscoveryKeepsTheSetOfTheNewInit() {
        ObdClient client = connectedCan(t);
        t.expect("0100", "41 00 BE 3E B8 11\r\r>").expect("0120", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectWalk(expectWalkingVehicle(t));

        ObdResult<com.obddroid.link.decode.SupportedPids> r = client.discoverSupported(0x01);

        assertEquals(0, t.remainingExpectations());
        assertTrue(r.isOk());
        assertTrue(r.value().isSupported(0x42));
        assertTrue(client.supportedPids().isSupported(0x42));
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    /** The first discovery on a link that never reached a vehicle takes the PIDs from the detection. */
    @Test
    public void aLaterRangeThatFailsInTheDetectionIsReportedByTheDiscovery() {
        expectAdapterInit(t).expect("0100", "UNABLE TO CONNECT\r\r>");
        ObdClient client = client(t, noVin());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.initialize().state());

        expectWalkingVehicle(t).expect("0120", "BUS ERROR\r\r>");
        assertOnlyRange20Failed(client.discoverSupported(0x01));
        assertEquals(0, t.remainingExpectations());

        // The failure belongs to that detection: the next discovery reads all ranges.
        expectWalk(t.expect("0100", "41 00 BE 3E B8 11\r\r>"));
        ObdResult<com.obddroid.link.decode.SupportedPids> again = client.discoverSupported(0x01);
        assertTrue(again.value().isSupported(0x42));
        assertTrue(again.toString(), again.ecuFailures().isEmpty());
        assertEquals(0, t.remainingExpectations());
    }

    /** The same detection, with a reset on its 0100: the new initialisation walks the ranges. */
    @Test
    public void aLaterRangeThatFailsAfterAResetInTheDetectionIsReportedByTheDiscovery() {
        expectAdapterInit(t).expect("0100", "UNABLE TO CONNECT\r\r>");
        ObdClient client = client(t, noVin());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.initialize().state());

        t.expect("0100", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectWalkingVehicle(t).expect("0120", "BUS ERROR\r\r>");
        assertOnlyRange20Failed(client.discoverSupported(0x01));
        assertEquals(0, t.remainingExpectations());
    }

    /** A reset on a later range: only what failed in the walk of the new initialisation counts. */
    @Test
    public void aLaterRangeThatFailsInTheNewInitIsReportedByTheDiscovery() {
        ObdClient client = connectedCan(t);
        t.expect("0100", "41 00 BE 3E B8 11\r\r>").expect("0120", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectWalkingVehicle(t).expect("0120", "BUS ERROR\r\r>");
        assertOnlyRange20Failed(client.discoverSupported(0x01));
        assertEquals(0, t.remainingExpectations());
    }

    private static void assertOnlyRange20Failed(ObdResult<com.obddroid.link.decode.SupportedPids> r) {
        assertTrue(r.toString(), r.isOk());
        assertTrue(r.value().isSupported(0x0C));
        assertEquals(r.toString(), 1, r.ecuFailures().size());
        assertRequestFailure(ObdError.BUS_ERROR, 0x01, "01 20: BUS_ERROR", r.ecuFailures().get(0));
    }

    /** Spec 9: a reset after 0100 was answered, and the new initialisation finds no vehicle. */
    @Test
    public void resetLaterInTheConnectWithoutAVehicleIsNoVehicleData() {
        for (String at : new String[] {"0120", "ATH1", "0902"}) {
            ScriptedTransport s = TestSupport.transport();
            expectAdapterInit(s);
            if (at.equals("0120")) {
                expectWalkingVehicle(s).expect("0120", "LV RESET\r\r>");
            } else if (at.equals("ATH1")) { // the request that learns the ECU addresses
                expectCanVehicleAgain(s).expect("ATH1", "OK\r\r>").expect("0100", "LV RESET\r\r>");
            } else {
                expectCanVehicle(s).expect("0902", "\r\rELM327 v1.5\r\r>");
            }
            expectAdapterInit(s, "ATAT1", "AT@1", null).expect("0100", "SEARCHING...\rUNABLE TO CONNECT\r\r>");
            if (at.equals("ATH1")) {
                s.expect("ATH0", "OK\r\r>");
            }
            ObdClient client = client(s, LinkOptions.defaults());
            Recorder recorder = new Recorder();
            client.addListener(recorder);

            InitResult r = client.initialize();

            assertEquals(at, 0, s.remainingExpectations());
            assertEquals(at, LinkState.NO_VEHICLE_DATA, r.state());
            assertEquals(at, ObdError.NO_VEHICLE_BUS, r.error());
            assertTrue(at, r.adapterReady());
            assertEquals(at, LinkState.NO_VEHICLE_DATA, client.state());
            assertEquals(at, "SEARCHING>NO_VEHICLE_DATA", recorder.states.get(recorder.states.size() - 1));
            assertFalse(at, client.isVehicleReached());

            // The timed recheck of a silent vehicle detects it in full (spec 10).
            expectCanVehicleAgain(s);
            if (at.equals("0120")) {
                TestSupport.expectEcuAddresses(s, "7E8 06 41 00 BE 3E B8 10\r\r>");
            }
            s.expect("0902", VIN_HEADERS_OFF);
            client.checkVehicle();
            assertEquals(at, 0, s.remainingExpectations());
            assertEquals(at, LinkState.VEHICLE_CONNECTED, client.state());
        }
    }

    private static SupportedPidCache.Storage emptyStorage() {
        return new SupportedPidCache.Storage() {
            @Override
            public String load(String key) {
                return null;
            }

            @Override
            public void save(String key, String value) {
                fail("nothing to store for " + key);
            }

            @Override
            public void remove(String key) {
                fail("nothing to remove for " + key);
            }
        };
    }

    /** With a cache the VIN is read before the walk: no walk after a reset that lost the vehicle. */
    @Test
    public void resetInTheVinReadBeforeTheWalkWithoutAVehicleIsNoVehicleData() {
        expectWalkingVehicle(expectAdapterInit(t)).expect("0902", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null).expect("0100", "UNABLE TO CONNECT\r\r>");
        ObdClient client = client(t, LinkOptions.defaults());
        client.useSupportedPidCache(new SupportedPidCache(emptyStorage(), t.clock()), "adapter");
        assertEquals(LinkState.NO_VEHICLE_DATA, client.initialize().state());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
        assertFalse(client.isVehicleReached());
    }

    /** A discovery that lost the vehicle on the way fails; the set known before it stays. */
    @Test
    public void resetDuringALaterDiscoveryWithoutAVehicleFails() {
        ObdClient client = connectedCan(t);
        com.obddroid.link.decode.SupportedPids known = client.supportedPids();
        t.expect("0100", "41 00 BE 3E B8 11\r\r>").expect("0120", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null).expect("0100", "UNABLE TO CONNECT\r\r>");
        assertEquals(ObdError.NO_VEHICLE_BUS, client.discoverSupported(0x01).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
        assertSame(known, client.supportedPids());
    }

    /** No loop: the second reset with no good reply in between ends the link. */
    @Test
    public void secondResetInARowGivesUpTheLink() {
        for (String reset : new String[] {"\r\rELM327 v1.5\r\r>", "LV RESET\r\r>"}) {
            ScriptedTransport s = TestSupport.transport();
            ObdClient client = connectedCan(s);
            s.expect("010C", reset);
            expectAdapterInit(s, "ATAT1", "AT@1", null);
            expectCanVehicleAgain(s);
            s.expect("010C", reset);
            assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
            assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
            assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
            assertEquals("no other initialisation", 0, s.remainingExpectations());
            assertEquals(LinkState.LINK_LOST, client.state());
            assertTrue(s.isClosed());
            assertEquals(ObdError.LINK_LOST, client.readCurrent(0x0C).error());
        }
    }

    /** NO DATA is a good reply here: the adapter completed the request. */
    @Test
    public void resetsWithAGoodReplyInBetweenAreNotInARow() {
        ObdClient client = connectedCan(t);
        for (String reply : new String[] {"41 0C 1A F8\r\r>", "NO DATA\r\r>", "41 0C 1A F8\r\r>"}) {
            t.expect("010C", "ELM327 v1.5\r\r>");
            expectAdapterInit(t, "ATAT1", "AT@1", null);
            expectCanVehicleAgain(t);
            assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
            t.expect("010C", reply);
            client.readCurrent(0x0C);
            assertEquals(0, t.remainingExpectations());
            assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        }
    }

    /** The adapter resets again while the vehicle is detected again: that is the second in a row. */
    @Test
    public void resetDuringTheNewInitGivesUpTheLinkBeforeTheNextRequest() {
        ObdClient client = connectedCan(t);
        t.unsolicited("ELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        t.expect("0100", "ELM327 v1.5\r\r>");
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.LINK_LOST, client.state());
        assertTrue(t.isClosed());
    }

    /** Spec 9: the start banner between two requests; the settings are back before the next one. */
    @Test
    public void adapterRestartWhileIdleRunsInitBeforeTheNextRequest() {
        LinkOptions.Builder options = LinkOptions.builder().readVinAtInit(false)
                .preferredProtocol(ElmProtocol.ISO_15765_4_CAN_11_500)
                .customInitCommand("ATSTFF");
        expectInitWithSettings("AT@1", "?\r\r>");
        expectCanVehicle(t);
        ObdClient client = client(t, options.build());
        assertTrue(client.initialize().vehicleConnected());
        Recorder recorder = new Recorder();
        client.addListener(recorder);

        t.unsolicited("\r\rELM327 v1.5\r\r>");
        expectInitWithSettings("AT@1", null);
        expectCanVehicleAgain(t);
        t.expect("010C", "41 0C 1A F8\r\r>").expect("010C", "41 0C 1A F8\r\r>");
        assertNumber("1726.00", client.readCurrent(0x0C).value().get(0));
        assertEquals(Arrays.asList("VEHICLE_CONNECTED>ADAPTER_INIT", "ADAPTER_INIT>ADAPTER_READY",
                "ADAPTER_READY>SEARCHING", "SEARCHING>VEHICLE_CONNECTED"), recorder.states);
        assertTrue("once per restart", client.readCurrent(0x0C).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    /** Steps 2-10 with a preferred protocol and one custom init command. */
    private void expectInitWithSettings(String optional, String reply) {
        expectInitWithSettings(optional, reply, "OK\r\r>");
    }

    private void expectInitWithSettings(String optional, String reply, String customReply) {
        t.expect("ATZ", "ATZ\r\r\rELM327 v1.5\r\r>").expect("ATE0", "ATE0\rOK\r\r>");
        for (String command : new String[] {"ATL0", "ATS1", "ATH0", "ATAT1", "ATSP6"}) {
            t.expect(command, "OK\r\r>");
        }
        t.expect("ATSTFF", customReply);
        t.expect("ATI", "ELM327 v1.5\r\r>");
        if (reply != null) {
            t.expect(optional, reply);
        }
        t.expect("ATRV", "12.6V\r\r>");
    }

    @Test
    public void otherUnsolicitedBytesDoNotRunInitAgain() {
        ObdClient client = connectedCan(t);
        t.unsolicited("41 0C 00 00\r").unsolicited("OK\r\r>");
        t.expect("0105", "41 05 7B\r\r>");
        assertNumber("83", client.readCurrent(0x05).value().get(0));
        assertEquals(0, t.remainingExpectations());
    }

    /** Q-16: the banner sent on connect, before the first command or late among the init steps. */
    @Test
    public void q16_bannerOnConnectIsNoRestart() {
        t.unsolicited("ELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "ATL0", "OK\r\r>ELM327 v1.5\r\r>");
        expectCanVehicle(t);
        ObdClient client = client(t, noVin());
        assertTrue(client.initialize().vehicleConnected());
        t.expect("0105", "41 05 7B\r\r>");
        assertTrue(client.readCurrent(0x05).isOk());
        assertEquals(0, t.remainingExpectations());
    }

    /** As after LV RESET: the selection ends, and a request meant for the one ECU is not sent to all. */
    @Test
    public void adapterRestartWhileIdleForgetsTheSelectedEcu() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        t.unsolicited("ELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        ClearResult r = client.clearDtcs(ClearConfirmation.userConfirmed());
        assertEquals(ClearResult.Outcome.FAILED, r.outcome());
        assertEquals(ObdError.ADAPTER_RESET, r.error());
        assertFalse(t.sent().contains("04"));
        assertEquals(0, t.remainingExpectations());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    /** Requests that start with an AT command: init runs before that command too. */
    @Test
    public void adapterRestartWhileIdleIsSeenBeforeAtCommands() {
        ObdClient client = connectedCan(t);
        restartWhileIdle();
        t.expect("ATH1", "OK\r\r>").expect("03", "7E8 02 43 00\r\r>").expect("ATH0", "OK\r\r>");
        assertTrue(client.readDtcs(Dtc.Kind.STORED, true).isOk());
        restartWhileIdle();
        t.expect("ATRV", "12.6V\r\r>");
        assertEquals("12.6V", client.raw("ATRV", 1_000).firstLine());
        restartWhileIdle();
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        restartWhileIdle();
        assertEquals(ObdError.ADAPTER_RESET, client.selectAllEcus().error());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
        assertEquals(0, t.remainingExpectations());
    }

    private void restartWhileIdle() {
        t.unsolicited("\r\rELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
    }

    /** The banner comes after ATH1: the request would be answered without headers, so it is not sent. */
    @Test
    public void adapterRestartAfterHeadersOnFailsTheRequest() {
        ObdClient client = connectedCan(t);
        t.expect("ATH1", "OK\r\r>\r\rELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        t.expect("ATH0", "OK\r\r>");
        assertEquals(ObdError.ADAPTER_RESET, client.readDtcs(Dtc.Kind.STORED, true).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    @Test
    public void adapterRestartWhileIdleWithASilentVehicle() {
        ObdClient client = connectedCan(t);
        t.unsolicited("ELM327 v1.5\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        t.expect("0100", "UNABLE TO CONNECT\r\r>");
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());
        assertEquals("no second search for the same request", 0, t.remainingExpectations());
    }

    @Test
    public void selectOneEcuAndBack() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>")
                .expect("ATCRA", "OK\r\r>").expect("ATSH7DF", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        assertEquals(LinkState.ECU_SELECTED, client.state());
        assertEquals(0x7E8, client.selectedEcu());
        assertTrue(client.selectAllEcus().isOk());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
    }

    @Test
    public void selectEcuWorksOnAnAdapterWithoutTheReplyFilter() { // spec 4.5: ATCRA is optional
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "?\r\r>");
        ObdResult<Integer> one = client.selectEcu(0x7E8);
        assertTrue("select failed: " + one.error(), one.isOk());
        assertEquals(LinkState.ECU_SELECTED, client.state());
        assertEquals(0x7E8, client.selectedEcu());

        t.expect("ATCRA", "?\r\r>").expect("ATSH7DF", "OK\r\r>");
        ObdResult<Integer> all = client.selectAllEcus();
        assertTrue("select all failed: " + all.error(), all.isOk());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());

        // both "?" answers are remembered: only the headers are sent from now on
        t.expect("ATSH7E0", "OK\r\r>").expect("ATSH7DF", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        assertTrue(client.selectAllEcus().isOk());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void selectEcuWorksWithTheReplyFilterDisabledInSettings() {
        ObdClient client = connectedCan(t, LinkOptions.builder().disableCommand("ATCRA"));
        t.expect("ATSH7E0", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        assertEquals(LinkState.ECU_SELECTED, client.state());
        t.expect("ATSH7DF", "OK\r\r>");
        assertTrue(client.selectAllEcus().isOk());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void selectEcuGoesBackToAllEcusWhenTheReplyFilterGetsNoAnswer() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", Reply.silence())
                .expect("ATCRA", "OK\r\r>").expect("ATSH7DF", "OK\r\r>");
        assertEquals(ObdError.TIMEOUT, client.selectEcu(0x7E8).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
    }

    @Test
    public void selectEcuGoesBackToAllEcusWhenTheNewReplyFilterIsRejected() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        // the filter still lets only 7E8 through: 7E9 cannot be selected without its own
        t.expect("ATSH7E1", "OK\r\r>").expect("ATCRA7E9", "?\r\r>")
                .expect("ATCRA", "OK\r\r>").expect("ATSH7DF", "OK\r\r>");
        assertEquals(ObdError.UNSUPPORTED_COMMAND, client.selectEcu(0x7E9).error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
    }

    @Test
    public void selectAllEcusChangesNothingWhenTheReplyFilterCannotBeCleared() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        // the header is not touched: still one ECU, as reported
        t.expect("ATCRA", "?\r\r>").expect("ATAR", "?\r\r>");
        assertEquals(ObdError.UNSUPPORTED_COMMAND, client.selectAllEcus().error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.ECU_SELECTED, client.state());
        assertEquals(0x7E8, client.selectedEcu());
    }

    /** Spec 4.5: an ELM327 v1.3a has ATCRA with an address only; ATAR clears that filter. */
    @Test
    public void selectAllEcusClearsTheReplyFilterWithAtarWhenAtcraNeedsAnAddress() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        t.expect("ATCRA", "?\r\r>").expect("ATAR", "OK\r\r>").expect("ATSH7DF", "OK\r\r>");
        ObdResult<Integer> all = client.selectAllEcus();
        assertTrue("select all failed: " + all.error(), all.isOk());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
        assertEquals(0, t.remainingExpectations());

        // no filter is left, so nothing has to be cleared
        t.expect("ATSH7DF", "OK\r\r>");
        assertTrue(client.selectAllEcus().isOk());
        assertEquals(0, t.remainingExpectations());

        // the "?" is remembered: the next filter is cleared with ATAR at once
        t.expect("ATSH7E1", "OK\r\r>").expect("ATCRA7E9", "OK\r\r>")
                .expect("ATAR", "OK\r\r>").expect("ATSH7DF", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E9).isOk());
        assertTrue(client.selectAllEcus().isOk());
        assertEquals(0, t.remainingExpectations());
    }

    @Test
    public void selectAllEcusKeepsTheEcuWhenAtarGetsNoAnswer() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        t.expect("ATCRA", "?\r\r>").expect("ATAR", Reply.silence());
        assertEquals(ObdError.TIMEOUT, client.selectAllEcus().error());
        assertEquals(0, t.remainingExpectations());
        assertEquals(LinkState.ECU_SELECTED, client.state());
        assertEquals(0x7E8, client.selectedEcu());
    }

    @Test
    public void adapterResetForgetsTheSetReplyFilter() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        t.expect("010C", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        client.readCurrent(0x0C);
        t.expect("ATCRA", "?\r\r>").expect("ATSH7DF", "OK\r\r>"); // the reset cleared the filter
        assertTrue(client.selectAllEcus().isOk());
        assertEquals(0, t.remainingExpectations());
    }

    /** Spec 4.5: the reset puts the adapter back on functional addressing, so no ECU is selected. */
    @Test
    public void adapterResetForgetsTheSelectedEcu() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        final List<String> seen = new ArrayList<>();
        client.addListener(new LinkListener() {
            @Override
            public void onStateChanged(LinkState previous, LinkState current) {
                seen.add(current + " " + (client.selectedEcu() == EcuMessage.UNKNOWN_ECU ? "all" : "one"));
            }

            @Override
            public void onInitStep(int step, String command, String outcome) {
            }
        });
        t.expect("010C", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals("nothing is sent to select the ECU again", 0, t.remainingExpectations());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(Arrays.asList("ADAPTER_INIT all", "ADAPTER_READY all", "SEARCHING all", "VEHICLE_CONNECTED all"),
                seen);

        // The caller selects again; with no filter left in the adapter, "?" to ATCRA is no failure.
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "?\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        assertEquals(0x7E8, client.selectedEcu());
        assertEquals(LinkState.ECU_SELECTED, client.state());
    }

    @Test
    public void resetOnErrorCountForgetsTheSelectedEcu() {
        ObdClient client = connectedCan(t, LinkOptions.builder().resetOnErrorCount(2));
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        t.expect("010C", "7F 01 22\r\r>").expect("010C", "7F 01 22\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        expectCanVehicleAgain(t);
        client.readCurrent(0x0C);
        assertEquals(0x7E8, client.selectedEcu());
        client.readCurrent(0x0C);
        assertEquals(0, t.remainingExpectations());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
        assertEquals(LinkState.VEHICLE_CONNECTED, client.state());
    }

    /** The vehicle is silent when init runs again; its first answer later is to a request to all ECUs. */
    @Test
    public void silentVehicleAfterAnAdapterResetComesBackWithNoEcuSelected() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        t.expect("010C", "LV RESET\r\r>");
        expectAdapterInit(t, "ATAT1", "AT@1", null);
        t.expect("0100", "NO DATA\r\r>");
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals(LinkState.NO_VEHICLE_DATA, client.state());

        t.expect("010C", "41 0C 1A F8\r\r>");
        assertTrue(client.readCurrent(0x0C).isOk());
        assertEquals("the answer came to a request sent to all ECUs", LinkState.VEHICLE_CONNECTED, client.state());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
        assertEquals(0, t.remainingExpectations());
    }

    /** The same when the adapter does not come back from the reset: the selection does not outlive it. */
    @Test
    public void adapterSilentAfterAResetHasNoEcuSelected() {
        ObdClient client = connectedCan(t);
        t.expect("ATSH7E0", "OK\r\r>").expect("ATCRA7E8", "OK\r\r>");
        assertTrue(client.selectEcu(0x7E8).isOk());
        t.expect("010C", "LV RESET\r\r>").expect("ATZ", Reply.silence()).expect("ATWS", Reply.silence());
        assertEquals(ObdError.ADAPTER_RESET, client.readCurrent(0x0C).error());
        assertEquals(LinkState.DISCONNECTED, client.state());
        assertEquals(EcuMessage.UNKNOWN_ECU, client.selectedEcu());
    }

    @Test
    public void customValuesAreNeverSent() {
        ObdClient client = connectedCan(t);
        try {
            client.readCurrent(0xF101);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals(0, t.remainingExpectations());
        }
    }

    @Test
    public void rawReplyKeepsHeaders() {
        ObdClient client = connectedCan(t);
        t.expect("ATH1", "OK\r\r>").expect("0100", "7E8 06 41 00 BE 3E B8 11\r\r>");
        client.raw("ATH1", 1_000);
        ElmReply r = client.raw("0100", 1_200);
        assertEquals("7E8 06 41 00 BE 3E B8 11", r.firstLine());
    }
}
