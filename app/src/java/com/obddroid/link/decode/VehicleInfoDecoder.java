package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.Hex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decodes Service 09 replies [J1979 Service 09; spec 4.6, 8].
 *
 * <p>On CAN an ECU answers {@code 49 type count data...} in one (possibly multi-frame)
 * message. On ISO 9141-2, 14230-4 and J1850 it answers several messages
 * {@code 49 type n d d d d}, numbered from 1, each with 4 data bytes; they are ordered by
 * number and joined, and the VIN's leading {@code 00} fill is dropped (vector M09-03).
 */
public final class VehicleInfoDecoder {

    private VehicleInfoDecoder() {
    }

    /**
     * @param infoType the INFOTYPE requested
     * @param messages the reply's messages; only positive {@code 49 infoType} ones are used
     * @param can true for CAN, false for the numbered-message layout, null if the protocol is
     *     unknown (then several messages from one ECU mean the numbered layout)
     * @return one entry per answering ECU, in reply order
     */
    public static List<VehicleInfo> decode(int infoType, List<EcuMessage> messages, Boolean can) {
        Map<Integer, List<int[]>> byEcu = new LinkedHashMap<>();
        for (EcuMessage m : messages) {
            if (m.isMalformed() || m.length() < 3 || m.byteAt(0) != 0x49 || m.byteAt(1) != infoType) {
                continue;
            }
            List<int[]> list = byEcu.get(m.ecu());
            if (list == null) {
                list = new ArrayList<>();
                byEcu.put(m.ecu(), list);
            }
            list.add(m.payload());
        }
        List<VehicleInfo> out = new ArrayList<>();
        for (Map.Entry<Integer, List<int[]>> e : byEcu.entrySet()) {
            out.add(decodeEcu(infoType, e.getKey(), e.getValue(), can));
        }
        return out;
    }

    private static VehicleInfo decodeEcu(int infoType, int ecu, List<int[]> payloads, Boolean can) {
        List<String> items = new ArrayList<>();
        if (infoType % 0x20 == 0) {
            // Supported INFOTYPEs: 49 00 b b b b on CAN, 49 00 01 b b b b with a message number.
            int[] p = payloads.get(0);
            int[] bitmap = p.length >= 7 ? Hex.slice(p, 3, 7) : (p.length >= 6 ? Hex.slice(p, 2, 6) : null);
            if (bitmap == null) {
                return new VehicleInfo(ecu, infoType, Hex.slice(p, 2, p.length), items, new int[0]);
            }
            int[] supported = SupportedPids.fromBitmap(infoType, bitmap);
            for (int s : supported) {
                items.add(Hex.byteHex(s));
            }
            return new VehicleInfo(ecu, infoType, bitmap, items, supported);
        }
        if (infoType <= 0x09 && (infoType & 1) == 1) {
            // Message counts (non-CAN): 49 type count.
            int[] p = payloads.get(0);
            return new VehicleInfo(ecu, infoType, Hex.slice(p, 2, p.length), items, new int[] {p[p.length - 1]});
        }
        boolean numbered = can != null ? !can : payloads.size() > 1;
        List<int[]> ordered = new ArrayList<>(payloads);
        if (numbered) {
            Collections.sort(ordered, new Comparator<int[]>() {
                @Override
                public int compare(int[] a, int[] b) {
                    return Integer.compare(a[2], b[2]);
                }
            });
        }
        List<Integer> joined = new ArrayList<>();
        for (int[] p : ordered) {
            for (int i = 3; i < p.length; i++) {
                joined.add(p[i]);
            }
        }
        int[] data = new int[joined.size()];
        for (int i = 0; i < data.length; i++) {
            data[i] = joined.get(i);
        }
        int[] numbers = new int[0];
        switch (infoType) {
            case VehicleInfo.VIN: {
                int start = 0;
                while (start < data.length && data[start] == 0) {
                    start++;
                }
                items.add(ascii(data, start, data.length));
                break;
            }
            case VehicleInfo.CALIBRATION_ID:
                for (int i = 0; i + 16 <= data.length; i += 16) {
                    items.add(ascii(data, i, i + 16));
                }
                break;
            case VehicleInfo.CVN:
                for (int i = 0; i + 4 <= data.length; i += 4) {
                    StringBuilder sb = new StringBuilder(8);
                    for (int k = i; k < i + 4; k++) {
                        sb.append(Hex.byteHex(data[k]));
                    }
                    items.add(sb.toString());
                }
                break;
            case VehicleInfo.ECU_NAME:
                if (data.length >= 20) {
                    items.add(ascii(data, 0, 4) + "-" + ascii(data, 5, 20));
                } else {
                    items.add(ascii(data, 0, data.length));
                }
                break;
            case VehicleInfo.IPT_SPARK:
            case VehicleInfo.IPT_COMPRESSION:
                numbers = new int[data.length / 2];
                for (int i = 0; i < numbers.length; i++) {
                    numbers[i] = (data[2 * i] << 8) | data[2 * i + 1];
                }
                break;
            default:
                items.add(Hex.format(data));
                break;
        }
        return new VehicleInfo(ecu, infoType, data, items, numbers);
    }

    /** Printable ASCII from {@code data[from..to)}; NUL padding and other bytes dropped. */
    static String ascii(int[] data, int from, int to) {
        StringBuilder sb = new StringBuilder(Math.max(0, to - from));
        for (int i = from; i < to && i < data.length; i++) {
            int b = data[i];
            if (b >= 0x20 && b < 0x7F) {
                sb.append((char) b);
            }
        }
        return sb.toString().trim();
    }
}
