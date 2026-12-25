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
 *       unsolicited before the next command (Q-05); a start banner or {@code LV RESET} among them
 *       is remembered as a restart of the adapter ({@link #restartSeen()}, section 9);</li>
 *   <li>a start banner in the reply to a command that did not ask for it ends that command as
 *       {@link ElmStatus#ADAPTER_RESET} and is remembered too (section 9);</li>
 *   <li>{@code SEARCHING...} extends the wait to 15 s (spec 4.2 step 11, section 9);</li>
 *   <li>response-pending lines {@code 7F xx 78} restart the wait; after 5 in a row the wait is
 *       no longer extended (spec 4.4, NRC-01, Q-14);</li>
 *   <li>status words, ignoring spaces and case (Q-06, section 9).</li>
 * </ul>
 * One request is in flight at a time: methods are synchronized.
 *
 * <p><b>Cancelling.</b> An interrupt of the calling thread is a request to cancel (spec C20). It
 * ends the wait for a reply as {@link ElmStatus#CANCELLED}, and while it stands
 * {@link #execute(String, long) execute} sends nothing. Only
 * {@link #executeUninterrupted(String, long) executeUninterrupted} still sends: it is for the
 * commands that put the adapter back as it was. Between {@link #holdInterrupts()} and
 * {@link #releaseInterrupts()} every command is sent that way. The command whose wait was cut
 * short still owes its prompt, so the next command waits for that prompt first (spec 4.1).
 */
public final class ElmSession {

    /** The longest the app waits for a prompt while the adapter shows {@code SEARCHING...}. */
    public static final long SEARCH_TIMEOUT_MILLIS = 15_000L;
    /** Response-pending lines that extend the wait (spec 4.4). */
    public static final int MAX_PENDING_EXTENSIONS = 5;

    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final int MAX_DRAIN_READS = 256;
    /** The line an adapter sends when it starts: {@code ELM327 v1.5}. */
    private static final Pattern START_BANNER = Pattern.compile("ELM327\\s*v\\d.*", Pattern.CASE_INSENSITIVE);
    /** {@code LV RESET}, compact: the adapter reset itself because its supply dipped. */
    private static final String LOW_VOLTAGE_RESET = "LVRESET";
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
    /** A command went out and its prompt has not been read yet. */
    private boolean promptOwed;
    /** When the wait for the owed prompt ends; in the past once that command timed out. */
    private long owedDeadline;
    /** The command that owes the prompt was a quiet one: its late reply is not shown either. */
    private boolean owedQuiet;
    /** The command that owes the prompt answers with the banner line itself. */
    private boolean owedBanner;
    /** An unsolicited line whose end has not arrived yet. */
    private final StringBuilder unsolicitedLine = new StringBuilder();
    /** The adapter reset itself: it is back on its defaults. */
    private boolean restarted;
    /** The initialisation is under way: a start banner belongs to its reset or to the connect. */
    private boolean bannerExpected;
    /** An interrupt taken off the thread by an uninterrupted command, to be put back. */
    private boolean heldInterrupt;
    /** Every command is an uninterrupted one for now: {@link #holdInterrupts()}. */
    private boolean holdingInterrupts;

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
     * True while a command that was sent has not been answered up to its prompt: its wait was
     * cancelled or timed out. The adapter may still act on that command.
     */
    public synchronized boolean isPromptOwed() {
        return promptOwed;
    }

    /**
     * Whether the adapter has restarted by itself since {@link #forgetRestart()} (spec section 9):
     * it sent its start banner, {@code ELM327} and a version, or {@code LV RESET}, with no command
     * to answer, or a command ended as {@link ElmStatus#ADAPTER_RESET}. What is waiting to be read
     * is looked at first and discarded as unsolicited (Q-05). The answer to an {@code ATZ},
     * {@code ATWS} or {@code ATI}, in time or late, does not count.
     *
     * @return false as well when the link is lost or the calling thread is interrupted
     */
    public synchronized boolean restartSeen() {
        return !linkLost && awaitOwedPrompt(false) == null && discardUnsolicited() && restarted;
    }

    /**
     * The initialisation begins: until {@link #forgetRestart()} a start banner in a reply is a line
     * like any other, because it belongs to the reset or to the connect (Q-16).
     */
    public synchronized void expectBanner() {
        bannerExpected = true;
    }

    /** The adapter has its settings (again): only a reset that is seen from now on is a restart. */
    public synchronized void forgetRestart() {
        restarted = false;
        bannerExpected = false;
    }

    /**
     * Until {@link #releaseInterrupts()} an interrupt neither keeps a command from being sent nor
     * ends a wait, as in {@link #executeUninterrupted}: for a sequence that must not stop halfway,
     * such as the initialisation of an adapter that reset itself (spec 9).
     */
    public synchronized void holdInterrupts() {
        holdingInterrupts = true;
    }

    /** Ends {@link #holdInterrupts()}: an interrupt that came meanwhile is on the thread again. */
    public synchronized void releaseInterrupts() {
        holdingInterrupts = false;
        restoreInterrupt();
    }

    private void restoreInterrupt() {
        if (heldInterrupt && !holdingInterrupts) {
            heldInterrupt = false;
            Thread.currentThread().interrupt();
        }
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
        unsolicitedLine.setLength(0);
        promptOwed = false;
        long end = clock.nowMillis() + maxMillis;
        try {
            while (true) {
                long remaining = end - clock.nowMillis();
                if (remaining <= 0) {
                    break;
                }
                cancelRequested(false); // takes an interrupt that is held off the thread
                int n = transport.read(buffer, Math.min(silenceMillis, remaining));
                if (n < 0) {
                    linkLost = true;
                    return -1;
                }
                if (n == 0) {
                    if (holdingInterrupts && Thread.currentThread().isInterrupted()) {
                        continue; // no silence: the interrupt ended the read
                    }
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
     * Sends {@code command} followed by a carriage return and waits for the prompt. Nothing is
     * sent if the calling thread is interrupted: the result is {@link ElmStatus#CANCELLED}.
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
        return run(command, timeoutMillis, quiet, false);
    }

    /**
     * As {@link #execute(String, long)}, but an interrupt neither keeps the command from being
     * sent nor ends the wait for its reply. For the commands that put the adapter back as it was
     * after a request, which are due on cancellation too (spec 4.5). The interrupt is not lost:
     * the thread is interrupted again before this returns.
     */
    public synchronized ElmReply executeUninterrupted(String command, long timeoutMillis) {
        try {
            return run(command, timeoutMillis, false, true);
        } finally {
            restoreInterrupt();
        }
    }

    private ElmReply run(String command, long timeoutMillis, boolean quiet, boolean uninterrupted) {
        if (linkLost) {
            return ElmReply.synthetic(command, ElmStatus.LINK_LOST);
        }
        if (cancelRequested(uninterrupted)) {
            return ElmReply.synthetic(command, ElmStatus.CANCELLED);
        }
        ElmStatus notReady = awaitOwedPrompt(uninterrupted);
        if (notReady != null) {
            return ElmReply.synthetic(command, notReady);
        }
        if (!discardUnsolicited()) {
            return ElmReply.synthetic(command, ElmStatus.LINK_LOST);
        }
        Collector c = new Collector(command, clock.nowMillis(), timeoutMillis, quiet);
        log.debug(quiet ? "> (custom command, not logged)" : "> " + command);
        try {
            transport.write((command + "\r").getBytes(ASCII));
        } catch (IOException e) {
            linkLost = true;
            return c.finish(ElmStatus.LINK_LOST);
        }
        promptOwed = true;
        owedQuiet = quiet;
        owedBanner = answersWithBanner(Hex.compact(command));
        try {
            while (!c.prompt) {
                if (cancelRequested(uninterrupted)) {
                    return c.abandon(ElmStatus.CANCELLED);
                }
                long remaining = c.deadline - clock.nowMillis();
                if (remaining <= 0) {
                    return c.abandon(ElmStatus.TIMEOUT);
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
                        promptOwed = false;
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

    /**
     * Whether an interrupt asks this command to stop. An uninterrupted command does not stop: it
     * takes the interrupt off the thread, so that the transport's reads wait again, and notes
     * it for {@link #restoreInterrupt}.
     */
    private boolean cancelRequested(boolean uninterrupted) {
        if (!Thread.currentThread().isInterrupted()) {
            return false;
        }
        if (!uninterrupted && !holdingInterrupts) {
            return true;
        }
        Thread.interrupted();
        heldInterrupt = true;
        return false;
    }

    /**
     * A command is never sent before the previous prompt (spec 4.1). A command whose wait was
     * cancelled still owes its prompt, and the adapter may still be working on it, so this waits
     * for that prompt for as long as the cancelled command would have. What arrives is no reply
     * to anything any more: it is discarded like unsolicited bytes (Q-05). After a timeout
     * nothing is left to wait for.
     *
     * @return null when the next command may be sent; otherwise how it ends, unsent
     */
    private ElmStatus awaitOwedPrompt(boolean uninterrupted) {
        try {
            while (promptOwed) {
                long remaining = owedDeadline - clock.nowMillis();
                if (remaining <= 0) {
                    break;
                }
                if (cancelRequested(uninterrupted)) {
                    return ElmStatus.CANCELLED;
                }
                int n = transport.read(buffer, remaining);
                if (n < 0) {
                    linkLost = true;
                    return ElmStatus.LINK_LOST;
                }
                if (n > 0) {
                    unsolicited(new String(buffer, 0, n, ASCII), owedQuiet);
                }
            }
        } catch (IOException e) {
            linkLost = true;
            return ElmStatus.LINK_LOST;
        }
        if (promptOwed) {
            endUnsolicitedLine(owedQuiet); // timed out: what is left of a quiet reply stays quiet
        }
        return null;
    }

    private void trackAdapterState(String command) {
        if (command.equals("ATH1")) {
            headersOn = true;
        } else if (command.equals("ATH0") || command.equals("ATZ") || command.equals("ATD")
                || command.equals("ATWS")) {
            headersOn = false;
        }
    }

    private static boolean answersWithBanner(String command) {
        return command.equals("ATZ") || command.equals("ATWS") || command.equals("ATI");
    }

    /** Discards bytes left after the last prompt and anything already waiting (Q-05). */
    private boolean discardUnsolicited() {
        int discarded = leftover.length - leftoverPos;
        if (discarded > 0) {
            unsolicited(new String(leftover, leftoverPos, discarded, ASCII), false);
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
                unsolicited(new String(buffer, 0, n, ASCII), false);
            }
            endUnsolicitedLine(false);
        } catch (IOException e) {
            linkLost = true;
            return false;
        }
        return true;
    }

    /** Takes unsolicited text, which may be split anywhere (Q-15). A prompt in it is the one owed. */
    private void unsolicited(String text, boolean quiet) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\r' || ch == '\n' || ch == '>') {
                endUnsolicitedLine(quiet);
                if (ch == '>') {
                    promptOwed = false;
                }
            } else {
                unsolicitedLine.append(ch);
            }
        }
    }

    private void endUnsolicitedLine(boolean quiet) {
        String line = clean(unsolicitedLine.toString());
        unsolicitedLine.setLength(0);
        if (line.isEmpty()) {
            return;
        }
        boolean banner = START_BANNER.matcher(line).matches() && !(promptOwed && owedBanner);
        if (banner || LOW_VOLTAGE_RESET.equals(Hex.compact(line))) {
            restarted = true;
        }
        if (!quiet) {
            log.debug("unsolicited, discarded: " + line);
            for (RawLineListener l : rawListeners) {
                l.onLine(null, line);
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
            if (START_BANNER.matcher(line).matches() && !owedBanner && !bannerExpected) {
                adapterReset();
                return;
            }
            switch (ElmStatus.kindOf(line)) {
                case INFO:
                    if (Hex.compact(line).startsWith("SEARCHING")) {
                        deadline = Math.max(deadline, start + SEARCH_TIMEOUT_MILLIS);
                    }
                    return;
                case STATUS:
                    ElmStatus word = ElmStatus.statusOf(line);
                    if (word == ElmStatus.ADAPTER_RESET) {
                        adapterReset();
                    } else if (status == null) {
                        status = word;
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

        /** Whatever else the reply says, the adapter is on its defaults now. */
        private void adapterReset() {
            status = ElmStatus.ADAPTER_RESET;
            restarted = true;
        }

        ElmReply finish(ElmStatus finalStatus) {
            return new ElmReply(command, finalStatus, data, raw, pending,
                    clock.nowMillis() - start);
        }

        /** Ends the wait with the prompt still owed; the next command may wait for it until the deadline. */
        ElmReply abandon(ElmStatus finalStatus) {
            owedDeadline = deadline;
            return finish(finalStatus);
        }
    }
}
