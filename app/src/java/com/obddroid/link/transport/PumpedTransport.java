package com.obddroid.link.transport;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

/**
 * A {@link Transport} over a channel whose reads block without a timeout, such as a Bluetooth
 * socket's input stream (spec 3.1, 3.4). A pump thread reads the channel into a buffer;
 * {@link #read} takes bytes from that buffer and waits at most its timeout.
 *
 * <p>The end of the stream or an {@link IOException} on the pump thread means the link is lost:
 * once the buffer is empty, {@link #read} returns -1 or rethrows the error.
 */
public final class PumpedTransport implements Transport {

    /** The bytes kept when nobody reads; older bytes are dropped beyond this. */
    static final int MAX_BUFFERED = 64 * 1024;

    /** A byte channel with blocking reads. */
    public interface Channel {

        /**
         * Blocks until some bytes arrive.
         *
         * @return bytes read (0 is allowed and means "nothing yet, call again"), or -1 at the end
         *     of the stream
         */
        int readBlocking(byte[] buffer) throws IOException;

        void write(byte[] data) throws IOException;

        /** Closes the channel. A read blocked in {@link #readBlocking} must then return or throw. */
        void close() throws IOException;
    }

    private final Channel channel;
    private final Object lock = new Object();
    private final Thread pump;
    private byte[] buffer = new byte[256];
    private int start;
    private int end;
    private boolean endOfStream;
    private IOException failure;
    private volatile boolean closed;

    private PumpedTransport(Channel channel, String name) {
        this.channel = channel;
        this.pump = new Thread(new Runnable() {
            @Override
            public void run() {
                pumpLoop();
            }
        }, name == null ? "obd-transport-pump" : name);
        this.pump.setDaemon(true);
    }

    /** Starts pumping the channel. */
    public static PumpedTransport start(Channel channel, String name) {
        PumpedTransport t = new PumpedTransport(channel, name);
        t.pump.start();
        return t;
    }

    /**
     * Starts pumping a stream pair. {@code closer} closes the underlying socket, which must
     * unblock a read in progress (true for Bluetooth and TCP sockets); null closes the streams.
     */
    public static PumpedTransport ofStreams(final InputStream in, final OutputStream out, final Closeable closer,
            String name) {
        return start(new Channel() {
            @Override
            public int readBlocking(byte[] b) throws IOException {
                return in.read(b);
            }

            @Override
            public void write(byte[] data) throws IOException {
                out.write(data);
                out.flush();
            }

            @Override
            public void close() throws IOException {
                if (closer != null) {
                    closer.close();
                } else {
                    try {
                        in.close();
                    } finally {
                        out.close();
                    }
                }
            }
        }, name);
    }

    private void pumpLoop() {
        byte[] chunk = new byte[1024];
        while (!closed) {
            int n;
            try {
                n = channel.readBlocking(chunk);
            } catch (IOException e) {
                synchronized (lock) {
                    if (!closed) {
                        failure = e;
                    }
                    endOfStream = true;
                    lock.notifyAll();
                }
                return;
            } catch (RuntimeException e) {
                synchronized (lock) {
                    failure = new IOException("transport read failed: " + e, e);
                    endOfStream = true;
                    lock.notifyAll();
                }
                return;
            }
            synchronized (lock) {
                if (n < 0) {
                    endOfStream = true;
                    lock.notifyAll();
                    return;
                }
                if (n > 0) {
                    append(chunk, n);
                    lock.notifyAll();
                }
            }
        }
    }

    /** Called with {@link #lock} held. {@code n} is at most the pump's chunk size, below the cap. */
    private void append(byte[] chunk, int n) {
        int overflow = end - start + n - MAX_BUFFERED;
        if (overflow > 0) {
            start += overflow; // nobody is reading: drop the oldest bytes
        }
        if (end + n > buffer.length) {
            int size = end - start;
            byte[] target = buffer.length >= size + n ? buffer : new byte[Math.max(buffer.length * 2, size + n)];
            System.arraycopy(buffer, start, target, 0, size);
            buffer = target;
            start = 0;
            end = size;
        }
        System.arraycopy(chunk, 0, buffer, end, n);
        end += n;
    }

    @Override
    public void write(byte[] data) throws IOException {
        if (closed) {
            throw new IOException("transport closed");
        }
        channel.write(data);
    }

    @Override
    public int read(byte[] out, long timeoutMillis) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMillis));
        synchronized (lock) {
            while (true) {
                if (closed) {
                    throw new IOException("transport closed");
                }
                if (end > start) {
                    int n = Math.min(out.length, end - start);
                    System.arraycopy(buffer, start, out, 0, n);
                    start += n;
                    if (start == end) {
                        start = 0;
                        end = 0;
                    }
                    return n;
                }
                if (endOfStream) {
                    if (failure != null) {
                        throw failure;
                    }
                    return -1;
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return 0;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(lock, left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            lock.notifyAll();
        }
        try {
            channel.close();
        } finally {
            pump.interrupt();
        }
    }
}
