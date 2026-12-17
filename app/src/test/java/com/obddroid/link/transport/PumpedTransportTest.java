package com.obddroid.link.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The pump over blocking streams (spec 3.1, 3.4). In-memory pipes only: no socket, no Bluetooth.
 * Reads that must wait use a generous timeout and return as soon as the bytes arrive.
 */
public class PumpedTransportTest {

    private static final long LONG = 5_000;

    /** A channel fed from a queue; an empty array means end of stream, null means fail. */
    private static final class QueueChannel implements PumpedTransport.Channel {
        final BlockingQueue<byte[]> in = new ArrayBlockingQueue<>(16);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final CountDownLatch closed = new CountDownLatch(1);
        final CountDownLatch ended = new CountDownLatch(1);

        @Override
        public int readBlocking(byte[] buffer) throws IOException {
            byte[] next;
            try {
                next = in.take();
            } catch (InterruptedException e) {
                throw new IOException("closed");
            }
            if (next.length == 1 && next[0] == (byte) 0xEE) {
                throw new IOException("socket reset");
            }
            if (next.length == 0) {
                ended.countDown();
                return -1;
            }
            System.arraycopy(next, 0, buffer, 0, next.length);
            return next.length;
        }

        @Override
        public synchronized void write(byte[] data) {
            out.write(data, 0, data.length);
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    private static String read(Transport t, long timeout) throws IOException {
        byte[] b = new byte[64];
        int n = t.read(b, timeout);
        return n <= 0 ? String.valueOf(n) : new String(b, 0, n, StandardCharsets.ISO_8859_1);
    }

    @Test
    public void bytesArriveAndNothingMeansZero() throws Exception {
        QueueChannel ch = new QueueChannel();
        PumpedTransport t = PumpedTransport.start(ch, "test-pump");
        assertEquals("0", read(t, 0));
        ch.in.put("41 0C 1A F8\r\r>".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals("41 0C 1A F8\r\r>", read(t, LONG));
        assertEquals("0", read(t, 0));
        t.write("010C\r".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals("010C\r", ch.out.toString("ISO-8859-1"));
        t.close();
    }

    @Test
    public void endOfStreamComesAfterTheBufferedBytes() throws Exception {
        QueueChannel ch = new QueueChannel();
        PumpedTransport t = PumpedTransport.start(ch, "test-pump");
        ch.in.put("OK\r>".getBytes(StandardCharsets.ISO_8859_1));
        ch.in.put(new byte[0]);
        StringBuilder got = new StringBuilder();
        String r;
        while (!(r = read(t, LONG)).equals("-1")) {
            got.append(r);
        }
        assertEquals("OK\r>", got.toString());
        assertEquals("-1", read(t, 0));
    }

    @Test
    public void readFailureIsRethrownAsLinkLost() throws Exception {
        QueueChannel ch = new QueueChannel();
        PumpedTransport t = PumpedTransport.start(ch, "test-pump");
        ch.in.put(new byte[] {(byte) 0xEE});
        try {
            while (true) {
                if (t.read(new byte[8], LONG) < 0) {
                    fail("end of stream instead of the error");
                }
            }
        } catch (IOException expected) {
            assertEquals("socket reset", expected.getMessage());
        }
    }

    @Test
    public void closeClosesTheChannelAndStopsReads() throws Exception {
        QueueChannel ch = new QueueChannel();
        PumpedTransport t = PumpedTransport.start(ch, "test-pump");
        t.close();
        assertTrue(ch.closed.await(LONG, TimeUnit.MILLISECONDS));
        try {
            t.read(new byte[8], 0);
            fail("read after close");
        } catch (IOException expected) {
            // ok
        }
        try {
            t.write(new byte[] {'\r'});
            fail("write after close");
        } catch (IOException expected) {
            // ok
        }
        t.close(); // twice is fine
    }

    @Test
    public void streamsWork() throws Exception {
        PipedOutputStream adapterSide = new PipedOutputStream();
        PipedInputStream phoneIn = new PipedInputStream(adapterSide);
        ByteArrayOutputStream phoneOut = new ByteArrayOutputStream();
        PumpedTransport t = PumpedTransport.ofStreams(phoneIn, phoneOut, null, "test-pump");
        adapterSide.write("ELM327 v1.5\r\r>".getBytes(StandardCharsets.ISO_8859_1));
        adapterSide.flush();
        StringBuilder got = new StringBuilder();
        while (got.indexOf(">") < 0) {
            got.append(read(t, LONG));
        }
        assertEquals("ELM327 v1.5\r\r>", got.toString());
        t.write("ATZ\r".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals("ATZ\r", phoneOut.toString("ISO-8859-1"));
        adapterSide.close();
        String r;
        while (!(r = read(t, LONG)).equals("-1")) {
            assertTrue("unexpected bytes " + r, r.equals("0"));
        }
        t.close();
    }

    @Test
    public void unreadBytesAreCappedDroppingTheOldest() throws Exception {
        QueueChannel ch = new QueueChannel();
        PumpedTransport t = PumpedTransport.start(ch, "test-pump");
        int chunks = 70;
        for (int i = 0; i < chunks; i++) {
            byte[] chunk = new byte[1000];
            java.util.Arrays.fill(chunk, (byte) ('a' + i % 26));
            ch.in.put(chunk);
        }
        ch.in.put(new byte[0]);
        assertTrue(ch.ended.await(LONG, TimeUnit.MILLISECONDS)); // everything pumped, nothing read
        ByteArrayOutputStream kept = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while ((n = t.read(b, LONG)) >= 0) {
            kept.write(b, 0, n);
        }
        byte[] all = kept.toByteArray();
        assertEquals(PumpedTransport.MAX_BUFFERED, all.length);
        int firstKept = chunks * 1000 - PumpedTransport.MAX_BUFFERED;
        assertEquals((byte) ('a' + (firstKept / 1000) % 26), all[0]);
        assertEquals((byte) ('a' + (chunks - 1) % 26), all[all.length - 1]);
    }
}
