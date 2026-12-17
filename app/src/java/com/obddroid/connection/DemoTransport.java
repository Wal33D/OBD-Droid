package com.obddroid.connection;

import com.obddroid.link.VirtualClock;
import com.obddroid.link.transport.ScriptedTransport;
import com.obddroid.link.transport.Transport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The new engine's demo source until com.obddroid.link has its own (spec C17): a
 * {@link ScriptedTransport} answering as a well-behaved ELM327 on a CAN vehicle with a few
 * Service 01 values and no trouble codes. It follows ATH0/ATH1, answering vehicle requests with
 * or without CAN headers. Commands the script does not know get the adapter's "?" reply instead
 * of an error, so the engine treats them as unsupported.
 *
 * <p>This is a fixture of canned adapter replies, not protocol logic: every decoding step is the
 * engine's own.
 */
public final class DemoTransport implements Transport {

    /** Spoken once a command is unknown to the script. */
    private static final byte[] UNKNOWN = "?\r\r>".getBytes(StandardCharsets.ISO_8859_1);

    private final ScriptedTransport plain;
    private final ScriptedTransport headed;
    private ScriptedTransport last;
    private boolean headers;
    private byte[] pending;
    private int pendingPos;

    private DemoTransport(ScriptedTransport plain, ScriptedTransport headed) {
        this.plain = plain;
        this.headed = headed;
        this.last = plain;
    }

    /** A fresh demo adapter. */
    public static DemoTransport create() {
        ScriptedTransport t = new ScriptedTransport(new VirtualClock());
        // Adapter set-up (spec 4.2).
        t.on("ATZ", "\r\rELM327 v1.5\r\r>");
        t.on("ATWS", "\r\rELM327 v1.5\r\r>");
        t.on("ATD", "OK\r\r>");
        t.on("ATE0", "ATE0\rOK\r\r>");
        t.on("ATL0", "OK\r\r>");
        t.on("ATS0", "OK\r\r>");
        t.on("ATS1", "OK\r\r>");
        t.on("ATH0", "OK\r\r>");
        t.on("ATH1", "OK\r\r>");
        t.on("ATAT0", "OK\r\r>");
        t.on("ATAT1", "OK\r\r>");
        t.on("ATAT2", "OK\r\r>");
        t.on("ATSP0", "OK\r\r>");
        t.on("ATI", "ELM327 v1.5\r\r>");
        t.on("AT@1", "OBD-Droid demo adapter\r\r>");
        t.on("ATRV", "12.6V\r\r>");
        t.on("ATDPN", "A6\r\r>");
        t.on("ATSH7DF", "OK\r\r>");
        // Service 01: supported PIDs 04, 05, 0B, 0C, 0D, 0F, 11 and the values.
        t.on("0100", "41 00 18 3A 80 00 \r\r>");
        t.on("0104", "41 04 7F \r\r>");
        t.on("0105", "41 05 7B \r\r>");
        t.on("010B", "41 0B 21 \r\r>");
        t.on("010C", "41 0C 1A F8 \r\r>");
        t.on("010D", "41 0D 32 \r\r>");
        t.on("010F", "41 0F 46 \r\r>");
        t.on("0111", "41 11 33 \r\r>");
        // No stored, pending or permanent codes.
        t.on("03", "43 00 \r\r>");
        t.on("07", "47 00 \r\r>");
        t.on("0A", "4A 00 \r\r>");

        // The same vehicle with headers on: one engine ECU at 7E8.
        ScriptedTransport h = new ScriptedTransport(new VirtualClock());
        h.on("0100", "7E8 06 41 00 18 3A 80 00 \r\r>");
        h.on("0104", "7E8 03 41 04 7F \r\r>");
        h.on("0105", "7E8 03 41 05 7B \r\r>");
        h.on("010B", "7E8 03 41 0B 21 \r\r>");
        h.on("010C", "7E8 04 41 0C 1A F8 \r\r>");
        h.on("010D", "7E8 03 41 0D 32 \r\r>");
        h.on("010F", "7E8 03 41 0F 46 \r\r>");
        h.on("0111", "7E8 03 41 11 33 \r\r>");
        h.on("03", "7E8 02 43 00 \r\r>");
        h.on("07", "7E8 02 47 00 \r\r>");
        h.on("0A", "7E8 02 4A 00 \r\r>");
        return new DemoTransport(t, h);
    }

    @Override
    public synchronized void write(byte[] data) throws IOException {
        String command = new String(data, StandardCharsets.ISO_8859_1).trim().replace(" ", "")
                .toUpperCase(Locale.ROOT);
        if (command.startsWith("ATH1")) {
            headers = true;
        } else if (command.startsWith("ATH0")) {
            headers = false;
        }
        last = headers && !command.startsWith("AT") ? headed : plain;
        try {
            last.write(data);
        } catch (IllegalStateException unknownCommand) {
            pending = UNKNOWN;
            pendingPos = 0;
        }
    }

    @Override
    public synchronized int read(byte[] buffer, long timeoutMillis) throws IOException {
        if (pending != null) {
            int n = Math.min(buffer.length, pending.length - pendingPos);
            System.arraycopy(pending, pendingPos, buffer, 0, n);
            pendingPos += n;
            if (pendingPos >= pending.length) {
                pending = null;
            }
            return n;
        }
        int n = last.read(buffer, timeoutMillis);
        if (n == 0 && timeoutMillis > 0) {
            // The script moves a virtual clock; pace the real engine so an idle read is not a spin.
            try {
                Thread.sleep(Math.min(timeoutMillis, 20L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        }
        return n;
    }

    @Override
    public synchronized void close() {
        plain.close();
        headed.close();
    }
}
