package com.obddroid.link.transport;

import com.obddroid.link.Clock;

import java.io.IOException;
import java.io.InterruptedIOException;

/**
 * Finds the line speed of a serial adapter (spec 3.3): the ELM327 default 38400 8-N-1 first,
 * then 9600 and 115200. A speed is right when a bare carriage return draws the {@code >}
 * prompt and everything before it is plain text. At a wrong speed the adapter's answer
 * arrives as noise, which this check rejects.
 */
public final class BaudProbe {

    /** The speeds tried, in order [ELM327 default first]. */
    public static final int[] RATES = {38400, 9600, 115200};
    /** How long to wait for the prompt at each speed. */
    public static final long PROMPT_TIMEOUT_MILLIS = 1_000L;

    /** Changes the line speed of a serial port. */
    public interface Control {
        void setBaudRate(int rate) throws IOException;
    }

    private BaudProbe() {
    }

    /**
     * Tries each speed of {@link #RATES} in turn and leaves the port at the first that answers.
     *
     * @return the speed found, or -1 if none answered (the port is left at the last speed tried)
     * @throws IOException if the transport failed (link lost) or the thread was interrupted
     */
    public static int find(Transport transport, Control control, Clock clock) throws IOException {
        for (int rate : RATES) {
            control.setBaudRate(rate);
            if (answersPrompt(transport, clock, PROMPT_TIMEOUT_MILLIS)) {
                return rate;
            }
        }
        return -1;
    }

    /** Sends a carriage return and waits for a clean {@code >} prompt. */
    static boolean answersPrompt(Transport transport, Clock clock, long timeoutMillis) throws IOException {
        byte[] buf = new byte[256];
        while (transport.read(buf, 0) > 0) {
            // discard stale bytes
        }
        transport.write(new byte[] {'\r'});
        StringBuilder seen = new StringBuilder();
        long deadline = clock.nowMillis() + timeoutMillis;
        while (true) {
            long left = deadline - clock.nowMillis();
            if (left <= 0) {
                return false;
            }
            int n = transport.read(buf, left);
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("interrupted while probing the line speed");
            }
            if (n < 0) {
                throw new IOException("end of stream while probing the line speed");
            }
            for (int i = 0; i < n; i++) {
                int b = buf[i] & 0xFF;
                if (b == '>') {
                    return isPlainText(seen);
                }
                seen.append((char) b);
            }
            if (seen.length() > 512) {
                return false;
            }
        }
    }

    private static boolean isPlainText(CharSequence s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = c == '\r' || c == '\n' || c == '\t' || (c >= 0x20 && c < 0x7F);
            if (!ok) {
                return false;
            }
        }
        return true;
    }
}
