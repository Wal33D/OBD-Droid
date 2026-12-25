package com.obddroid.link;

import static com.obddroid.link.TestSupport.assertNumber;
import static com.obddroid.link.TestSupport.lines;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.ElmReply;
import com.obddroid.link.elm.ElmSession;
import com.obddroid.link.elm.ElmStatus;
import com.obddroid.link.elm.FrameAssembler;
import com.obddroid.link.elm.RawLineListener;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.transport.ScriptedTransport.Reply;
import com.obddroid.link.transport.Transport;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Layer L2: adapter text in and out (ELM-*, Q-02 to Q-08, Q-15, NRC-01 of
 * docs/protocol-spec.md), and the header and multi-frame rules of spec 4.5 and 4.6.
 */
public class ElmSessionTest {

    private static final long TIMEOUT = 1_200;
    private final ScriptedTransport t = TestSupport.transport();
    private final ElmSession session = new ElmSession(t, t.clock(), LinkLogger.NONE);
    private final PidDecoder decoder = new PidDecoder(TestSupport.table());

    private ElmReply run(String command, String reply) {
        t.expect(command, reply);
        return session.execute(command, TIMEOUT);
    }

    private DecodedValue firstValue(ElmReply reply) {
        assertEquals(reply.toString(), ElmStatus.OK, reply.status());
        List<EcuMessage> messages = FrameAssembler.assemble(reply.lines(), session.headersOn(), session.protocol());
        PidDecoder.Result r = decoder.decodeService01(messages.get(0));
        assertFalse(r.malformedReason(), r.isMalformed());
        return r.values().get(0);
    }

    @Test
    public void elm01_resetBanner() {
        ElmReply r = run("ATZ", "\r\rELM327 v1.5\r\r>");
        assertEquals(ElmStatus.OK, r.status());
        assertEquals(lines("ELM327 v1.5"), r.lines());
    }

    @Test
    public void elm02_echoOfAte0Dropped() {
        assertEquals(lines("OK"), run("ATE0", "ATE0\rOK\r\r>").lines());
    }

    @Test
    public void elm03_protocolAuto() {
        ElmReply r = run("ATSP0", "OK\r\r>");
        assertTrue(r.isOk());
        assertEquals(lines("OK"), r.lines());
    }

    @Test
    public void elm04_describeProtocolNumberAuto() {
        ElmProtocol.Detected d = ElmProtocol.parseDpn(run("ATDPN", "A6\r\r>").firstLine());
        assertEquals(ElmProtocol.ISO_15765_4_CAN_11_500, d.protocol);
        assertTrue(d.automatic);
        assertTrue(d.protocol.isCan());
    }

    @Test
    public void elm05_describeProtocolNumberFixed() {
        ElmProtocol.Detected d = ElmProtocol.parseDpn(run("ATDPN", "3\r\r>").firstLine());
        assertEquals(ElmProtocol.ISO_9141_2, d.protocol);
        assertFalse(d.automatic);
        assertTrue(d.protocol.isKLine());
    }

    @Test
    public void elm06_describeProtocolName() {
        assertEquals("AUTO, ISO 15765-4 (CAN 11/500)", run("ATDP", "AUTO, ISO 15765-4 (CAN 11/500)\r\r>").firstLine());
    }

    @Test
    public void elm07_voltage() {
        assertEquals(12.6, AdapterInfo.parseVoltage(run("ATRV", "12.6V\r\r>").firstLine()), 0.001);
        assertNull(AdapterInfo.parseVoltage("?"));
    }

    @Test
    public void elm08_searchingDroppedAndWaitExtended() {
        t.expect("0100", Reply.text("SEARCHING...\r").then(5_000, "41 00 BE 3E B8 11\r\r>"));
        ElmReply r = session.execute("0100", TIMEOUT);
        assertEquals(ElmStatus.OK, r.status());
        assertEquals(lines("41 00 BE 3E B8 11"), r.lines());
        assertEquals(17, firstValue(r).supportedPids().length);
    }

    @Test
    public void elm09_unableToConnect() {
        assertEquals(ElmStatus.UNABLE_TO_CONNECT, run("0100", "SEARCHING...\rUNABLE TO CONNECT\r\r>").status());
    }

    @Test
    public void elm10_noData() {
        assertEquals(ElmStatus.NO_DATA, run("010C", "NO DATA\r\r>").status());
    }

    @Test
    public void elm11_canError() {
        assertEquals(ElmStatus.CAN_ERROR, run("010C", "CAN ERROR\r\r>").status());
    }

    @Test
    public void elm12_busInitError() {
        assertEquals(ElmStatus.BUS_INIT_ERROR, run("0100", "BUS INIT: ...ERROR\r\r>").status());
    }

    @Test
    public void elm13_unknownCommand() {
        assertEquals(ElmStatus.UNKNOWN_COMMAND, run("ATXYZ", "?\r\r>").status());
    }

    @Test
    public void elm14_stopped() {
        assertEquals(ElmStatus.STOPPED, run("0100", "STOPPED\r\r>").status());
    }

    @Test
    public void elm15_bufferFull() {
        assertEquals(ElmStatus.BUFFER_FULL, run("0100", "BUFFER FULL\r\r>").status());
    }

    @Test
    public void otherStatusWords() {
        assertEquals(ElmStatus.BUS_ERROR, run("0100", "BUS ERROR\r\r>").status());
        assertEquals(ElmStatus.BUS_ERROR, run("0100", "FB ERROR\r\r>").status());
        assertEquals(ElmStatus.BUS_ERROR, run("0100", "41 00 BE <DATA ERROR\r\r>").status());
        assertEquals(ElmStatus.BUS_ERROR, run("0100", "ERR94\r\r>").status());
        assertEquals(ElmStatus.ADAPTER_RESET, run("0100", "LV RESET\r\r>").status());
        assertEquals(ElmStatus.ADAPTER_RESET, run("0100", "ACT ALERT\r\r>").status());
    }

    @Test
    public void elm16_twoEcusWithHeaders() {
        assertTrue(run("ATH1", "OK\r\r>").isOk());
        assertTrue(session.headersOn());
        session.setProtocol(ElmProtocol.ISO_15765_4_CAN_11_500);
        ElmReply r = run("0100", "7E8 06 41 00 BE 3E B8 11\r7E9 06 41 00 18 00 00 00\r\r>");
        List<EcuMessage> m = FrameAssembler.assemble(r.lines(), true, session.protocol());
        assertEquals(2, m.size());
        assertEquals(0x7E8, m.get(0).ecu());
        assertEquals(17, decoder.decodeService01(m.get(0)).values().get(0).supportedPids().length);
        assertEquals(0x7E9, m.get(1).ecu());
        assertArrayEquals(new int[] {0x04, 0x05}, decoder.decodeService01(m.get(1)).values().get(0).supportedPids());
        assertTrue(run("ATH0", "OK\r\r>").isOk());
        assertFalse(session.headersOn());
    }

    @Test
    public void elm17_29bitHeader() {
        List<EcuMessage> m = FrameAssembler.assemble(lines("18 DA F1 10 06 41 00 BE 3E B8 11"), true,
                ElmProtocol.ISO_15765_4_CAN_29_500);
        assertEquals(1, m.size());
        assertEquals(0x10, m.get(0).ecu());
        assertEquals(17, decoder.decodeService01(m.get(0)).values().get(0).supportedPids().length);
        // protocol not yet known: the header form is recognised
        assertEquals(0x10, FrameAssembler.assemble(lines("18 DA F1 10 06 41 00 BE 3E B8 11"), true, null).get(0).ecu());
    }

    @Test
    public void elm18_spacesOff() {
        assertNumber("1726.00", firstValue(run("010C", "410C1AF8\r\r>")));
    }

    @Test
    public void elm19_setTimeout() {
        assertTrue(run("ATST19", "OK\r\r>").isOk());
        assertEquals(100, 0x19 * 4); // ATST units are 4 ms
    }

    @Test
    public void elm20_kLineHeaderAndChecksum() {
        List<EcuMessage> m = FrameAssembler.assemble(lines("48 6B 10 41 0C 1A F8 22"), true, ElmProtocol.ISO_9141_2);
        assertEquals(0x10, m.get(0).ecu());
        assertNumber("1726.00", decoder.decodeService01(m.get(0)).values().get(0));
        EcuMessage bad = FrameAssembler.assemble(lines("48 6B 10 41 0C 1A F8 23"), true, ElmProtocol.ISO_9141_2).get(0);
        assertTrue(bad.isMalformed());
        assertEquals(0x10, bad.ecu());
    }

    @Test
    public void q02_echoAfterAte0Dropped() {
        assertNumber("1726.00", firstValue(run("010C", "010C\r41 0C 1A F8\r\r>")));
    }

    @Test
    public void q03_lineEnds() {
        assertNumber("83", firstValue(run("0105", "41 05 7B\r\n\r\n>")));
        assertNumber("83", firstValue(run("0105", "\n41 05 7B\n\n>")));
    }

    @Test
    public void q04_nulAndControlBytesDropped() {
        t.expect("0105", Reply.bytes(new byte[] {0x00, 0x00, 0x34, 0x31, 0x20, 0x30, 0x35, 0x20, 0x37, 0x42, 0x0D, 0x3E}));
        assertNumber("83", firstValue(session.execute("0105", TIMEOUT)));
    }

    @Test
    public void q05_unsolicitedBytesDiscarded() {
        final List<String> unsolicited = new ArrayList<>();
        session.addRawListener(new RawLineListener() {
            @Override
            public void onLine(String command, String line) {
                if (command == null) {
                    unsolicited.add(line);
                }
            }
        });
        t.expect("010C", "41 0C 1A F8\r\r>41 0C 00 00\r");
        assertNumber("1726.00", firstValue(session.execute("010C", TIMEOUT)));
        t.unsolicited("41 0C 00 00\r");
        assertNumber("83", firstValue(run("0105", "41 05 7B\r\r>")));
        assertEquals(lines("41 0C 00 00", "41 0C 00 00"), unsolicited);
    }

    /** The exception to Q-05 (spec section 9): a start banner with no command outstanding. */
    @Test
    public void q05_startBannerBetweenRequestsIsARestart() {
        run("0105", "41 05 7B\r\r>");
        assertFalse(session.restartSeen());
        t.unsolicited("\r\rELM327 v1.5\r\r>");
        assertTrue(session.restartSeen());
        assertTrue("until it is dealt with", session.restartSeen());
        session.forgetRestart();
        assertFalse(session.restartSeen());
        assertNumber("83", firstValue(run("0105", "41 05 7B\r\r>")));
    }

    @Test
    public void startBannerRightAfterThePromptIsARestart() {
        run("0105", "41 05 7B\r\r>\r\rELM327 v2.1\r\r>");
        assertTrue(session.restartSeen());
    }

    @Test
    public void startBannerInSmallPiecesIsARestart() { // Q-15
        for (int chunk : new int[] {1, 3}) {
            ScriptedTransport chunked = TestSupport.transport().chunkSize(chunk);
            ElmSession s = new ElmSession(chunked, chunked.clock(), LinkLogger.NONE);
            chunked.unsolicited("\r\rELM327 v1.5\r\r>");
            assertTrue("chunk size " + chunk, s.restartSeen());
        }
    }

    /** Spec section 9: the supply dipped while nothing was asked. */
    @Test
    public void q05_unsolicitedLvResetIsARestart() {
        for (String text : new String[] {"LV RESET\r\r>", "\rlvreset\r"}) {
            t.unsolicited(text);
            assertTrue(text, session.restartSeen());
            session.forgetRestart();
            assertFalse(text, session.restartSeen());
        }
    }

    /** Spec section 9: the adapter restarts instead of answering, or half-way through the answer. */
    @Test
    public void startBannerInAReplyIsAnAdapterReset() {
        for (String reply : new String[] {"\r\rELM327 v1.5\r\r>", "41 0C 1A F8\r\rELM327 v2.1\r\r>",
                "STOPPED\r\rELM327 v1.5\r\r>", "NO DATA\rLV RESET\r\r>"}) {
            assertEquals(reply, ElmStatus.ADAPTER_RESET, run("010C", reply).status());
            assertTrue(reply, session.restartSeen());
            session.forgetRestart();
        }
        assertEquals(ElmStatus.ADAPTER_RESET, run("ATRV", "ELM327 v1.5\r\r>").status());
    }

    @Test
    public void startBannerThatWasAskedForIsNoReset() {
        for (String command : new String[] {"ATZ", "ATWS", "AT I", "ati"}) {
            ElmReply r = run(command, "ELM327 v1.5\r\r>");
            assertEquals(command, ElmStatus.OK, r.status());
            assertEquals(command, "ELM327 v1.5", r.firstLine());
            assertFalse(command, session.restartSeen());
        }
    }

    /** Q-16: during the initialisation the banner belongs to the reset or to the connect. */
    @Test
    public void startBannerInAReplyDuringInitIsNoReset() {
        session.expectBanner();
        assertEquals(ElmStatus.OK, run("ATE0", "ELM327 v1.5\r\r>").status());
        session.forgetRestart();
        assertFalse(session.restartSeen());
        assertEquals(ElmStatus.ADAPTER_RESET, run("0105", "ELM327 v1.5\r\r>").status());
    }

    /** The banner arrives in the reply, its prompt does not. */
    @Test
    public void startBannerWithoutAPromptIsRememberedAfterTheTimeout() {
        assertEquals(ElmStatus.TIMEOUT, run("010C", "\r\rELM327 v1.5\r").status());
        assertTrue(session.restartSeen());
    }

    @Test
    public void otherUnsolicitedLinesAreNoRestart() {
        for (String text : new String[] {"41 0C 00 00\r", "OK\r\r>", "ELM327\r\r>", "ELM\r", "12.6V\r\r>",
                "OBDII v1.5\r\r>", "MY ELM327 v1.5\r\r>", "NO DATA\r\r>", "ACT ALERT\r\r>",
                "LP ALERT\r\r>", "\u00FE\u0000\r"}) {
            t.unsolicited(text);
            assertFalse(text, session.restartSeen());
        }
    }

    /** A late reply to a command that asks for the version line is no restart; to any other it is. */
    @Test
    public void lateAnswerWithTheVersionLineIsNoRestart() {
        for (String command : new String[] {"ATZ", "ATWS", "AT I"}) {
            t.expect(command, Reply.silence());
            assertEquals(ElmStatus.TIMEOUT, session.execute(command, TIMEOUT).status());
            t.unsolicited("ELM327 v1.5\r\r>");
            assertFalse(command, session.restartSeen());
        }
        t.unsolicited("ELM327 v1.5\r\r>");
        assertTrue("the late answer had its prompt: this one is a restart", session.restartSeen());
        session.forgetRestart();

        t.expect("010C", Reply.silence());
        assertEquals(ElmStatus.TIMEOUT, session.execute("010C", TIMEOUT).status());
        t.unsolicited("ELM327 v1.5\r\r>");
        assertTrue(session.restartSeen());
    }

    /** The unfinished late reply to a custom command stays out of the raw listeners. */
    @Test
    public void lateReplyToAQuietCommandStaysQuiet() {
        final boolean[] cancel = {true};
        ElmSession s = new ElmSession(new Transport() {
            @Override
            public void write(byte[] data) throws IOException {
                t.write(data);
            }

            @Override
            public int read(byte[] buffer, long timeoutMillis) throws IOException {
                if (cancel[0] && timeoutMillis > 0) {
                    cancel[0] = false;
                    Thread.currentThread().interrupt();
                    return 0;
                }
                return t.read(buffer, timeoutMillis);
            }

            @Override
            public void close() {
                t.close();
            }
        }, t.clock(), LinkLogger.NONE);
        final List<String> seen = new ArrayList<>();
        s.addRawListener((command, line) -> seen.add(line));
        t.expect("ATSTFF", Reply.silence().then(TIMEOUT - 10, "SECRET"));
        ElmReply cut = s.execute("ATSTFF", TIMEOUT, true);
        assertTrue(Thread.interrupted());
        assertEquals(ElmStatus.CANCELLED, cut.status());
        t.expect("0105", "41 05 7B\r\r>");
        assertNumber("83", firstValue(s.execute("0105", TIMEOUT)));
        assertEquals(lines("41 05 7B"), seen);
    }

    @Test
    public void q06_statusWordSpacingAndCase() {
        assertEquals(ElmStatus.NO_DATA, run("010C", "NODATA\r\r>").status());
        assertEquals(ElmStatus.NO_DATA, run("010C", "No Data\r\r>").status());
    }

    @Test
    public void q07_busInitOkIsInformational() {
        ElmReply r = run("0100", "BUS INIT: ...OK\r41 00 BE 3E B8 11\r\r>");
        assertEquals(lines("41 00 BE 3E B8 11"), r.lines());
        assertEquals(17, firstValue(r).supportedPids().length);
    }

    @Test
    public void q08_garbageBeforeBanner() {
        ElmReply r = run("ATZ", "\u00FE\u00FE\r\rELM327 v1.5\r\r>");
        assertEquals(lines("ELM327 v1.5"), r.lines());
    }

    @Test
    public void q15_splitReadsAnyChunkSize() {
        for (int chunk : new int[] {1, 3, 20}) {
            ScriptedTransport chunked = TestSupport.transport().chunkSize(chunk);
            ElmSession s = new ElmSession(chunked, chunked.clock(), LinkLogger.NONE);
            chunked.expect("0100", "SEARCHING...\r41 00 BE 3E B8 11\r\r>");
            ElmReply r = s.execute("0100", TIMEOUT);
            assertEquals("chunk " + chunk, lines("41 00 BE 3E B8 11"), r.lines());
        }
    }

    @Test
    public void nrc01_responsePendingExtendsTheWait() {
        t.expect("010C", Reply.text("7F 01 78\r").then(1_000, "7F 01 78\r").then(1_000, "41 0C 1A F8\r\r>"));
        ElmReply r = session.execute("010C", TIMEOUT);
        assertEquals(2, r.pendingCount());
        assertNumber("1726.00", firstValue(r));
        assertEquals(2_000, r.elapsedMillis());
    }

    @Test
    public void fivePendingRepliesStopExtendingTheWait() {
        Reply reply = Reply.text("7F 01 78\r");
        for (int i = 0; i < 5; i++) {
            reply.then(1_000, "7F 01 78\r");
        }
        reply.then(1_000, "41 0C 1A F8\r\r>");
        t.expect("010C", reply);
        ElmReply r = session.execute("010C", TIMEOUT);
        assertEquals(ElmStatus.TIMEOUT, r.status());
    }

    @Test
    public void pendingWithHeadersOnCan() {
        run("ATH1", "OK\r\r>");
        session.setProtocol(ElmProtocol.ISO_15765_4_CAN_11_500);
        t.expect("010C", Reply.silence().then(400, "7E8 03 7F 01 78\r").then(400, "7E8 04 41 0C 1A F8\r\r>"));
        ElmReply r = session.execute("010C", 500);
        assertEquals(1, r.pendingCount());
        assertEquals(lines("7E8 04 41 0C 1A F8"), r.lines());
    }

    @Test
    public void noPromptIsATimeout() {
        t.expect("010C", Reply.silence());
        long before = t.clock().nowMillis();
        ElmReply r = session.execute("010C", TIMEOUT);
        assertEquals(ElmStatus.TIMEOUT, r.status());
        assertEquals(TIMEOUT, t.clock().nowMillis() - before);
    }

    @Test
    public void endOfStreamIsLinkLost() {
        t.expect("010C", Reply.text("41 0C").thenEndOfStream());
        assertEquals(ElmStatus.LINK_LOST, session.execute("010C", TIMEOUT).status());
        assertTrue(session.isLinkLost());
        assertEquals(ElmStatus.LINK_LOST, session.execute("0105", TIMEOUT).status());
    }

    @Test
    public void drainWaitsForSilence() {
        t.unsolicited("ELM327 v1.5\r\r>");
        assertEquals(14, session.drain(200, 2_000));
        assertEquals(200, t.clock().nowMillis());
    }

    // ---- multi-frame rules, spec 4.6 ----

    @Test
    public void headersOffIndexWrapsAfterF() {
        List<String> l = new ArrayList<>();
        l.add("077");
        for (int i = 0; i < 17; i++) {
            l.add(Integer.toHexString(i & 0xF).toUpperCase() + ": 01 02 03 04 05 06 07");
        }
        List<EcuMessage> m = FrameAssembler.assemble(l, false, ElmProtocol.ISO_15765_4_CAN_11_500);
        assertEquals(1, m.size());
        assertFalse(m.get(0).isMalformed());
        assertEquals(0x77, m.get(0).length());
    }

    @Test
    public void headersOffMissingIndexIsMalformed() {
        List<EcuMessage> m = FrameAssembler.assemble(lines("014", "0: 49 02 01 31 48 47", "2: 4E 31 30 39 31 38 36"),
                false, ElmProtocol.ISO_15765_4_CAN_11_500);
        assertTrue(m.get(0).isMalformed());
    }

    @Test
    public void headersOnMissingFrameOnlyBreaksThatEcu() {
        List<EcuMessage> m = FrameAssembler.assemble(lines(
                "7E8 10 14 49 02 01 31 48 47",
                "7E9 03 7F 09 11",
                "7E8 22 4E 31 30 39 31 38 36"), true, ElmProtocol.ISO_15765_4_CAN_11_500);
        assertEquals(2, m.size());
        assertTrue(m.get(0).isNegativeResponse());
        assertEquals(0x7E9, m.get(0).ecu());
        assertTrue(m.get(1).isMalformed());
        assertEquals(0x7E8, m.get(1).ecu());
    }

    @Test
    public void headersOnDuplicateFrameIsMalformed() {
        List<EcuMessage> m = FrameAssembler.assemble(lines(
                "7E8 10 14 49 02 01 31 48 47",
                "7E8 21 42 48 34 31 4A 58 4D",
                "7E8 21 42 48 34 31 4A 58 4D"), true, ElmProtocol.ISO_15765_4_CAN_11_500);
        assertEquals(1, m.size());
        assertTrue(m.get(0).isMalformed());
    }

    @Test
    public void singleFrameShorterThanItsLengthIsMalformed() {
        assertTrue(FrameAssembler.assemble(lines("7E8 06 41 0C 1A"), true, ElmProtocol.ISO_15765_4_CAN_11_500)
                .get(0).isMalformed());
    }
}
