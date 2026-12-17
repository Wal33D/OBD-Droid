package com.obddroid.link.decode;

import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.Hex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Decodes Service 01 and 02 replies with a {@link PidTable} (spec 5, 5.3, 6). Service 02 uses
 * exactly the same formulas as Service 01.
 */
public final class PidDecoder {

    private final PidTable table;

    public PidDecoder(PidTable table) {
        this.table = table;
    }

    public PidTable table() {
        return table;
    }

    /** Decoded values of one message, or why it could not be decoded. */
    public static final class Result {
        private final List<DecodedValue> values;
        private final String malformedReason;

        Result(List<DecodedValue> values, String malformedReason) {
            this.values = Collections.unmodifiableList(values);
            this.malformedReason = malformedReason;
        }

        public List<DecodedValue> values() {
            return values;
        }

        public boolean isMalformed() {
            return malformedReason != null;
        }

        public String malformedReason() {
            return malformedReason;
        }

        /** The first value of a PID and field, or null. */
        public DecodedValue find(int pid, String field) {
            for (DecodedValue v : values) {
                if (v.pid() == pid && v.field().equals(field)) {
                    return v;
                }
            }
            return null;
        }
    }

    /**
     * Decodes the data bytes of one PID.
     *
     * @param data the bytes after {@code 41 pid} (or {@code 42 pid frame}); may be shorter than
     *     the PID's length, in which case only the fields that fit are decoded
     */
    public List<DecodedValue> decodePid(int service, int pid, int frame, int[] data, int ecu) {
        List<DecodedValue> out = new ArrayList<>();
        PidDefinition def = table.definition(pid);
        if (def == null) {
            out.add(new DecodedValue(service, pid, DecodedValue.RAW_FIELD, String.format(java.util.Locale.ROOT, "PID %02X", pid), "", 0,
                    Double.NaN, Hex.format(data), null, ecu, frame, data.clone()));
            return out;
        }
        for (PidField f : def.fields()) {
            if (f.offset() + f.length() > data.length) {
                continue;
            }
            out.add(decodeField(service, f, data, ecu, frame));
        }
        return out;
    }

    private DecodedValue decodeField(int service, PidField f, int[] data, int ecu, int frame) {
        int[] bytes = Hex.slice(data, f.offset(), f.offset() + f.length());
        long raw = f.raw(data);
        double value = Double.NaN;
        String text = null;
        Object detail = null;
        switch (f.kind()) {
            case LINEAR:
                if (f.notAvailableRaw() >= 0 && raw == f.notAvailableRaw()) {
                    text = null; // not available: no number, no text
                } else {
                    value = f.scale(raw);
                }
                break;
            case BITMAP: {
                int[] pids = SupportedPids.fromBitmap(f.pid(), bytes);
                detail = pids;
                StringBuilder sb = new StringBuilder();
                for (int p : pids) {
                    if (sb.length() > 0) {
                        sb.append(", ");
                    }
                    sb.append(Hex.byteHex(p));
                }
                text = sb.toString();
                break;
            }
            case MONITOR: {
                MonitorStatus status = MonitorStatus.decode(bytes, f.pid() == 0x41);
                detail = status;
                text = status.toString();
                break;
            }
            case DTC:
                if (raw == 0) {
                    text = "none";
                } else {
                    Dtc dtc = new Dtc(DtcDecoder.code(bytes[0], bytes[1]), ecu, Dtc.Kind.FREEZE_FRAME);
                    detail = dtc;
                    text = dtc.code();
                }
                break;
            case BITS: {
                value = raw;
                String bits = Long.toBinaryString(raw);
                StringBuilder sb = new StringBuilder();
                for (int i = bits.length(); i < 8 * f.length(); i++) {
                    sb.append('0');
                }
                text = sb.append(bits).toString();
                break;
            }
            case ENUM:
                value = raw;
                text = table.enumLabel(f.enumSet(), (int) raw);
                break;
            default:
                break;
        }
        return new DecodedValue(service, f.pid(), f.key(), f.name(), f.unit(), f.decimals(), value, text, detail,
                ecu, frame, bytes);
    }

    /**
     * Decodes a positive Service 01 message {@code 41 pid data [pid data ...]}. On CAN one
     * message may carry up to six PIDs (vector M01-46); each PID's length comes from the
     * table. A PID not in the table ends the walk: its bytes, and anything after them, are
     * reported raw.
     */
    public Result decodeService01(EcuMessage message) {
        int[] p = message.payload();
        List<DecodedValue> out = new ArrayList<>();
        if (p.length < 2 || p[0] != 0x41) {
            return new Result(out, "not a Service 01 reply: " + Hex.format(p));
        }
        int i = 1;
        while (i < p.length) {
            int pid = p[i];
            int length = table.dataLength(pid);
            int available = p.length - i - 1;
            if (length < 0) {
                out.addAll(decodePid(0x01, pid, -1, Hex.slice(p, i + 1, p.length), message.ecu()));
                break;
            }
            int take = Math.min(length, available);
            List<DecodedValue> values = decodePid(0x01, pid, -1, Hex.slice(p, i + 1, i + 1 + take), message.ecu());
            if (values.isEmpty()) {
                return new Result(out, String.format(java.util.Locale.ROOT, "PID %02X needs %d bytes, reply has %d", pid, length, available));
            }
            out.addAll(values);
            i += 1 + take;
        }
        return new Result(out, null);
    }

    /**
     * Decodes a positive Service 02 message (spec 5.3). The standard layout is
     * {@code 42 pid frame data}; the obdsim simulator omits the frame byte ({@code 42 pid data},
     * quirk Q-13). Both are accepted by length: 2 + data length means no frame byte, 3 + data
     * length means byte 3 is the frame; anything else is malformed.
     *
     * @param requestedFrame the frame asked for, used when the reply has no frame byte
     */
    public Result decodeService02(EcuMessage message, int requestedFrame) {
        int[] p = message.payload();
        List<DecodedValue> out = new ArrayList<>();
        if (p.length < 2 || p[0] != 0x42) {
            return new Result(out, "not a Service 02 reply: " + Hex.format(p));
        }
        int pid = p[1];
        int length = table.dataLength(pid);
        if (length < 0) {
            if (p.length < 4) {
                return new Result(out, "Service 02 reply too short: " + Hex.format(p));
            }
            out.addAll(decodePid(0x02, pid, p[2], Hex.slice(p, 3, p.length), message.ecu()));
            return new Result(out, null);
        }
        int frame;
        int[] data;
        if (p.length == 2 + length) {
            frame = requestedFrame;
            data = Hex.slice(p, 2, p.length);
        } else if (p.length == 3 + length) {
            frame = p[2];
            data = Hex.slice(p, 3, p.length);
        } else {
            return new Result(out, String.format(java.util.Locale.ROOT, "Service 02 PID %02X: %d bytes, expected %d or %d",
                    pid, p.length, 2 + length, 3 + length));
        }
        out.addAll(decodePid(0x02, pid, frame, data, message.ecu()));
        return new Result(out, null);
    }
}
