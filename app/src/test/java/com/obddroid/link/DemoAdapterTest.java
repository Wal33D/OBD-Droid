package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.demo.DemoAdapter;
import com.obddroid.link.demo.DemoVehicle;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The demo adapter's byte stream (spec C17, 3.5): what an ELM327 in front of the demo car prints,
 * checked as raw text. Time is virtual: a waiting reader moves the clock.
 */
public class DemoAdapterTest {

    private final VirtualClock clock = new VirtualClock();
    private final DemoAdapter adapter = new DemoAdapter(new DemoVehicle(clock), clock, (lock, ms) -> clock.advance(ms));

    private String send(String command) throws IOException {
        adapter.write((command + "\r").getBytes(StandardCharsets.ISO_8859_1));
        return readToPrompt();
    }

    private String readToPrompt() throws IOException {
        StringBuilder text = new StringBuilder();
        byte[] buffer = new byte[16];
        while (text.length() == 0 || text.charAt(text.length() - 1) != '>') {
            int n = adapter.read(buffer, 5_000);
            assertTrue("no prompt after: " + text, n > 0);
            text.append(new String(buffer, 0, n, StandardCharsets.ISO_8859_1));
        }
        return text.toString();
    }

    /** ATZ, echo off; ready for requests. */
    private void ready() throws IOException {
        send("ATZ");
        send("ATE0");
    }

    @Test
    public void resetEchoesThenPrintsTheBannerAfterTheResetDelay() throws IOException {
        long before = clock.nowMillis();
        assertEquals("ATZ\r\r\rELM327 v1.5\r\r>", send("ATZ"));
        assertTrue(clock.nowMillis() - before >= 500);
        assertEquals("ATE0\rOK\r\r>", send("ATE0"));
        assertEquals("OK\r\r>", send("ATL0"));
        assertEquals("ELM327 v1.5\r\r>", send("ATI"));
        assertEquals("OBD-Droid demo adapter\r\r>", send("AT@1"));
        assertTrue(send("ATRV").matches("1[0-9]\\.[0-9]V\r\r>"));
    }

    @Test
    public void firstRequestSearchesThenTheProtocolIsCan11Bit500() throws IOException {
        ready();
        assertEquals("AUTO\r\r>", send("ATDP"));
        assertEquals("SEARCHING...\r41 00 BE 3F B8 13 \r\r>", send("0100"));
        assertEquals("A6\r\r>", send("ATDPN"));
        assertEquals("AUTO, ISO 15765-4 (CAN 11/500)\r\r>", send("ATDP"));
        assertEquals("41 0D 00 \r\r>", send("010D"));
    }

    @Test
    public void multiFrameWithHeadersOffShowsByteCountAndIndexedLines() throws IOException {
        ready();
        assertEquals("SEARCHING...\r014\r0: 49 02 01 30 42 44 \r1: 44 52 30 31 44 37 54 \r2: 44 30 30 30 31 31 37 \r\r>",
                send("0902"));
    }

    @Test
    public void headersOnShowCanIdsAndPciBytesForEveryEcu() throws IOException {
        ready();
        send("0100");
        send("ATH1");
        assertEquals("7E8 10 14 49 02 01 30 42 44 \r7E8 21 44 52 30 31 44 37 54 \r7E8 22 44 30 30 30 31 31 37 \r\r>",
                send("0902"));
        assertEquals("7E8 06 41 00 BE 3F B8 13 \r\r>", send("0100"));
        String dtcs = send("03");
        assertEquals("7E8 06 43 02 03 01 04 20 \r7E9 02 43 00 \r\r>", dtcs);
        send("ATH0");
        assertEquals("43 02 03 01 04 20 \r43 00 \r\r>", send("03"));
    }

    @Test
    public void lastConsecutiveFrameIsPaddedAndTheCountSaysWhereToCut() throws IOException {
        ready();
        send("ATH1");
        // Calibration ID: 3 + 16 = 19 bytes, so the second consecutive frame carries 6 and one pad byte.
        assertEquals("SEARCHING...\r7E8 10 13 49 04 01 4F 42 44 \r7E8 21 44 52 4F 49 44 44 45 \r"
                + "7E8 22 4D 4F 45 43 4D 31 00 \r7E9 10 13 49 04 01 4F 42 44 \r7E9 21 44 52 4F 49 44 44 45 \r"
                + "7E9 22 4D 4F 54 43 4D 31 00 \r\r>", send("0904"));
    }

    @Test
    public void spacesOffAndLinefeedsOnChangeTheLayout() throws IOException {
        ready();
        send("ATS0");
        send("ATL1");
        assertEquals("SEARCHING...\r\n410D00\r\n\r\n>", send("010D"));
    }

    @Test
    public void unknownCommandsAndNonHexRequestsGetAQuestionMark() throws IOException {
        ready();
        assertEquals("?\r\r>", send("ATMA"));
        assertEquals("?\r\r>", send("ATCAF0"));
        assertEquals("?\r\r>", send("01ZZ"));
    }

    @Test
    public void physicalAddressingReachesOneEcuOrNone() throws IOException {
        ready();
        send("0100");
        send("ATSH7E1");
        assertEquals("7F 01 11 \r\r>", send("010C")); // the transmission has no Service 01
        assertEquals("017\r0: 49 0A 01 54 43 4D \r1: 00 2D 54 72 61 6E 73 \r2: 6D 69 73 73 69 6F 6E \r"
                + "3: 43 74 6C 00 00 00 00 \r\r>", send("090A"));
        send("ATSH7E5");
        assertEquals("NO DATA\r\r>", send("0100"));
        send("ATSH7DF");
        send("ATCRA7E9");
        assertEquals("43 00 \r\r>", send("03"));
        send("ATCRA");
        assertEquals("43 02 03 01 04 20 \r43 00 \r\r>", send("03"));
    }

    @Test
    public void unsupportedPidOnAFunctionalRequestIsNoData() throws IOException {
        ready();
        send("0100");
        assertEquals("NO DATA\r\r>", send("0108"));
    }

    @Test
    public void wrongFixedProtocolDoesNotReachTheCar() throws IOException {
        ready();
        send("ATSP3");
        assertEquals("UNABLE TO CONNECT\r\r>", send("0100"));
        send("ATSP7");
        assertEquals("CAN ERROR\r\r>", send("0100"));
        send("ATSP6");
        assertEquals("6\r\r>", send("ATDPN"));
        assertEquals("41 0D 00 \r\r>", send("010D")); // fixed protocol 6: no search
    }

    @Test
    public void emptyLineRepeatsTheLastCommand() throws IOException {
        ready();
        send("010D");
        assertEquals("41 0D 00 \r\r>", send(""));
    }

    @Test
    public void commandSentBeforeTheReplyAbortsIt() throws IOException {
        ready();
        adapter.write("0100\r".getBytes(StandardCharsets.ISO_8859_1));
        adapter.write("ATI\r".getBytes(StandardCharsets.ISO_8859_1));
        String text = readToPrompt();
        assertTrue(text, text.endsWith("STOPPED\r\r>"));
        assertEquals("ELM327 v1.5\r\r>", send("ATI"));
    }

    @Test
    public void readWithZeroTimeoutNeverWaits() throws IOException {
        ready();
        long before = clock.nowMillis();
        assertEquals(0, adapter.read(new byte[8], 0));
        assertEquals(before, clock.nowMillis());
    }

    @Test
    public void closedAdapterEndsTheStreamAndRefusesWrites() throws IOException {
        ready();
        adapter.close();
        assertEquals(-1, adapter.read(new byte[8], 100));
        try {
            adapter.write("ATI\r".getBytes(StandardCharsets.ISO_8859_1));
            fail("write after close");
        } catch (IOException expected) {
            // link lost
        }
    }

    @Test
    public void closeWakesAReaderBlockedOnTheSystemClock() throws Exception {
        DemoAdapter real = DemoAdapter.create();
        AtomicInteger result = new AtomicInteger(99);
        Thread reader = new Thread(() -> {
            try {
                result.set(real.read(new byte[8], 30_000));
            } catch (IOException e) {
                result.set(-99);
            }
        });
        reader.start();
        while (reader.getState() != Thread.State.TIMED_WAITING && reader.isAlive()) {
            Thread.yield();
        }
        real.close();
        reader.join(5_000);
        assertFalse("reader still blocked", reader.isAlive());
        assertEquals(-1, result.get());
    }
}
