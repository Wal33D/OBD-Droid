package com.obddroid.link.transport;

import java.io.Closeable;
import java.io.IOException;

/**
 * A byte stream to an ELM327-compatible adapter (spec section 3). Bluetooth Classic, BLE,
 * USB serial and TCP implementations all look like this to the adapter session, which is
 * the same for every transport.
 *
 * <p>Implementations must be safe to call from the link's single I/O thread. They need not
 * be safe for concurrent readers.
 */
public interface Transport extends Closeable {

    /** Sends bytes to the adapter. An {@link IOException} means the link is lost. */
    void write(byte[] data) throws IOException;

    /**
     * Reads whatever the adapter has sent, waiting at most {@code timeoutMillis} for the
     * first byte. A timeout of 0 never blocks: it only returns bytes already received.
     *
     * @return the number of bytes stored in {@code buffer} (at least 1), 0 if nothing arrived
     *     in time, or -1 if the stream has ended (link lost)
     * @throws IOException if the link failed; treated as link lost
     */
    int read(byte[] buffer, long timeoutMillis) throws IOException;

    @Override
    void close() throws IOException;
}
