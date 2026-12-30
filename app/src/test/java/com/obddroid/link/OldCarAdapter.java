package com.obddroid.link;

import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A simulated ELM327 v1.5 clone in a car of about 2006, on ISO 9141-2 or ISO 14230-4: slow answers,
 * Service 01 and 03 as usual, and no Service 09, in one of the ways such a car or adapter says so.
 * Time is virtual. No real vehicle's data is in here.
 */
public final class OldCarAdapter implements Transport {

    /** What a Service 09 request gets. */
    public enum Mode9 {
        NO_DATA("NO DATA"),
        QUESTION_MARK("?"),
        REFUSED("7F 09 11"),
        /** Not even a prompt; the next command only interrupts the wait. */
        SILENT(null),
        /** The VIN 1HGBH41JXMN109186 in five messages. */
        VIN(null);

        private final String reply;

        Mode9(String reply) {
            this.reply = reply;
        }
    }

    private static final String[] VIN_MESSAGES = {"49 02 01 00 00 00 31", "49 02 02 48 47 42 48",
        "49 02 03 34 31 4A 58", "49 02 04 4D 4E 31 30", "49 02 05 39 31 38 36"};

    private final VirtualClock clock = new VirtualClock();
    private final char protocol;
    private final Mode9 mode9;
    private final long delayMillis;
    private final List<String> sent = new ArrayList<>();
    /** What is on its way to the app: each text with the time it arrives. */
    private final List<String> texts = new ArrayList<>();
    private final List<Long> times = new ArrayList<>();
    private boolean headers;
    private boolean found;
    private boolean hanging;
    private boolean closed;

    /**
     * @param protocol the ELM327's protocol number: 3 (ISO 9141-2), 4 or 5 (KWP, 5-baud or fast init)
     * @param delayMillis how long the car takes for each message
     */
    public OldCarAdapter(char protocol, Mode9 mode9, long delayMillis) {
        this.protocol = protocol;
        this.mode9 = mode9;
        this.delayMillis = delayMillis;
    }

    public VirtualClock clock() {
        return clock;
    }

    /** The Service 09 requests that reached the adapter. */
    public List<String> service09Requests() {
        List<String> requests = new ArrayList<>();
        for (String command : sent) {
            if (command.startsWith("09")) {
                requests.add(command);
            }
        }
        return requests;
    }

    @Override
    public void write(byte[] data) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }
        String command = new String(data, StandardCharsets.US_ASCII).replace(" ", "").trim().toUpperCase(Locale.ROOT);
        sent.add(command);
        if (hanging) {
            hanging = false;
            say(0, "STOPPED\r\r>");
        } else if (command.startsWith("AT")) {
            say(10, at(command) + "\r\r>");
        } else {
            obd(command);
        }
    }

    private String at(String command) {
        switch (command) {
            case "ATZ":
                headers = false;
                found = false;
                return "\r\rELM327 v1.5";
            case "ATI":
                return "ELM327 v1.5";
            case "ATRV":
                return "12.4V";
            case "ATDPN":
                return "A" + protocol;
            case "ATH0":
            case "ATH1":
                headers = command.endsWith("1");
                return "OK";
            case "ATE0":
            case "ATL0":
            case "ATS1":
            case "ATSP0":
                return "OK";
            default:
                return "?";
        }
    }

    private void obd(String command) {
        if (!found) {
            found = true;
            say(0, "SEARCHING...\r");
            say(3_000, ""); // the slow initialisation of a K-line
        }
        if (command.startsWith("09")) {
            if (mode9 == Mode9.SILENT) {
                hanging = true;
            } else if (mode9 == Mode9.VIN) {
                for (String message : command.equals("0902") ? VIN_MESSAGES : new String[0]) {
                    say(delayMillis, line(message));
                }
                say(0, command.equals("0902") ? "\r>" : "NO DATA\r\r>");
            } else {
                say(delayMillis, (mode9 == Mode9.REFUSED ? line(mode9.reply) : mode9.reply + "\r") + "\r>");
            }
            return;
        }
        String reply = command.equals("0100") ? "41 00 BE 3E B8 11"
                : command.equals("0120") ? "41 20 80 00 00 00"
                : command.equals("010C") ? "41 0C 1A F8"
                : command.equals("03") ? "43 01 33 00 00 00 00" : null;
        say(delayMillis, (reply == null ? "NO DATA\r" : line(reply)) + "\r>");
    }

    /** With headers on, the three header bytes of the protocol and the checksum go around the payload. */
    private String line(String payload) {
        if (!headers) {
            return payload + "\r";
        }
        int length = (payload.length() + 1) / 3;
        String text = (protocol == '3' ? "48 6B 10 " : String.format("%02X F1 10 ", 0x80 + length)) + payload;
        int sum = 0;
        for (String b : text.split(" ")) {
            sum += Integer.parseInt(b, 16);
        }
        return text + String.format(" %02X\r", sum & 0xFF);
    }

    private void say(long afterMillis, String text) {
        long from = times.isEmpty() ? clock.nowMillis() : times.get(times.size() - 1);
        times.add(from + afterMillis);
        texts.add(text);
    }

    @Override
    public int read(byte[] buffer, long timeoutMillis) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }
        long end = clock.nowMillis() + Math.max(0, timeoutMillis);
        while (!texts.isEmpty() && times.get(0) <= end) {
            clock.advance(Math.max(0, times.remove(0) - clock.nowMillis()));
            byte[] text = texts.remove(0).getBytes(StandardCharsets.US_ASCII);
            if (text.length > 0) {
                System.arraycopy(text, 0, buffer, 0, text.length);
                return text.length;
            }
        }
        clock.advance(end - clock.nowMillis());
        return 0;
    }

    @Override
    public void close() {
        closed = true;
    }
}
