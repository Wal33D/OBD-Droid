package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Supported PIDs (or MIDs, TIDs, INFOTYPEs) from the bitmaps at 00, 20, 40 ... E0, kept per
 * ECU (spec 5.1). The most significant bit of the first bitmap byte is {@code base + 1}; the
 * least significant bit of the fourth byte is {@code base + 0x20}.
 *
 * <p>Bitmaps read with headers off are kept under {@link EcuMessage#UNKNOWN_ECU}, all ECUs
 * together. The addresses of the ECUs can be learned apart from them ({@link #addEcus}, spec 4.5).
 */
public final class SupportedPids {

    private final Map<Integer, BitSet> perEcu = new LinkedHashMap<>();
    /** Addresses learned without their numbers. */
    private final Set<Integer> addresses = new LinkedHashSet<>();

    /** The numbers a 4-byte bitmap marks as supported, ascending. */
    public static int[] fromBitmap(int base, int[] bitmap) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            int b = bitmap[i / 8];
            if ((b & (0x80 >> (i % 8))) != 0) {
                out.add(base + 1 + i);
            }
        }
        int[] result = new int[out.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = out.get(i);
        }
        return result;
    }

    /** Records one ECU's bitmap for the range after {@code base}. */
    public synchronized void add(int ecu, int base, int[] bitmap) {
        BitSet bits = perEcu.get(ecu);
        if (bits == null) {
            bits = new BitSet(256);
            perEcu.put(ecu, bits);
        }
        for (int pid : fromBitmap(base, bitmap)) {
            bits.set(pid);
        }
    }

    /** Marks one number as supported by an ECU; used to restore a cached discovery (spec 5.1). */
    public synchronized void set(int ecu, int number) {
        if (number < 0 || number > 0xFF) {
            throw new IllegalArgumentException("number out of range: " + number);
        }
        BitSet bits = perEcu.get(ecu);
        if (bits == null) {
            bits = new BitSet(256);
            perEcu.put(ecu, bits);
        }
        bits.set(number);
    }

    /** Records addresses of ECUs that answer; which numbers each of them supports stays unknown. */
    public synchronized void addEcus(Set<Integer> ecus) {
        addresses.addAll(ecus);
        addresses.remove(EcuMessage.UNKNOWN_ECU);
    }

    /** True if any ECU supports the number (the union drives the PID list). */
    public synchronized boolean isSupported(int pid) {
        for (BitSet bits : perEcu.values()) {
            if (bits.get(pid)) {
                return true;
            }
        }
        return false;
    }

    /** The union over all ECUs, ascending. */
    public synchronized int[] all() {
        BitSet union = new BitSet(256);
        for (BitSet bits : perEcu.values()) {
            union.or(bits);
        }
        return toArray(union);
    }

    /**
     * The numbers read from one of the {@link #sources()}, ascending. Empty for any other ECU,
     * also for one in {@link #ecus()} of which only the address is known.
     */
    public synchronized int[] forEcu(int ecu) {
        BitSet bits = perEcu.get(ecu);
        return bits == null ? new int[0] : toArray(bits);
    }

    /**
     * The known ECU addresses; empty when none is known. Never holds
     * {@link EcuMessage#UNKNOWN_ECU}.
     */
    public synchronized Set<Integer> ecus() {
        Set<Integer> known = new LinkedHashSet<>(perEcu.keySet());
        known.remove(EcuMessage.UNKNOWN_ECU);
        known.addAll(addresses);
        return Collections.unmodifiableSet(known);
    }

    /**
     * What {@link #forEcu} has numbers for: the ECUs whose bitmaps were read with headers on, and
     * {@link EcuMessage#UNKNOWN_ECU} for those read with headers off.
     */
    public synchronized Set<Integer> sources() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(perEcu.keySet()));
    }

    public synchronized boolean isEmpty() {
        return perEcu.isEmpty();
    }

    private static int[] toArray(BitSet bits) {
        int[] out = new int[bits.cardinality()];
        int k = 0;
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            out[k++] = i;
        }
        return out;
    }
}
