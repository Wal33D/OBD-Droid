package com.obddroid.link;

import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.Vin;
import com.obddroid.link.elm.ElmProtocol;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Service 01 supported PIDs per vehicle, kept for 24 hours so that reconnecting skips the
 * discovery walk (spec 5.1, C5). A vehicle is known by its VIN, or by the adapter when it has
 * none. An entry is dropped when it expires, when the vehicle protocol changes, or when the
 * fresh {@code 01 00} bitmap disagrees with it (another vehicle behind the same adapter).
 *
 * <p>VINs are stored only as a SHA-256 hash. The app supplies a {@link Storage} that survives
 * restarts (for example shared preferences); {@link #memoryStorage()} keeps entries in memory.
 */
public final class SupportedPidCache {

    /** How long an entry stays valid (spec 5.1). */
    public static final long TTL_MILLIS = 24L * 60 * 60 * 1000;

    /** Wall-clock time, so that the 24 hours hold across restarts. */
    public static final Clock WALL_CLOCK = System::currentTimeMillis;

    private static final String VERSION = "1";

    /** Key-value storage for entries. Values are short ASCII strings. */
    public interface Storage {
        /** The stored value, or null. */
        String load(String key);

        void save(String key, String value);

        void remove(String key);
    }

    /** Storage in memory, for one app run. */
    public static Storage memoryStorage() {
        final Map<String, String> map = new HashMap<>();
        return new Storage() {
            @Override
            public synchronized String load(String key) {
                return map.get(key);
            }

            @Override
            public synchronized void save(String key, String value) {
                map.put(key, value);
            }

            @Override
            public synchronized void remove(String key) {
                map.remove(key);
            }
        };
    }

    private final Storage storage;
    private final Clock wallClock;

    /**
     * @param wallClock time in milliseconds that keeps counting across restarts; production uses
     *     {@link #WALL_CLOCK}
     */
    public SupportedPidCache(Storage storage, Clock wallClock) {
        this.storage = storage;
        this.wallClock = wallClock;
    }

    /**
     * The cache key of a vehicle: its VIN (hashed) when the VIN is a well-formed 17-character
     * string, else the adapter; null when neither is known.
     */
    public static String vehicleKey(String vin, String adapterId) {
        if (vin != null) {
            String v = vin.trim().toUpperCase(Locale.ROOT);
            if (v.length() == 17 && Vin.check(v).wellFormed) {
                return "vin:" + sha256(v);
            }
        }
        if (adapterId != null && !adapterId.trim().isEmpty()) {
            return "adapter:" + adapterId.trim();
        }
        return null;
    }

    /**
     * The cached discovery for a vehicle, or null.
     *
     * @param protocol the protocol detected now; an entry for another protocol is dropped
     * @param firstRange the fresh {@code 01 00} answer; an entry that disagrees with it is
     *     dropped. Null skips the check.
     */
    public synchronized SupportedPids lookup(String key, ElmProtocol protocol, SupportedPids firstRange) {
        if (key == null || protocol == null) {
            return null;
        }
        String stored = storage.load(key);
        if (stored == null) {
            return null;
        }
        Entry e = Entry.parse(stored);
        long age = wallClock.nowMillis() - (e == null ? 0 : e.savedAt);
        if (e == null || age < 0 || age >= TTL_MILLIS || e.protocol != protocol
                || (firstRange != null && !agreesOnFirstRange(e.pids, firstRange))) {
            storage.remove(key);
            return null;
        }
        return e.pids;
    }

    /** Stores a complete discovery. */
    public synchronized void store(String key, ElmProtocol protocol, SupportedPids pids) {
        if (key == null || protocol == null || pids == null || pids.isEmpty()) {
            return;
        }
        storage.save(key, Entry.format(protocol, wallClock.nowMillis(), pids));
    }

    public synchronized void invalidate(String key) {
        if (key != null) {
            storage.remove(key);
        }
    }

    /**
     * Every ECU in the fresh answer must be known to the entry with the same PIDs 01–20. An ECU
     * that was slow to answer this time is not a disagreement.
     */
    private static boolean agreesOnFirstRange(SupportedPids cached, SupportedPids fresh) {
        if (fresh.isEmpty()) {
            return true;
        }
        for (int ecu : fresh.sources()) {
            if (!cached.sources().contains(ecu)) {
                return false;
            }
            for (int pid = 0x01; pid <= 0x20; pid++) {
                if (contains(cached.forEcu(ecu), pid) != contains(fresh.forEcu(ecu), pid)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean contains(int[] sorted, int value) {
        return java.util.Arrays.binarySearch(sorted, value) >= 0;
    }

    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }

    /** {@code 1|<protocol code>|<saved at>|<ecu>:<pid hex...>;...}. */
    private static final class Entry {
        final ElmProtocol protocol;
        final long savedAt;
        final SupportedPids pids;

        Entry(ElmProtocol protocol, long savedAt, SupportedPids pids) {
            this.protocol = protocol;
            this.savedAt = savedAt;
            this.pids = pids;
        }

        static String format(ElmProtocol protocol, long savedAt, SupportedPids pids) {
            StringBuilder sb = new StringBuilder();
            sb.append(VERSION).append('|').append(protocol.code()).append('|').append(savedAt).append('|');
            boolean firstEcu = true;
            for (int ecu : pids.sources()) {
                if (!firstEcu) {
                    sb.append(';');
                }
                firstEcu = false;
                sb.append(ecu).append(':');
                for (int pid : pids.forEcu(ecu)) {
                    sb.append(String.format(Locale.ROOT, "%02X", pid));
                }
            }
            return sb.toString();
        }

        static Entry parse(String s) {
            try {
                String[] parts = s.split("\\|", -1);
                if (parts.length != 4 || !VERSION.equals(parts[0]) || parts[1].length() != 1) {
                    return null;
                }
                ElmProtocol protocol = ElmProtocol.fromCode(parts[1].charAt(0));
                long savedAt = Long.parseLong(parts[2]);
                SupportedPids pids = new SupportedPids();
                if (!parts[3].isEmpty()) {
                    for (String ecuPart : parts[3].split(";")) {
                        int colon = ecuPart.indexOf(':');
                        int ecu = Integer.parseInt(ecuPart.substring(0, colon));
                        String hex = ecuPart.substring(colon + 1);
                        if (hex.length() % 2 != 0) {
                            return null;
                        }
                        for (int i = 0; i < hex.length(); i += 2) {
                            pids.set(ecu, Integer.parseInt(hex.substring(i, i + 2), 16));
                        }
                    }
                }
                return protocol == null || pids.isEmpty() ? null : new Entry(protocol, savedAt, pids);
            } catch (RuntimeException e) {
                return null;
            }
        }
    }
}
