package com.obddroid.link.android;

import java.io.Closeable;
import java.io.IOException;

/**
 * The socket a transport is connecting, so another thread can give up: a blocked connect() ignores
 * interrupts, but closing its socket ends it. Once connected, the socket belongs to the transport.
 */
final class PendingSocket {

    private Closeable socket;
    private boolean cancelled;

    /** Names the socket about to connect; throws if the connection was cancelled already. */
    synchronized void connecting(Closeable next) throws IOException {
        checkWanted();
        socket = next;
    }

    /** The socket is connected; throws if the connection was cancelled meanwhile. */
    synchronized void connected() throws IOException {
        socket = null;
        checkWanted();
    }

    /** Closes the socket being connected, if any, and refuses later ones. */
    void cancel() {
        Closeable open;
        synchronized (this) {
            cancelled = true;
            open = socket;
            socket = null;
        }
        if (open != null) {
            try {
                open.close();
            } catch (IOException ignored) {
                // connect() fails or connected() throws
            }
        }
    }

    private void checkWanted() throws IOException {
        if (cancelled) {
            throw new IOException("connection cancelled");
        }
    }
}
