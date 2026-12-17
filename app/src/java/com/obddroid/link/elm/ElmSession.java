package com.obddroid.link.elm;

import com.obddroid.link.Clock;
import com.obddroid.link.LinkLogger;
import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * Speaks the ELM327 text protocol over a {@link Transport}: sends one command at a time and
 * collects the reply up to the {@code >} prompt (spec 4.1). It knows nothing about OBD
 * services; it only frames text.
 *
 * <p>What it handles:
 * <ul>
 *   <li>replies split over any number of reads (quirk Q-15);</li>
 *   <li>CR, LF and CR CR line ends; empty lines dropped (Q-03);</li>
 *   <li>NUL, other control bytes and non-ASCII bytes dropped before line parsing (Q-04, Q-08);</li>
 *   <li>echo lines equal to the command dropped, even after {@code ATE0} (Q-02, ELM-02);</li>
 *   <li>bytes left over after the prompt, or sent with no command outstanding, discarded as
 *       unsolicited before the next command (Q-05);</li>
 *   <li>{@code SEARCHING...} extends the wait to 15 s (spec 4.2 step 11, section 9);</li>
 *   <li>response-pending lines {@code 7F xx 78} restart the wait; after 5 in a row the wait is
 *       no longer extended (spec 4.4, NRC-01, Q-14);</li>
 *   <li>status words, ignoring spaces and case (Q-06, section 9).</li>
 * </ul>
 * One request is in flight at a time: methods are synchronized.
 */
public final class ElmSession {

    /** The longest the app waits for a prompt while the adapter shows {@code SEARCHING...}. */
    public static final long SEARCH_TIMEOUT_MILLIS = 15_000L;
    /** Response-pending lines that extend the wait (spec 4.4). */
    public static final int MAX_PENDING_EXTENSIONS = 5;

    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final int MAX_DRAIN_READS = 256;
    private static final Pattern PENDING_PLAIN = Pattern.compile("7F[0-9A-F]{2}78");
    private static final Pattern PENDING_CAN_HEADER =
            Pattern.compile("(?:[0-9A-F]{3}|[0-9A-F]{8})037F[0-9A-F]{2}78(?:[0-9A-F]{2})*");
    private static final Pattern PENDING_KLINE_HEADER =
            Pattern.compile("[0-9A-F]{6}7F[0-9A-F]{2}78[0-9A-F]{2}");

    private final Transport transport;
    private final Clock clock;
    private final LinkLogger log;
    private final byte[] buffer = new byte[512];
    private final List<RawLineListener> rawListeners = new CopyOnWriteArrayList<>();

    private byte[] leftover = new byte[0];
    private int leftoverPos;
    private boolean headersOn;
    private ElmProtocol protocol;
    private boolean linkLost;

    public ElmSession(Transport transport, Clock clock, LinkLogger log) {
        this.transport = transport;
        this.clock = clock;
        this.log = log == null ? LinkLogger.NONE : log;
    }

    public Clock clock() {
        return clock;
    }

    public void addRawListener(RawLineListener listener) {
        rawListeners.add(listener);
    }

    public void removeRawListener(RawLineListener listener) {
        rawListeners.remove(listener);
    }

    /** True once the transport has failed; every later command returns LINK_LOST. */
    public synchronized boolean isLinkLost() {
        return linkLost;
    }

    /** Whether the adapter shows headers ({@code ATH1}); tracked from the commands sent. */
    public synchronized boolean headersOn() {
        return headersOn;
    }

    /** The vehicle protocol, if known. Used to recognise headers in replies. */
    public synchronized ElmProtocol protocol() {
        return protocol;
    }

    public synchronized void setProtocol(ElmProtocol protocol) {
        this.protocol = protocol;
    }

    /**
     * Reads and discards input until {@code silenceMillis} pass with no byte, or
     * {@code maxMillis} in all (spec 4.2 step 1).
     *
     * @return bytes discarded, or -1 if the link is lost
     */
    public synchronized int drain(long silenceMillis, long maxMillis) {
        if (linkLost) {
            return -1;
        }
        int discarded = leftover.length - leftoverPos;
        leftover = new byte[0];
        leftoverPos = 0;
        long end = clock.nowMillis() + maxMillis;
        try {
            while (true) {
                long remaining = end - clock.nowMillis();
                if (remaining <= 0) {
                    break;
                }
                int n = transport.read(buffer, Math.min(silenceMillis, remaining));
                if (n < 0) {
                    linkLost = true;
                    return -1;
                }
                if (n == 0) {
                    break;
                }
                discarded += n;
            }
        } catch (IOException e) {
            linkLost = true;
            return -1;
        }
        if (discarded > 0) {
            log.debug("drained " + discarded + " bytes");
        }
        return discarded;
    }

    /**
     * Sends {@code command} followed by a carriage return and waits for the prompt.
     *
     * @param timeoutMillis the app-side wait for the prompt (spec 4.4)
     */
    public synchronized ElmReply execute(String command, long timeoutMillis) {
        return execute(command, timeoutMillis, false);
    }

    /**
     * As {@link #execute(String, long)}; with {@code quiet} the command and its reply are kept
     * out of the debug log and the raw listeners. Used for the user's custom init commands,
     * which may contain keys (spec section 12).
     */
    public synchronized ElmReply execute(String command, long timeoutMillis, boolean quiet) {
        if (linkLost) {
            return new ElmReply(command, ElmStatus.LINK_LOST, new ArrayList<String>(),
                    new ArrayList<String>(), 0, 0);
        }
        if (!discardUnsolicited()) {
            return new ElmReply(command, ElmStatus.LINK_LOST, new ArrayList<String>(),
                    new ArrayList<String>(), 0, 0);
        }
        Collector c = new Collector(command, clock.nowMillis(), timeoutMillis, quiet);
        log.debug(quiet ? "> (custom command, not logged)" : "> " + command);
        try {
            transport.write((command + "\r").getBytes(ASCII));
        } catch (IOException e) {
            linkLost = true;
            return c.finish(ElmStatus.LINK_LOST);
        }
        try {
            while (!c.prompt) {
                if (Thread.currentThread().isInterrupted()) {
                    return c.finish(ElmStatus.CANCELLED);
                }
                long remaining = c.deadline - clock.nowMillis();
                if (remaining <= 0) {
                    return c.finish(ElmStatus.TIMEOUT);
                }
                int n = transport.read(buffer, remaining);
                if (n < 0) {
                    linkLost = true;
                    return c.finish(ElmStatus.LINK_LOST);
                }
                for (int i = 0; i < n; i++) {
                    int b = buffer[i] & 0xFF;
                    if (b == '>') {
                        c.endLine();
                        c.prompt = true;
                        leftover = new byte[n - i - 1];
                        System.arraycopy(buffer, i + 1, leftover, 0, leftover.length);
                        leftoverPos = 0;
                        break;
                    }
                    if (b == '\r' || b == '\n') {
                        c.endLine();
                    } else if (b >= 0x20 && b < 0x7F) {
                        c.text.append((char) b);
                    }
                }
            }
        } catch (IOException e) {
            linkLost = true;
            return c.finish(ElmStatus.LINK_LOST);
        }
        ElmStatus status = c.status;
        if (status == null) {
            status = (c.data.isEmpty() && c.pending > 0) ? ElmStatus.TIMEOUT : ElmStatus.OK;
        }
        if (status == ElmStatus.OK) {
            trackAdapterState(Hex.compact(command));
        }
        return c.finish(status);
    }

    private void trackAdapterState(String command) {
        if (command.equals("ATH1")) {
            headersOn = true;
        } else if (command.equals("ATH0") || command.equals("ATZ") || command.equals("ATD")
                || command.equals("ATWS")) {
            headersOn = false;
        }
    }

    /** Discards bytes left after the last prompt and anything already waiting (Q-05). */
    private boolean discardUnsolicited() {
        int discarded = leftover.length - leftoverPos;
        if (discarded > 0) {
            notifyUnsolicited(new String(leftover, leftoverPos, discarded, ASCII));
        }
        leftover = new byte[0];
        leftoverPos = 0;
        try {
            for (int i = 0; i < MAX_DRAIN_READS; i++) {
                int n = transport.read(buffer, 0);
                if (n < 0) {
                    linkLost = true;
                    return false;
                }
                if (n == 0) {
                    break;
                }
                notifyUnsolicited(new String(buffer, 0, n, ASCII));
            }
        } catch (IOException e) {
            linkLost = true;
            return false;
        }
        return true;
    }

    private void notifyUnsolicited(String text) {
        for (String line : text.split("[\r\n>]")) {
            String t = clean(line);
            if (!t.isEmpty()) {
                log.debug("unsolicited, discarded: " + t);
                for (RawLineListener l : rawListeners) {
                    l.onLine(null, t);
                }
            }
        }
    }

    private static String clean(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0x20 && ch < 0x7F) {
                sb.append(ch);
            }
        }
        return sb.toString().trim();
    }

    private boolean isPending(String line) {
        String c = Hex.compact(line);
        if (!headersOn) {
            return PENDING_PLAIN.matcher(c).matches();
        }
        ElmProtocol.Family family = protocol == null ? ElmProtocol.Family.NONE : protocol.family();
        if (family == ElmProtocol.Family.K_LINE || family == ElmProtocol.Family.J1850) {
            return PENDING_KLINE_HEADER.matcher(c).matches();
        }
        return PENDING_CAN_HEADER.matcher(c).matches();
    }

    /** State of one reply being read. */
    private final class Collector {
        final String command;
        final String echo;
        final long start;
        final long timeout;
        long deadline;
        final StringBuilder text = new StringBuilder();
        final List<String> raw = new ArrayList<>();
        final List<String> data = new ArrayList<>();
        ElmStatus status;
        int pending;
        boolean prompt;
        final boolean quiet;

        Collector(String command, long start, long timeout, boolean quiet) {
            this.quiet = quiet;
            this.command = command;
            this.echo = Hex.compact(command);
            this.start = start;
            this.timeout = timeout;
            this.deadline = start + timeout;
        }

        void endLine() {
            String line = text.toString().trim();
            text.setLength(0);
            if (line.isEmpty()) {
                return;
            }
            raw.add(line);
            if (!quiet) {
                log.debug("< " + line);
                for (RawLineListener l : rawListeners) {
                    l.onLine(command, line);
                }
            }
            if (Hex.compact(line).equals(echo)) {
                return;
            }
            switch (ElmStatus.kindOf(line)) {
                case INFO:
                    if (Hex.compact(line).startsWith("SEARCHING")) {
                        deadline = Math.max(deadline, start + SEARCH_TIMEOUT_MILLIS);
                    }
                    return;
                case STATUS:
                    if (status == null) {
                        status = ElmStatus.statusOf(line);
                    }
                    return;
                default:
                    break;
            }
            if (isPending(line)) {
                pending++;
                if (pending <= MAX_PENDING_EXTENSIONS - 1) {
                    deadline = Math.max(deadline, clock.nowMillis() + timeout);
                }
                return;
            }
            data.add(line);
        }

        ElmReply finish(ElmStatus finalStatus) {
            return new ElmReply(command, finalStatus, data, raw, pending,
                    clock.nowMillis() - start);
        }
    }
}
