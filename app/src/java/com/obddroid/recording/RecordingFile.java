package com.obddroid.recording;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import com.google.gson.stream.MalformedJsonException;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.ui.model.ValueKeys;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * OBD-Droid's recording file (docs/ui-spec.md 3.9): a UTF-8 JSON document.
 *
 * <pre>
 * {
 *   "format": "obddroid-recording",
 *   "version": 1,
 *   "startedAt": 1765958400000,
 *   "channels": [
 *     {"key": "01/0C/rpm", "label": "Engine speed", "unit": "rpm", "decimals": 0, "source": "STANDARD"}
 *   ],
 *   "samples": [[0, 0, 812.5], [250, 0, null, "text"]]
 * }
 * </pre>
 *
 * <p>{@code startedAt} is wall-clock milliseconds since the epoch. Each sample is
 * {@code [millis since start, channel index, number or null, optional text]}. Numbers are
 * metric. A channel may carry {@code unitImperial}. Readers refuse other formats and versions.
 * {@code decimals} is a whole number; one outside 0 to {@link Recording.Channel#MAX_DECIMALS} is
 * read as the nearer end of that range, because the samples are still good.
 */
public final class RecordingFile {

    /** The value of the {@code format} member. */
    public static final String FORMAT = "obddroid-recording";
    /** The version this class writes and the only one it reads. */
    public static final int VERSION = 1;

    private RecordingFile() {
    }

    /** Writes a recording to a file, all or nothing: a failed write leaves no file behind. */
    public static void save(Recording recording, File file) throws IOException {
        File part = new File(file.getPath() + ".part");
        boolean done = false;
        try {
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(part))) {
                write(recording, out);
            }
            if (file.exists() && !file.delete()) {
                throw new IOException("cannot replace " + file);
            }
            if (!part.renameTo(file)) {
                throw new IOException("cannot rename " + part + " to " + file);
            }
            done = true;
        } finally {
            if (!done) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    /** Reads a recording file. */
    public static Recording load(File file) throws IOException, RecordingFormatException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            return read(in);
        }
    }

    /** Writes a recording to a stream, which is flushed but not closed. */
    public static void write(Recording recording, OutputStream out) throws IOException {
        Writer w = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        JsonWriter json = new JsonWriter(w);
        json.beginObject();
        json.name("format").value(FORMAT);
        json.name("version").value(VERSION);
        json.name("startedAt").value(recording.startedAtEpochMillis());
        json.name("channels").beginArray();
        for (Recording.Channel c : recording.channels()) {
            json.beginObject();
            json.name("key").value(ValueKeys.format(c.key()));
            json.name("label").value(c.label());
            json.name("unit").value(c.unitMetric());
            if (c.unitImperial() != null) {
                json.name("unitImperial").value(c.unitImperial());
            }
            json.name("decimals").value(c.decimals());
            json.name("source").value(c.source().name());
            json.endObject();
        }
        json.endArray();
        json.name("samples").beginArray();
        for (Recording.Sample s : recording.samples()) {
            json.beginArray();
            json.value(s.offsetMillis());
            json.value(s.channel());
            if (s.hasNumber() && !Double.isInfinite(s.value())) {
                json.value(s.value());
            } else {
                json.nullValue();
            }
            if (s.text() != null) {
                json.value(s.text());
            }
            json.endArray();
        }
        json.endArray();
        json.endObject();
        json.flush();
    }

    /**
     * Reads a recording from a stream, which is not closed.
     *
     * @throws RecordingFormatException if the stream is not a recording of {@link #VERSION}, or its
     *     body is damaged or cut short
     * @throws IOException if the stream cannot be read
     */
    public static Recording read(InputStream in) throws IOException, RecordingFormatException {
        JsonReader json = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
            return readRecording(json);
        } catch (MalformedJsonException | EOFException e) {
            throw new RecordingFormatException("damaged recording file: " + e.getMessage(), e);
        } catch (IllegalStateException | IllegalArgumentException e) {
            // Gson reports a token of the wrong kind as IllegalStateException and a bad number
            // as NumberFormatException (an IllegalArgumentException).
            throw new RecordingFormatException("damaged recording file: " + e.getMessage(), e);
        }
    }

    private static Recording readRecording(JsonReader json) throws IOException, RecordingFormatException {
        String format = null;
        Integer version = null;
        Long startedAt = null;
        List<Recording.Channel> channels = null;
        List<Recording.Sample> samples = null;

        json.beginObject();
        while (json.hasNext()) {
            String name = json.nextName();
            switch (name) {
                case "format":
                    format = json.nextString();
                    if (!FORMAT.equals(format)) {
                        throw new RecordingFormatException("not an OBD-Droid recording: " + format);
                    }
                    break;
                case "version":
                    version = json.nextInt();
                    if (version != VERSION) {
                        throw new RecordingFormatException("unsupported recording version " + version);
                    }
                    break;
                case "startedAt":
                    startedAt = json.nextLong();
                    break;
                case "channels":
                    channels = readChannels(json);
                    break;
                case "samples":
                    samples = readSamples(json);
                    break;
                default:
                    json.skipValue();
                    break;
            }
        }
        json.endObject();
        if (json.peek() != JsonToken.END_DOCUMENT) {
            throw new RecordingFormatException("trailing content after the recording");
        }
        if (format == null) {
            throw new RecordingFormatException("not an OBD-Droid recording: no format");
        }
        if (version == null) {
            throw new RecordingFormatException("recording has no version");
        }
        if (channels == null || samples == null) {
            throw new RecordingFormatException("recording has no " + (channels == null ? "channels" : "samples"));
        }
        Recording.Builder b = new Recording.Builder(startedAt == null ? 0L : startedAt);
        for (Recording.Channel c : channels) {
            if (b.indexOf(c.key()) >= 0) {
                throw new RecordingFormatException("channel listed twice: " + c.key());
            }
            b.channel(c);
        }
        for (Recording.Sample s : samples) {
            if (s.channel() < 0 || s.channel() >= channels.size()) {
                throw new RecordingFormatException("sample names a missing channel: " + s.channel());
            }
            b.sample(s.offsetMillis(), s.channel(), s.value(), s.text());
        }
        return b.build();
    }

    private static List<Recording.Channel> readChannels(JsonReader json)
            throws IOException, RecordingFormatException {
        List<Recording.Channel> out = new ArrayList<>();
        json.beginArray();
        while (json.hasNext()) {
            String key = null;
            String label = null;
            String unit = "";
            String unitImperial = null;
            int decimals = 0;
            ValueDefinition.Source source = ValueDefinition.Source.STANDARD;
            json.beginObject();
            while (json.hasNext()) {
                String name = json.nextName();
                switch (name) {
                    case "key":
                        key = json.nextString();
                        break;
                    case "label":
                        label = optString(json);
                        break;
                    case "unit":
                        unit = optString(json);
                        break;
                    case "unitImperial":
                        unitImperial = optString(json);
                        break;
                    case "decimals":
                        decimals = json.nextInt();
                        break;
                    case "source":
                        source = source(json.nextString());
                        break;
                    default:
                        json.skipValue();
                        break;
                }
            }
            json.endObject();
            ValueKey parsed = ValueKeys.tryParse(key);
            if (parsed == null) {
                throw new RecordingFormatException("channel has no valid key: " + key);
            }
            // The channel keeps decimals within 0 to Recording.Channel.MAX_DECIMALS, whatever the file says.
            out.add(new Recording.Channel(parsed, label, unit, unitImperial, decimals, source));
        }
        json.endArray();
        return out;
    }

    private static List<Recording.Sample> readSamples(JsonReader json)
            throws IOException, RecordingFormatException {
        List<Recording.Sample> out = new ArrayList<>();
        json.beginArray();
        while (json.hasNext()) {
            json.beginArray();
            long offset = json.nextLong();
            int channel = json.nextInt();
            double value = Double.NaN;
            if (json.peek() == JsonToken.NULL) {
                json.nextNull();
            } else {
                value = json.nextDouble();
            }
            String text = null;
            if (json.hasNext()) {
                text = optString(json);
            }
            while (json.hasNext()) {
                json.skipValue();
            }
            json.endArray();
            if (offset < 0) {
                throw new RecordingFormatException("sample has a negative time: " + offset);
            }
            out.add(new Recording.Sample(offset, channel, value, text));
        }
        json.endArray();
        return out;
    }

    private static String optString(JsonReader json) throws IOException {
        if (json.peek() == JsonToken.NULL) {
            json.nextNull();
            return null;
        }
        return json.nextString();
    }

    private static ValueDefinition.Source source(String name) throws RecordingFormatException {
        for (ValueDefinition.Source s : ValueDefinition.Source.values()) {
            if (s.name().equals(name)) {
                return s;
            }
        }
        throw new RecordingFormatException("unknown value source: " + name);
    }
}
