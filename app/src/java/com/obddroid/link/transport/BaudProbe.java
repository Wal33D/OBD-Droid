package com.obddroid.link.transport;

import com.obddroid.link.Clock;

import java.io.IOException;
import java.io.InterruptedIOException;

/**
 * Finds the line speed of a serial adapter (spec 3.3): the ELM327 default 38400 8-N-1 first,
 * then 9600 and 115200. A speed is right when a bare carriage return draws the {@code >}
 * prompt and everything before it is plain text. At a wrong speed the adapter's answer
 * arrives as noise, which this check rejects.
 *
 * <p>A speed the user chose (the adapter picker's "Serial speed") is tried before those three:
 * an adapter set to another speed, 500000 for example, answers at no other.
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
        return find(transport, control, clock, 0);
    }

    /**
     * As {@link #find(Transport, Control, Clock)}, trying the user's speed before the others.
     * A chosen speed the port refuses (an {@link IllegalArgumentException} or
     * {@link UnsupportedOperationException} from {@code control}) is skipped, so a wrong choice
     * still ends in the usual search.
     *
     * @param preferred the speed the user chose; 0 or less for none
     */
    public static int find(Transport transport, Control control, Clock clock, int preferred) throws IOException {
        for (int rate : order(preferred)) {
            if (rate == preferred && !isStandard(rate)) {
                try {
                    control.setBaudRate(rate);
                } catch (IllegalArgumentException | UnsupportedOperationException refused) {
                    continue;
                }
            } else {
                control.setBaudRate(rate);
            }
            if (answersPrompt(transport, clock, PROMPT_TIMEOUT_MILLIS)) {
                return rate;
            }
        }
        return -1;
    }

    /** The speeds to try: the user's first when there is one, then {@link #RATES}, each once. */
    static int[] order(int preferred) {
        if (preferred <= 0) {
            return RATES.clone();
        }
        int[] out = new int[RATES.length + (isStandard(preferred) ? 0 : 1)];
        int n = 0;
        out[n++] = preferred;
        for (int rate : RATES) {
            if (rate != preferred) {
                out[n++] = rate;
            }
        }
        return out;
    }

    private static boolean isStandard(int rate) {
        for (int r : RATES) {
            if (r == rate) {
                return true;
            }
        }
        return false;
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
