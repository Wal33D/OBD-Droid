package com.obddroid.link.demo;

import com.obddroid.link.Clock;
import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The demo source (spec C17, 3.5): an in-process ELM327 connected to a {@link DemoVehicle}. The
 * link talks to it through the same {@link Transport} interface as a real adapter, so every
 * protocol and decoding step runs exactly as it does in the car.
 *
 * <p>What it speaks, from the ELM327 datasheet [ELM327] and ISO 15765 [15765-2, 15765-4]:
 * <ul>
 *   <li>commands end with a carriage return; spaces and case are ignored; an empty line repeats the
 *       last command; a reply ends with a blank line and the {@code >} prompt;</li>
 *   <li>{@code ATZ} (banner after a reset delay), {@code ATWS}, {@code ATD}, {@code ATE0/1},
 *       {@code ATL0/1}, {@code ATS0/1}, {@code ATH0/1}, {@code ATAT0/1/2}, {@code ATST hh},
 *       {@code ATSP h}, {@code ATSP Ah}, {@code ATTP h}, {@code ATTP Ah}, {@code ATDP},
 *       {@code ATDPN}, {@code ATI}, {@code AT@1}, {@code ATRV}, {@code ATSH} (3 hex digits),
 *       {@code ATCRA} (none or 3 hex digits), {@code ATCAF1}, {@code ATPC}, {@code ATLP};
 *       anything else is {@code ?};</li>
 *   <li>the vehicle is on protocol 6 (CAN 11-bit, 500 kbaud): with automatic search the first
 *       request shows {@code SEARCHING...}; a fixed other protocol gets {@code CAN ERROR} (CAN) or
 *       {@code UNABLE TO CONNECT};</li>
 *   <li>replies with headers off are payload only, a multi-frame reply as a byte-count line and
 *       {@code 0:}, {@code 1:} ... lines; with headers on each frame shows its CAN ID and PCI byte
 *       (spec 4.5, 4.6); several ECUs answer one line (or message) each;</li>
 *   <li>a command sent while a reply is still on its way aborts it with {@code STOPPED} (spec 4.1).</li>
 * </ul>
 *
 * <p>Replies arrive after a short, realistic delay measured on the injected {@link Clock}; while a
 * reader waits, the {@link Waiter} passes the time. Production code uses {@link #create()}: the
 * system clock and {@link Object#wait(long)}. Tests give a virtual clock and a waiter that moves it.
 */
public final class DemoAdapter implements Transport {

    /** How a reader waits for a reply that is not due yet. */
    public interface Waiter {
        /** Waits up to {@code millis} while holding {@code lock}'s monitor; may return early. */
        void await(Object lock, long millis) throws InterruptedException;
    }

    /** Waits on the adapter's monitor, so {@link #close()} wakes the reader at once. */
    public static final Waiter WAIT = (lock, millis) -> lock.wait(millis);

    static final String IDENTITY = "ELM327 v1.5";
    static final String DESCRIPTION = "OBD-Droid demo adapter";
    /** The protocol of the demo vehicle [ELM327]. */
    private static final char VEHICLE_PROTOCOL = '6';
    private static final String VEHICLE_PROTOCOL_NAME = "ISO 15765-4 (CAN 11/500)";

    static final long RESET_DELAY_MILLIS = 500;
    static final long SEARCH_DELAY_MILLIS = 1_200;
    static final long AT_DELAY_MILLIS = 5;
    static final long OBD_DELAY_MILLIS = 40;
    static final long FRAME_DELAY_MILLIS = 8;

    private final DemoVehicle vehicle;
    private final Clock clock;
    private final Waiter waiter;
    private final ArrayDeque<Segment> outgoing = new ArrayDeque<>();
    private final StringBuilder line = new StringBuilder();
    private String lastCommand = "";
    private boolean closed;

    // Adapter settings, all back to their defaults on ATZ, ATWS and ATD.
    private boolean echo;
    private boolean linefeeds;
    private boolean spaces;
    private boolean headers;
    private boolean automatic;
    private char protocol;
    private boolean connected;
    private int target;
    private int filter;

    public DemoAdapter(DemoVehicle vehicle, Clock clock, Waiter waiter) {
        this.vehicle = vehicle;
        this.clock = clock;
        this.waiter = waiter;
        defaults();
    }

    /** A fresh demo adapter on the system clock, with a car whose engine has just started. */
    public static DemoAdapter create() {
        return new DemoAdapter(new DemoVehicle(Clock.SYSTEM), Clock.SYSTEM, WAIT);
    }

    /** The simulated car. */
    public DemoVehicle vehicle() {
        return vehicle;
    }

    @Override
    public synchronized void write(byte[] data) throws IOException {
        if (closed) {
            throw new IOException("demo adapter closed");
        }
        for (byte b : data) {
            char c = (char) (b & 0xFF);
            if (c == '\r') {
                endOfLine();
            } else if (c > ' ' && c < 0x7F) {
                line.append(Character.toUpperCase(c));
            }
        }
    }

    @Override
    public synchronized int read(byte[] buffer, long timeoutMillis) throws IOException {
        long deadline = clock.nowMillis() + Math.max(0, timeoutMillis);
        while (true) {
            if (closed) {
                return -1;
            }
            long now = clock.nowMillis();
            Segment head = outgoing.peek();
            if (head != null && head.dueMillis <= now) {
                int n = Math.min(buffer.length, head.bytes.length - head.pos);
                System.arraycopy(head.bytes, head.pos, buffer, 0, n);
                head.pos += n;
                if (head.pos >= head.bytes.length) {
                    outgoing.poll();
                }
                return n;
            }
            long until = head == null ? deadline : Math.min(deadline, head.dueMillis);
            if (until <= now) {
                return 0;
            }
            try {
                waiter.await(this, until - now);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("interrupted while reading the demo adapter");
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        outgoing.clear();
        notifyAll();
    }

    // ---- commands -----------------------------------------------------------------------------------

    private void endOfLine() {
        String command = line.toString();
        line.setLength(0);
        long now = clock.nowMillis();
        if (abortReplyInProgress(now)) {
            return; // the byte that interrupted is lost with the request (spec 4.1)
        }
        if (command.isEmpty()) {
            command = lastCommand; // an empty line repeats the last command [ELM327]
            if (command.isEmpty()) {
                send(now, prompt());
                return;
            }
        } else {
            lastCommand = command;
        }
        StringBuilder head = new StringBuilder();
        if (echo) {
            head.append(command).append('\r');
        }
        if (command.startsWith("AT")) {
            atCommand(command.substring(2), head, now);
        } else {
            obdRequest(command, head, now);
        }
    }

    /** Drops reply bytes not yet sent; if there were any, the adapter says STOPPED. */
    private boolean abortReplyInProgress(long now) {
        boolean aborted = false;
        while (!outgoing.isEmpty() && outgoing.peekLast().dueMillis > now) {
            outgoing.pollLast();
            aborted = true;
        }
        if (aborted) {
            send(now, "STOPPED" + eol() + prompt());
        }
        return aborted;
    }

    private void atCommand(String cmd, StringBuilder head, long now) {
        switch (cmd) {
            case "Z":
                send(now, head.toString());
                defaults();
                send(now + RESET_DELAY_MILLIS, "\r\r" + IDENTITY + "\r\r>");
                return;
            case "WS":
                send(now, head.toString());
                defaults();
                send(now + AT_DELAY_MILLIS, "\r\r" + IDENTITY + "\r\r>");
                return;
            case "D":
                defaults();
                reply(head, now, "OK");
                return;
            case "I":
                reply(head, now, IDENTITY);
                return;
            case "@1":
                reply(head, now, DESCRIPTION);
                return;
            case "RV":
                reply(head, now, String.format(Locale.ROOT, "%.1fV", vehicle.batteryVolts()));
                return;
            case "DP":
                reply(head, now, automatic && !connected && protocol == '0' ? "AUTO"
                        : (automatic ? "AUTO, " : "") + protocolName());
                return;
            case "DPN":
                reply(head, now, (automatic ? "A" : "") + (automatic && connected ? VEHICLE_PROTOCOL : protocol));
                return;
            case "CAF1":
            case "PC":
            case "LP":
            case "AT0":
            case "AT1":
            case "AT2":
                reply(head, now, "OK");
                return;
            case "CRA":
                filter = -1;
                reply(head, now, "OK");
                return;
            default:
                break;
        }
        if (cmd.length() == 2 && "EHLS".indexOf(cmd.charAt(0)) >= 0 && (cmd.charAt(1) == '0' || cmd.charAt(1) == '1')) {
            boolean on = cmd.charAt(1) == '1';
            switch (cmd.charAt(0)) {
                case 'E':
                    echo = on;
                    break;
                case 'H':
                    headers = on;
                    break;
                case 'L':
                    linefeeds = on;
                    break;
                default:
                    spaces = on;
                    break;
            }
            reply(head, now, "OK");
            return;
        }
        if (cmd.startsWith("ST") && isHex(cmd.substring(2)) && cmd.length() == 4) {
            reply(head, now, "OK");
            return;
        }
        if ((cmd.startsWith("SP") || cmd.startsWith("TP")) && setProtocol(cmd.substring(2), cmd.startsWith("TP"))) {
            reply(head, now, "OK");
            return;
        }
        if (cmd.startsWith("SH") && isHex(cmd.substring(2)) && (cmd.length() == 5 || cmd.length() == 8)) {
            // This bus is 11-bit: a 29-bit header reaches no ECU.
            target = cmd.length() == 5 ? Integer.parseInt(cmd.substring(2), 16) : -1;
            reply(head, now, "OK");
            return;
        }
        if (cmd.startsWith("CRA") && isHex(cmd.substring(3)) && (cmd.length() == 6 || cmd.length() == 11)) {
            filter = cmd.length() == 6 ? Integer.parseInt(cmd.substring(3), 16) : -2;
            reply(head, now, "OK");
            return;
        }
        reply(head, now, "?");
    }

    /** {@code SP h}, {@code SP Ah}, {@code TP h}, {@code TP Ah}: true if the argument is a protocol. */
    private boolean setProtocol(String arg, boolean tryThenSearch) {
        boolean auto = tryThenSearch;
        if (arg.length() == 2 && arg.charAt(0) == 'A') {
            auto = true;
            arg = arg.substring(1);
        }
        if (arg.length() != 1 || "0123456789ABC".indexOf(arg.charAt(0)) < 0) {
            return false;
        }
        protocol = arg.charAt(0);
        automatic = auto || protocol == '0';
        connected = false;
        return true;
    }

    private void obdRequest(String command, StringBuilder head, long now) {
        String hex = command.length() % 2 == 1 ? command.substring(0, command.length() - 1) : command; // response count
        if (hex.isEmpty() || !isHex(hex) || hex.length() > 14) {
            reply(head, now, "?");
            return;
        }
        byte[] request = new byte[hex.length() / 2];
        for (int i = 0; i < request.length; i++) {
            request[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        if (!automatic && protocol != VEHICLE_PROTOCOL) {
            boolean can = protocol >= '6';
            reply(head, now + OBD_DELAY_MILLIS, can ? "CAN ERROR" : "UNABLE TO CONNECT");
            return;
        }
        long due = now + OBD_DELAY_MILLIS;
        boolean searching = automatic && !connected;
        if (searching) {
            head.append("SEARCHING...").append(eol());
            due += SEARCH_DELAY_MILLIS;
        }
        List<DemoVehicle.Reply> replies = new ArrayList<>();
        for (DemoVehicle.Reply r : vehicle.answer(request, target)) {
            if (filter == -1 || filter == r.ecu) {
                replies.add(r);
            }
        }
        if (replies.isEmpty()) {
            send(now, head.toString());
            String status = searching && target != DemoVehicle.FUNCTIONAL ? "UNABLE TO CONNECT" : "NO DATA";
            send(due, status + eol() + prompt());
            return;
        }
        connected = true;
        StringBuilder body = new StringBuilder();
        int frames = 0;
        for (DemoVehicle.Reply r : replies) {
            frames += format(r.ecu, r.payload(), body);
        }
        send(now, head.toString());
        send(due + FRAME_DELAY_MILLIS * (frames - 1), body + prompt());
    }

    /** Appends one ECU's reply as the adapter prints it; returns the number of CAN frames. */
    private int format(int ecu, byte[] payload, StringBuilder out) {
        String id = headers ? Integer.toHexString(ecu).toUpperCase(Locale.ROOT) : null;
        if (payload.length <= 7) {
            int[] frame = new int[payload.length + 1];
            frame[0] = payload.length;
            copy(payload, 0, frame, 1, payload.length);
            frameLine(id, null, frame, headers ? 0 : 1, out);
            return 1;
        }
        if (!headers) {
            out.append(String.format(Locale.ROOT, "%03X", payload.length)).append(eol());
        }
        int[] first = new int[8];
        first[0] = 0x10 | ((payload.length >>> 8) & 0x0F);
        first[1] = payload.length & 0xFF;
        copy(payload, 0, first, 2, 6);
        frameLine(id, headers ? null : "0:", first, headers ? 0 : 2, out);
        int frames = 1;
        for (int pos = 6, seq = 1; pos < payload.length; pos += 7, seq++) {
            int[] next = new int[8]; // the unused tail of the last frame is padding, 00
            next[0] = 0x20 | (seq & 0x0F);
            copy(payload, pos, next, 1, Math.min(7, payload.length - pos));
            frameLine(id, headers ? null : Integer.toHexString(seq & 0x0F).toUpperCase(Locale.ROOT) + ":", next,
                    headers ? 0 : 1, out);
            frames++;
        }
        return frames;
    }

    /** One printed line: optional CAN ID or frame index, then the frame bytes from {@code from}. */
    private void frameLine(String id, String index, int[] frame, int from, StringBuilder out) {
        String gap = spaces ? " " : "";
        if (id != null) {
            out.append(id).append(gap);
        }
        if (index != null) {
            out.append(index).append(gap);
        }
        for (int i = from; i < frame.length; i++) {
            out.append(String.format(Locale.ROOT, "%02X", frame[i])).append(gap);
        }
        out.append(eol());
    }

    private static void copy(byte[] src, int srcPos, int[] dst, int dstPos, int length) {
        for (int i = 0; i < length; i++) {
            dst[dstPos + i] = src[srcPos + i] & 0xFF;
        }
    }

    // ---- output -------------------------------------------------------------------------------------

    private void reply(StringBuilder head, long due, String text) {
        long now = clock.nowMillis();
        send(now, head.toString());
        send(Math.max(due, now) + AT_DELAY_MILLIS, text + eol() + prompt());
    }

    private void send(long dueMillis, String text) {
        if (!text.isEmpty()) {
            outgoing.add(new Segment(dueMillis, text.getBytes(StandardCharsets.ISO_8859_1)));
        }
    }

    private String eol() {
        return linefeeds ? "\r\n" : "\r";
    }

    private String prompt() {
        return eol() + ">";
    }

    private String protocolName() {
        char p = automatic && connected ? VEHICLE_PROTOCOL : protocol;
        return p == VEHICLE_PROTOCOL ? VEHICLE_PROTOCOL_NAME : "PROTOCOL " + p;
    }

    private void defaults() {
        echo = true;
        linefeeds = false;
        spaces = true;
        headers = false;
        automatic = true;
        protocol = '0';
        connected = false;
        target = DemoVehicle.FUNCTIONAL;
        filter = -1;
    }

    private static boolean isHex(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (Character.digit(s.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Bytes the adapter sends once {@code dueMillis} has come. */
    private static final class Segment {
        final long dueMillis;
        final byte[] bytes;
        int pos;

        Segment(long dueMillis, byte[] bytes) {
            this.dueMillis = dueMillis;
            this.bytes = bytes;
        }
    }
}
