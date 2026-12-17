package com.obddroid.link.transport;

import com.obddroid.link.VirtualClock;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * An in-process fake adapter that answers from a script (spec 3.5). Used by the unit tests
 * and usable as the demo source: it speaks the same byte stream as a real adapter, including
 * delays, split reads and stray bytes, and it moves a {@link VirtualClock} instead of
 * sleeping.
 *
 * <p>Two matching modes:
 * <ul>
 *   <li><b>strict</b> ({@link #expect}): each command sent must match the next expected
 *       command, otherwise the write fails with {@link IllegalStateException} naming both;</li>
 *   <li><b>lenient</b> ({@link #on}): a command maps to a reply, any number of times. Used
 *       once the strict queue is empty.</li>
 * </ul>
 * Commands are compared after removing spaces and the trailing carriage return, ignoring case.
 *
 * <p>Reply text is written as the adapter sends it: {@code "41 0C 1A F8\r\r>"}. Characters
 * are sent as ISO-8859-1, so {@code "\u00FE"} is the byte 0xFE.
 */
public final class ScriptedTransport implements Transport {

    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");

    private final VirtualClock clock;
    private final ArrayDeque<Exchange> strict = new ArrayDeque<>();
    private final Map<String, Reply> lenient = new LinkedHashMap<>();
    private final ArrayDeque<Segment> outgoing = new ArrayDeque<>();
    private final List<String> sent = new ArrayList<>();
    private int chunkSize = Integer.MAX_VALUE;
    private boolean closed;

    public ScriptedTransport(VirtualClock clock) {
        this.clock = clock;
    }

    public VirtualClock clock() {
        return clock;
    }

    /** Strict step: the next command must be {@code command}; the adapter answers {@code reply}. */
    public ScriptedTransport expect(String command, String reply) {
        return expect(command, Reply.text(reply));
    }

    /** Strict step with a structured reply (delays, raw bytes, silence, end of stream). */
    public ScriptedTransport expect(String command, Reply reply) {
        strict.add(new Exchange(normalize(command), reply));
        return this;
    }

    /** Lenient mapping: whenever {@code command} is sent (and no strict step is queued), reply. */
    public ScriptedTransport on(String command, String reply) {
        lenient.put(normalize(command), Reply.text(reply));
        return this;
    }

    /** Bytes the adapter sends with no command outstanding (quirk Q-05, stray bytes, banners). */
    public ScriptedTransport unsolicited(String text) {
        outgoing.add(new Segment(0, text.getBytes(LATIN1)));
        return this;
    }

    /** Delivers adapter bytes at most {@code bytes} at a time (BLE notifications, quirk Q-15). */
    public ScriptedTransport chunkSize(int bytes) {
        if (bytes < 1) {
            throw new IllegalArgumentException("chunk size must be at least 1");
        }
        this.chunkSize = bytes;
        return this;
    }

    /** Every command written so far, normalised, in order. */
    public List<String> sent() {
        return Collections.unmodifiableList(new ArrayList<>(sent));
    }

    /** Strict steps not yet consumed. A finished test should see 0. */
    public int remainingExpectations() {
        return strict.size();
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public synchronized void write(byte[] data) throws IOException {
        if (closed) {
            throw new IOException("transport closed");
        }
        String text = new String(data, LATIN1);
        for (String part : text.split("[\r\n]")) {
            String command = normalize(part);
            if (command.isEmpty()) {
                continue;
            }
            sent.add(command);
            Reply reply;
            if (!strict.isEmpty()) {
                Exchange next = strict.poll();
                if (!next.command.equals(command)) {
                    throw new IllegalStateException(
                            "script expected command " + next.command + " but the engine sent " + command);
                }
                reply = next.reply;
            } else {
                reply = lenient.get(command);
                if (reply == null) {
                    throw new IllegalStateException("script has no reply for command " + command);
                }
            }
            for (Segment segment : reply.segments) {
                outgoing.add(segment.copy());
            }
        }
    }

    @Override
    public synchronized int read(byte[] buffer, long timeoutMillis) throws IOException {
        if (closed) {
            throw new IOException("transport closed");
        }
        long timeout = Math.max(0L, timeoutMillis);
        Segment head = outgoing.peek();
        if (head == null) {
            clock.advance(timeout);
            return 0;
        }
        if (head.delayMillis > 0) {
            if (timeout < head.delayMillis) {
                clock.advance(timeout);
                head.delayMillis -= timeout;
                return 0;
            }
            clock.advance(head.delayMillis);
            head.delayMillis = 0;
        }
        if (head.bytes == null) {
            return -1;
        }
        int n = Math.min(Math.min(buffer.length, chunkSize), head.bytes.length - head.position);
        System.arraycopy(head.bytes, head.position, buffer, 0, n);
        head.position += n;
        if (head.position >= head.bytes.length) {
            outgoing.poll();
        }
        return n;
    }

    @Override
    public synchronized void close() {
        closed = true;
    }

    static String normalize(String command) {
        StringBuilder sb = new StringBuilder(command.length());
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (c != ' ' && c != '\r' && c != '\n' && c != '\t') {
                sb.append(c);
            }
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    /** What the adapter sends back for one command: byte segments, each after an optional delay. */
    public static final class Reply {
        final List<Segment> segments = new ArrayList<>();

        private Reply() {
        }

        /** The adapter answers this text at once. */
        public static Reply text(String text) {
            return new Reply().then(0, text);
        }

        /** The adapter never answers (no prompt): the reader times out. */
        public static Reply silence() {
            return new Reply();
        }

        /** The adapter answers these raw bytes at once. */
        public static Reply bytes(byte[] bytes) {
            Reply reply = new Reply();
            reply.segments.add(new Segment(0, bytes.clone()));
            return reply;
        }

        /** Appends text sent {@code delayMillis} after the previous segment. */
        public Reply then(long delayMillis, String text) {
            segments.add(new Segment(delayMillis, text.getBytes(LATIN1)));
            return this;
        }

        /** Appends the end of the stream (socket read returns -1: link lost). */
        public Reply thenEndOfStream() {
            segments.add(new Segment(0, null));
            return this;
        }
    }

    private static final class Exchange {
        final String command;
        final Reply reply;

        Exchange(String command, Reply reply) {
            this.command = command;
            this.reply = reply;
        }
    }

    static final class Segment {
        long delayMillis;
        final byte[] bytes;
        int position;

        Segment(long delayMillis, byte[] bytes) {
            this.delayMillis = delayMillis;
            this.bytes = bytes;
        }

        Segment copy() {
            return new Segment(delayMillis, bytes);
        }
    }
}
