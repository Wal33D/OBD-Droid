package com.obddroid.legacybridge;

import com.obddroid.interfaces.RawTelegramListener;
import com.obddroid.link.transport.Transport;
import com.obddroid.obd.ElmProt;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * A {@link Transport} over the old engine's adapter channel, so that a com.obddroid.link
 * {@link com.obddroid.link.ObdClient} can send its requests through an adapter the old engine
 * already set up. Byte forwarding only (PLAN.md 5.3); deleted with the old engine (P5).
 *
 * <p>Writes go out through {@link ElmProt#sendTelegram}, which appends the carriage return.
 * The old engine hands every received line to its raw listeners, without spaces and without the
 * line end; they are passed on here as lines again, and the {@code >} prompt as it came.
 */
final class LegacyTransport implements Transport, RawTelegramListener {

    private final ElmProt elm;
    private final StringBuilder received = new StringBuilder();
    private boolean closed;

    LegacyTransport(ElmProt elm) {
        this.elm = elm;
        elm.addRawTelegramListener(this);
    }

    @Override
    public void write(byte[] data) throws IOException {
        synchronized (received) {
            if (closed) {
                throw new IOException("closed");
            }
        }
        String command = new String(data, StandardCharsets.US_ASCII).replace("\r", "").replace("\n", "");
        if (!command.isEmpty()) {
            elm.sendTelegram(command.toCharArray());
        }
    }

    @Override
    public int read(byte[] buffer, long timeoutMillis) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        synchronized (received) {
            while (received.length() == 0) {
                if (closed) {
                    return -1;
                }
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return 0;
                }
                try {
                    received.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            }
            int n = Math.min(buffer.length, received.length());
            for (int i = 0; i < n; i++) {
                buffer[i] = (byte) received.charAt(i);
            }
            received.delete(0, n);
            return n;
        }
    }

    @Override
    public int handleRawTelegram(char[] buffer) {
        if (buffer.length == 0) {
            return 0;
        }
        synchronized (received) {
            if (!closed) {
                received.append(buffer);
                if (buffer[buffer.length - 1] != '>') {
                    received.append('\r');
                }
                received.notifyAll();
            }
        }
        return buffer.length;
    }

    @Override
    public void close() {
        elm.removeRawTelegramListener(this);
        synchronized (received) {
            closed = true;
            received.notifyAll();
        }
    }
}
