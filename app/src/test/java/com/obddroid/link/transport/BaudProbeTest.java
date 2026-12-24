package com.obddroid.link.transport;

import static org.junit.Assert.assertArrayEquals;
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

/**
 * Line speed search for USB serial adapters (spec 3.3): 38400, then 9600 and 115200; the speed
 * chosen in the adapter picker before those.
 */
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

        /** A speed this port's bridge cannot run at, or 0. */
        int refusedRate;

        @Override
        public void setBaudRate(int r) {
            rates.add(r);
            if (r == refusedRate) {
                throw new UnsupportedOperationException("Unsupported baud rate: " + r);
            }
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
    public void theChosenSpeedIsTriedFirst() throws IOException {
        // obd-007: an adapter set to 500000 baud answers at none of the three usual speeds.
        FakeLine line = new FakeLine(500000, "\u00F8\u0086");
        assertEquals(500000, BaudProbe.find(line, line, line.clock, 500000));
        assertEquals(java.util.Collections.singletonList(500000), line.rates);
    }

    @Test
    public void afterTheChosenSpeedTheUsualSearchRuns() throws IOException {
        // The choice was wrong: the adapter is at 115200.
        FakeLine line = new FakeLine(115200, "");
        assertEquals(115200, BaudProbe.find(line, line, line.clock, 500000));
        assertEquals(java.util.Arrays.asList(500000, 38400, 9600, 115200), line.rates);
    }

    @Test
    public void aChosenUsualSpeedMovesToTheFrontAndIsTriedOnce() throws IOException {
        FakeLine line = new FakeLine(38400, "");
        assertEquals(38400, BaudProbe.find(line, line, line.clock, 9600));
        assertEquals(java.util.Arrays.asList(9600, 38400), line.rates);

        assertArrayEquals(new int[] {9600, 38400, 115200}, BaudProbe.order(9600));
        assertArrayEquals(new int[] {115200, 38400, 9600}, BaudProbe.order(115200));
        assertArrayEquals(new int[] {38400, 9600, 115200}, BaudProbe.order(38400));
        assertArrayEquals(new int[] {2000000, 38400, 9600, 115200}, BaudProbe.order(2000000));
    }

    @Test
    public void withoutAChoiceOnlyTheUsualSpeedsAreTried() throws IOException {
        assertArrayEquals(BaudProbe.RATES, BaudProbe.order(0));
        assertArrayEquals(BaudProbe.RATES, BaudProbe.order(-1));
        FakeLine line = new FakeLine(57600, "");
        assertEquals(-1, BaudProbe.find(line, line, line.clock, 0));
        assertEquals(java.util.Arrays.asList(38400, 9600, 115200), line.rates);
    }

    @Test
    public void aChosenSpeedThePortRefusesIsSkipped() throws IOException {
        FakeLine line = new FakeLine(9600, "");
        line.refusedRate = 2000000;
        assertEquals(9600, BaudProbe.find(line, line, line.clock, 2000000));
        assertEquals(java.util.Arrays.asList(2000000, 38400, 9600), line.rates);
        // The refused speed cost no waiting: one second at 38400, then the answer at 9600.
        assertEquals(BaudProbe.PROMPT_TIMEOUT_MILLIS, line.clock.nowMillis());
    }

    @Test
    public void nobodyAnswersAtTheChosenSpeedEither() throws IOException {
        FakeLine line = new FakeLine(57600, "");
        assertEquals(-1, BaudProbe.find(line, line, line.clock, 500000));
        assertEquals(4, line.rates.size());
        assertEquals(4 * BaudProbe.PROMPT_TIMEOUT_MILLIS, line.clock.nowMillis());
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
