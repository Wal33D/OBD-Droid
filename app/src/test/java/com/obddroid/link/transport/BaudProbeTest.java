package com.obddroid.link.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.VirtualClock;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Line speed search for USB serial adapters (spec 3.3): 38400, then 9600 and 115200. */
public class BaudProbeTest {

    /**
     * A serial line with an adapter at {@code adapterRate}. At the right speed a carriage return
     * draws the prompt; at a wrong one the answer arrives as noise (or not at all).
     */
    private static final class FakeLine implements Transport, BaudProbe.Control {
        final VirtualClock clock = new VirtualClock();
        final int adapterRate;
        final String noise;
        final List<Integer> rates = new ArrayList<>();
        int rate;
        byte[] pending = new byte[0];

        FakeLine(int adapterRate, String noise) {
            this.adapterRate = adapterRate;
            this.noise = noise;
        }

        @Override
        public void setBaudRate(int r) {
            rates.add(r);
            rate = r;
        }

        @Override
        public void write(byte[] data) {
            String answer = rate == adapterRate ? "\r>" : noise;
            pending = answer.getBytes(StandardCharsets.ISO_8859_1);
        }

        @Override
        public int read(byte[] buffer, long timeoutMillis) {
            if (pending.length == 0) {
                clock.advance(timeoutMillis);
                return 0;
            }
            int n = pending.length;
            System.arraycopy(pending, 0, buffer, 0, n);
            pending = new byte[0];
            return n;
        }

        @Override
        public void close() {
        }
    }

    @Test
    public void defaultSpeedFirst() throws IOException {
        FakeLine line = new FakeLine(38400, "");
        assertEquals(38400, BaudProbe.find(line, line, line.clock));
        assertEquals(java.util.Collections.singletonList(38400), line.rates);
    }

    @Test
    public void thenTheOtherSpeedsInOrder() throws IOException {
        FakeLine line = new FakeLine(115200, "");
        assertEquals(115200, BaudProbe.find(line, line, line.clock));
        assertEquals(java.util.Arrays.asList(38400, 9600, 115200), line.rates);
    }

    @Test
    public void noiseContainingAPromptByteIsNotAnAnswer() throws IOException {
        FakeLine line = new FakeLine(9600, "\u00F8\u0086>");
        assertEquals(9600, BaudProbe.find(line, line, line.clock));
        assertEquals(java.util.Arrays.asList(38400, 9600), line.rates);
    }

    @Test
    public void anInterruptEndsTheProbe() {
        FakeLine line = new FakeLine(57600, "");
        Thread.currentThread().interrupt();
        try {
            BaudProbe.find(line, line, line.clock);
            fail("probed on after an interrupt");
        } catch (IOException expected) {
            assertEquals(1, line.rates.size());
        } finally {
            assertTrue("the interrupt stays set for the caller", Thread.interrupted());
        }
    }

    @Test
    public void nobodyAnswers() throws IOException {
        FakeLine line = new FakeLine(57600, "");
        assertEquals(-1, BaudProbe.find(line, line, line.clock));
        assertEquals(3, line.rates.size());
        assertEquals(3 * BaudProbe.PROMPT_TIMEOUT_MILLIS, line.clock.nowMillis());
    }

    @Test
    public void staleBytesAreDiscardedBeforeProbing() throws IOException {
        FakeLine line = new FakeLine(38400, "\u00F8\u0086");
        line.setBaudRate(9600);
        line.write(new byte[0]); // noise waiting from an earlier speed
        line.setBaudRate(38400);
        assertTrue(BaudProbe.answersPrompt(line, line.clock, 100));
        line.setBaudRate(9600);
        assertFalse(BaudProbe.answersPrompt(line, line.clock, 100));
    }
}
