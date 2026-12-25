package com.obddroid.link;

import static com.obddroid.link.TestSupport.client;
import static com.obddroid.link.TestSupport.expectAdapterInit;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.transport.ScriptedTransport;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Supported-PID cache per vehicle for 24 h, dropped on protocol change (spec 5.1). */
public class SupportedPidCacheTest {

    private static final String VIN = "1HGBH41JXMN109186";
    private static final String VIN_HEADERS_OFF =
            "014\r0: 49 02 01 31 48 47\r1: 42 48 34 31 4A 58 4D\r2: 4E 31 30 39 31 38 36\r\r>";

    private final VirtualClock wall = new VirtualClock(1_700_000_000_000L);
    private final Map<String, String> saved = new HashMap<>();
    private final SupportedPidCache.Storage storage = new SupportedPidCache.Storage() {
        @Override
        public String load(String key) {
            return saved.get(key);
        }

        @Override
        public void save(String key, String value) {
            saved.put(key, value);
        }

        @Override
        public void remove(String key) {
            saved.remove(key);
        }
    };
    private final SupportedPidCache cache = new SupportedPidCache(storage, wall);

    private static SupportedPids pids(int ecu, int base, int... bitmap) {
        SupportedPids sp = new SupportedPids();
        sp.add(ecu, base, bitmap);
        return sp;
    }

    @Test
    public void keyIsTheHashedVinElseTheAdapter() {
        String key = SupportedPidCache.vehicleKey(VIN, "bt:00:11");
        assertTrue(key, key.startsWith("vin:"));
        assertFalse("VIN stored in clear", key.contains(VIN));
        assertEquals(key, SupportedPidCache.vehicleKey(" " + VIN.toLowerCase(java.util.Locale.ROOT) + " ", null));
        assertEquals("adapter:bt:00:11", SupportedPidCache.vehicleKey("not a vin", "bt:00:11"));
        assertEquals("adapter:bt:00:11", SupportedPidCache.vehicleKey(null, "bt:00:11"));
        assertNull(SupportedPidCache.vehicleKey(null, " "));
    }

    @Test
    public void storedDiscoveryComesBackForTheSameProtocolWithin24Hours() {
        SupportedPids sp = pids(0x7E8, 0x00, 0xBE, 0x3E, 0xB8, 0x11);
        sp.add(0x7E8, 0x20, new int[] {0x80, 0x01, 0xA0, 0x01});
        sp.add(0x7E9, 0x00, new int[] {0x98, 0x18, 0x00, 0x00});
        cache.store("k", ElmProtocol.fromCode('6'), sp);

        wall.advance(SupportedPidCache.TTL_MILLIS - 1);
        SupportedPids back = cache.lookup("k", ElmProtocol.fromCode('6'), null);
        assertNotNull(back);
        assertArrayEquals(sp.forEcu(0x7E8), back.forEcu(0x7E8));
        assertArrayEquals(sp.forEcu(0x7E9), back.forEcu(0x7E9));
        assertEquals(sp.ecus(), back.ecus());
    }

    @Test
    public void entryExpiresAfter24Hours() {
        cache.store("k", ElmProtocol.fromCode('6'), pids(EcuMessage.UNKNOWN_ECU, 0x00, 0xBE, 0x3E, 0xB8, 0x10));
        wall.advance(SupportedPidCache.TTL_MILLIS);
        assertNull(cache.lookup("k", ElmProtocol.fromCode('6'), null));
        assertTrue("expired entry removed", saved.isEmpty());
    }

    @Test
    public void protocolChangeInvalidates() {
        cache.store("k", ElmProtocol.fromCode('6'), pids(EcuMessage.UNKNOWN_ECU, 0x00, 0xBE, 0x3E, 0xB8, 0x10));
        assertNull(cache.lookup("k", ElmProtocol.fromCode('3'), null));
        assertNull("stays invalid", cache.lookup("k", ElmProtocol.fromCode('6'), null));
    }

    @Test
    public void disagreeingFirstRangeInvalidates() {
        SupportedPids sp = pids(EcuMessage.UNKNOWN_ECU, 0x00, 0xBE, 0x3E, 0xB8, 0x11);
        sp.add(EcuMessage.UNKNOWN_ECU, 0x20, new int[] {0x80, 0, 0, 0});
        cache.store("k", ElmProtocol.fromCode('6'), sp);
        assertNotNull(cache.lookup("k", ElmProtocol.fromCode('6'),
                pids(EcuMessage.UNKNOWN_ECU, 0x00, 0xBE, 0x3E, 0xB8, 0x11)));
        assertNull(cache.lookup("k", ElmProtocol.fromCode('6'),
                pids(EcuMessage.UNKNOWN_ECU, 0x00, 0xBE, 0x3E, 0xB8, 0x13)));
    }

    @Test
    public void slowEcuMissingFromTheFreshAnswerIsNoDisagreement() {
        SupportedPids sp = pids(0x7E8, 0x00, 0xBE, 0x3E, 0xB8, 0x10);
        sp.add(0x7E9, 0x00, new int[] {0x98, 0x18, 0x00, 0x00});
        cache.store("k", ElmProtocol.fromCode('6'), sp);
        assertNotNull(cache.lookup("k", ElmProtocol.fromCode('6'), pids(0x7E8, 0x00, 0xBE, 0x3E, 0xB8, 0x10)));
        assertNull("an unknown ECU answered", cache.lookup("k", ElmProtocol.fromCode('6'),
                pids(0x7EA, 0x00, 0xBE, 0x3E, 0xB8, 0x10)));
    }

    @Test
    public void corruptEntryIsDropped() {
        saved.put("k", "1|6|notanumber|-1:01");
        assertNull(cache.lookup("k", ElmProtocol.fromCode('6'), null));
        saved.put("k", "9|6|0|-1:01");
        assertNull(cache.lookup("k", ElmProtocol.fromCode('6'), null));
        assertTrue(saved.isEmpty());
    }

    // ---- with the client ---------------------------------------------------------------------

    private ObdClient connect(ScriptedTransport t, boolean readVin, String... afterDetect) {
        expectAdapterInit(t)
                .expect("0100", "SEARCHING...\r41 00 BE 3E B8 11\r\r>")
                .expect("ATDPN", "A6\r\r>");
        for (int i = 0; i + 1 < afterDetect.length; i += 2) {
            t.expect(afterDetect[i], afterDetect[i + 1]);
        }
        ObdClient c = client(t, LinkOptions.builder().readVinAtInit(readVin).build());
        c.useSupportedPidCache(cache, "bt:00:11:22:33:44:55");
        InitResult r = c.initialize();
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        assertEquals(0, t.remainingExpectations());
        return c;
    }

    @Test
    public void reconnectSkipsTheDiscoveryWalk() {
        ObdClient first = connect(TestSupport.transport(), false,
                "0120", "41 20 80 01 A0 01\r\r>",
                "0140", "41 40 00 00 00 00\r\r>",
                "ATH1", "OK\r\r>", "0100", "7E8 06 41 00 BE 3E B8 11\r\r>", "ATH0", "OK\r\r>");
        assertEquals(1, saved.size());
        assertTrue(saved.keySet().iterator().next().startsWith("adapter:bt:"));

        ScriptedTransport t2 = TestSupport.transport();
        ObdClient second = connect(t2, false, // no 0120, no 0140
                "ATH1", "OK\r\r>", "0100", "7E8 06 41 00 BE 3E B8 11\r\r>", "ATH0", "OK\r\r>");
        assertArrayEquals(first.supportedPids().all(), second.supportedPids().all());
        assertTrue(second.supportedPids().isSupported(0x21));
        assertFalse(t2.sent().contains("0120"));
    }

    @Test
    public void withAVinTheVinIsReadFirstAndKeysTheEntry() {
        connect(TestSupport.transport(), true,
                "0902", VIN_HEADERS_OFF,
                "0120", "41 20 80 01 A0 01\r\r>",
                "0140", "41 40 00 00 00 00\r\r>",
                "ATH1", "OK\r\r>", "0100", "7E8 06 41 00 BE 3E B8 11\r\r>", "ATH0", "OK\r\r>");
        String key = saved.keySet().iterator().next();
        assertEquals(SupportedPidCache.vehicleKey(VIN, null), key);

        ScriptedTransport t2 = TestSupport.transport();
        ObdClient second = connect(t2, true, "0902", VIN_HEADERS_OFF,
                "ATH1", "OK\r\r>", "0100", "7E8 06 41 00 BE 3E B8 11\r\r>", "ATH0", "OK\r\r>");
        List<String> sent = t2.sent();
        assertEquals("0902", sent.get(sent.size() - 4)); // then the ECU addresses
        assertNotNull(second.cachedVin());
    }

    @Test
    public void incompleteDiscoveryIsNotCached() {
        connect(TestSupport.transport(), false,
                "0120", "NO DATA\r\r>");
        assertTrue(saved.isEmpty());
    }

    @Test
    public void withoutACacheNothingChanges() {
        ScriptedTransport t = TestSupport.transport();
        expectAdapterInit(t)
                .expect("0100", "SEARCHING...\r41 00 BE 3E B8 11\r\r>")
                .expect("ATDPN", "A6\r\r>")
                .expect("0120", "41 20 80 01 A0 01\r\r>")
                .expect("0140", "41 40 00 00 00 00\r\r>")
                .expect("ATH1", "OK\r\r>").expect("0100", "7E8 06 41 00 BE 3E B8 11\r\r>").expect("ATH0", "OK\r\r>")
                .expect("0902", VIN_HEADERS_OFF);
        assertTrue(client(t, LinkOptions.defaults()).initialize().vehicleConnected());
        assertEquals(0, t.remainingExpectations());
    }
}
