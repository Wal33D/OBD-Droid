package com.obddroid.link.elm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the data lines of one adapter reply into complete per-ECU messages (spec 4.5, 4.6).
 *
 * <p><b>Headers off.</b> Each line is one message, except the ELM327's multi-line CAN form:
 * a 3-digit byte-count line, then lines {@code 0:}, {@code 1:}, ... {@code F:}, {@code 0:}
 * (the index wraps). Those are joined in index order and cut to the byte count.
 *
 * <p><b>Headers on, CAN</b> [ISO 15765-2, 15765-4]. Each line is an ID (3 hex digits, or 4
 * bytes {@code 18 DA F1 xx}), a PCI byte and data. Single frames {@code 0L}, first frames
 * {@code 1L LL} and consecutive frames {@code 2n} are reassembled per ECU address, so
 * frames of different ECUs may interleave (quirk Q-12). A missing or repeated sequence
 * number, or a frame shorter than its length byte, makes that ECU's message malformed and
 * leaves the other ECUs alone. Flow-control frames {@code 3x} are ignored.
 *
 * <p><b>Headers on, K-line and J1850</b> [ISO 9141-2, 14230-4, J1850]. Three header bytes
 * (the ECU address is the third), data, and a final check byte. On ISO 9141-2 and 14230-4
 * the check byte is the sum of the other bytes mod 256 and is verified; on J1850 it is a CRC
 * and is only dropped.
 *
 * <p>Nothing here throws on bad input: bad lines become malformed messages.
 */
public final class FrameAssembler {

    private FrameAssembler() {
    }

    public static List<EcuMessage> assemble(List<String> lines, boolean headersOn, ElmProtocol protocol) {
        if (!headersOn) {
            return plain(lines);
        }
        ElmProtocol.Family family = protocol == null ? ElmProtocol.Family.NONE : protocol.family();
        if (family == ElmProtocol.Family.NONE) {
            family = guessFamily(lines);
        }
        switch (family) {
            case CAN_11:
            case CAN_29:
                return can(lines, family == ElmProtocol.Family.CAN_29);
            case K_LINE:
                return kLine(lines, protocol != null && protocol.isKLine());
            default:
                return kLine(lines, false);
        }
    }

    // ---- headers off -------------------------------------------------------------------

    private static List<EcuMessage> plain(List<String> lines) {
        List<EcuMessage> out = new ArrayList<>();
        int i = 0;
        while (i < lines.size()) {
            String c = Hex.compact(lines.get(i));
            if (isByteCount(c) && i + 1 < lines.size() && isIndexed(Hex.compact(lines.get(i + 1)))) {
                int total = Integer.parseInt(c, 16);
                List<Integer> buffer = new ArrayList<>();
                int expected = 0;
                String problem = null;
                i++;
                while (i < lines.size() && isIndexed(Hex.compact(lines.get(i)))) {
                    String line = Hex.compact(lines.get(i));
                    int index = Character.digit(line.charAt(0), 16);
                    int[] bytes = Hex.parseBytes(line.substring(2));
                    if (problem == null) {
                        if (bytes == null) {
                            problem = "frame line is not hex: " + line;
                        } else if (index != expected) {
                            problem = "frame index " + index + " where " + expected + " was expected";
                        } else {
                            for (int b : bytes) {
                                buffer.add(b);
                            }
                        }
                    }
                    expected = (expected + 1) & 0xF;
                    i++;
                }
                if (problem != null) {
                    out.add(EcuMessage.malformed(EcuMessage.UNKNOWN_ECU, problem));
                } else if (buffer.size() < total) {
                    out.add(EcuMessage.malformed(EcuMessage.UNKNOWN_ECU,
                            "multi-line reply has " + buffer.size() + " of " + total + " bytes"));
                } else {
                    out.add(EcuMessage.of(EcuMessage.UNKNOWN_ECU, toArray(buffer, total)));
                }
                continue;
            }
            if (isIndexed(c)) {
                out.add(EcuMessage.malformed(EcuMessage.UNKNOWN_ECU, "frame line without byte count: " + c));
            } else {
                int[] bytes = Hex.parseBytes(c);
                out.add(bytes == null
                        ? EcuMessage.malformed(EcuMessage.UNKNOWN_ECU, "not hex: " + c)
                        : EcuMessage.of(EcuMessage.UNKNOWN_ECU, bytes));
            }
            i++;
        }
        return out;
    }

    private static boolean isByteCount(String c) {
        return c.length() == 3 && Hex.isHex(c);
    }

    private static boolean isIndexed(String c) {
        return c.length() >= 2 && Hex.isHexDigit(c.charAt(0)) && c.charAt(1) == ':';
    }

    // ---- headers on: CAN -----------------------------------------------------------------

    private static final class Partial {
        final int total;
        final List<Integer> data = new ArrayList<>();
        int nextSequence = 1;

        Partial(int total) {
            this.total = total;
        }
    }

    private static List<EcuMessage> can(List<String> lines, boolean extended) {
        List<EcuMessage> out = new ArrayList<>();
        Map<Integer, Partial> partials = new LinkedHashMap<>();
        Set<Integer> broken = new HashSet<>();
        int headerDigits = extended ? 8 : 3;
        for (String line : lines) {
            String c = Hex.compact(line);
            if (c.length() < headerDigits + 2 || !Hex.isHex(c)) {
                out.add(EcuMessage.malformed(EcuMessage.UNKNOWN_ECU, "not a CAN frame: " + c));
                continue;
            }
            int id = (int) Long.parseLong(c.substring(0, headerDigits), 16);
            int ecu = extended ? (id & 0xFF) : id;
            int[] rest = Hex.parseBytes(c.substring(headerDigits));
            if (rest == null) {
                out.add(EcuMessage.malformed(ecu, "odd number of digits: " + c));
                continue;
            }
            int pci = rest[0];
            switch (pci >> 4) {
                case 0: {
                    int length = pci & 0x0F;
                    if (length == 0 || rest.length - 1 < length) {
                        out.add(EcuMessage.malformed(ecu, "single frame shorter than its length byte"));
                    } else {
                        out.add(EcuMessage.of(ecu, Hex.slice(rest, 1, 1 + length)));
                    }
                    break;
                }
                case 1: {
                    if (rest.length < 2) {
                        out.add(EcuMessage.malformed(ecu, "first frame without length"));
                        break;
                    }
                    Partial previous = partials.remove(ecu);
                    if (previous != null) {
                        out.add(EcuMessage.malformed(ecu, "new first frame before the last message was complete"));
                    }
                    broken.remove(ecu);
                    Partial p = new Partial(((pci & 0x0F) << 8) | rest[1]);
                    append(p, rest, 2);
                    if (p.data.size() >= p.total) {
                        out.add(EcuMessage.of(ecu, toArray(p.data, p.total)));
                    } else {
                        partials.put(ecu, p);
                    }
                    break;
                }
                case 2: {
                    int sequence = pci & 0x0F;
                    Partial p = partials.get(ecu);
                    if (p == null) {
                        if (broken.add(ecu)) {
                            out.add(EcuMessage.malformed(ecu, "consecutive frame without first frame"));
                        }
                        break;
                    }
                    if (sequence != p.nextSequence) {
                        partials.remove(ecu);
                        broken.add(ecu);
                        out.add(EcuMessage.malformed(ecu, "frame sequence " + sequence
                                + " where " + p.nextSequence + " was expected (missing or duplicate frame)"));
                        break;
                    }
                    p.nextSequence = (p.nextSequence + 1) & 0x0F;
                    append(p, rest, 1);
                    if (p.data.size() >= p.total) {
                        partials.remove(ecu);
                        out.add(EcuMessage.of(ecu, toArray(p.data, p.total)));
                    }
                    break;
                }
                case 3:
                    break; // flow control: sent by the adapter itself, never part of the data
                default:
                    out.add(EcuMessage.malformed(ecu, "unknown PCI byte " + Hex.byteHex(pci)));
                    break;
            }
        }
        for (Map.Entry<Integer, Partial> e : partials.entrySet()) {
            out.add(EcuMessage.malformed(e.getKey(), "multi-frame message incomplete: "
                    + e.getValue().data.size() + " of " + e.getValue().total + " bytes"));
        }
        return out;
    }

    private static void append(Partial p, int[] bytes, int from) {
        for (int i = from; i < bytes.length; i++) {
            p.data.add(bytes[i]);
        }
    }

    // ---- headers on: K-line and J1850 ------------------------------------------------------

    private static List<EcuMessage> kLine(List<String> lines, boolean verifySum) {
        List<EcuMessage> out = new ArrayList<>();
        for (String line : lines) {
            int[] bytes = Hex.parseBytes(line);
            if (bytes == null || bytes.length < 5) {
                out.add(EcuMessage.malformed(bytes != null && bytes.length >= 3 ? bytes[2] : EcuMessage.UNKNOWN_ECU,
                        "not a headed K-line/J1850 message: " + line));
                continue;
            }
            int ecu = bytes[2];
            int check = bytes[bytes.length - 1];
            if (verifySum) {
                int sum = 0;
                for (int i = 0; i < bytes.length - 1; i++) {
                    sum += bytes[i];
                }
                if ((sum & 0xFF) != check) {
                    out.add(EcuMessage.malformed(ecu, "checksum " + Hex.byteHex(check)
                            + " where " + Hex.byteHex(sum) + " was computed"));
                    continue;
                }
            }
            out.add(EcuMessage.of(ecu, Hex.slice(bytes, 3, bytes.length - 1)));
        }
        return out;
    }

    private static ElmProtocol.Family guessFamily(List<String> lines) {
        if (lines.isEmpty()) {
            return ElmProtocol.Family.NONE;
        }
        String first = lines.get(0).trim();
        String[] tokens = first.split("\\s+");
        if (tokens.length > 1) {
            if (tokens[0].length() == 3) {
                return ElmProtocol.Family.CAN_11;
            }
            if (tokens.length > 5 && tokens[0].equals("18")
                    && (tokens[1].equalsIgnoreCase("DA") || tokens[1].equalsIgnoreCase("DB"))) {
                return ElmProtocol.Family.CAN_29;
            }
            return ElmProtocol.Family.NONE;
        }
        String c = Hex.compact(first);
        if (c.length() % 2 == 1) {
            return ElmProtocol.Family.CAN_11;
        }
        if (c.startsWith("18DA") || c.startsWith("18DB")) {
            return ElmProtocol.Family.CAN_29;
        }
        return ElmProtocol.Family.NONE;
    }

    private static int[] toArray(List<Integer> list, int length) {
        int n = Math.min(length, list.size());
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = list.get(i);
        }
        return out;
    }
}
