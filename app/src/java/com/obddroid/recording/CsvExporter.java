package com.obddroid.recording;

import com.obddroid.link.decode.Units;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Writes a {@link Recording} as CSV (docs/ui-spec.md 3.9), honouring the {@link CsvFormat}.
 *
 * <p>The first line is the header: {@code time [s]}, then one column per channel as
 * {@code label [unit]} (just the label when there is no unit). Then one line per moment that
 * has samples, in time order: the time in seconds since the start, then each channel's value
 * at that moment, or an empty field when the channel has none then or it was not available.
 * Numbers use a dot as decimal separator in every locale, with the channel's decimals; values
 * are converted to the chosen unit system. Header and text values are text fields
 * ({@link CsvFormat#textField}).
 *
 * <p>This class does the work on the calling thread; {@link CsvExportJob} runs it in the
 * background.
 */
public final class CsvExporter {

    /** Hears how far the export is. */
    public interface Progress {
        /** {@code done} of {@code total} lines written; called now and then and at the end. */
        void onProgress(int done, int total);
    }

    /** Asked between lines whether to stop. */
    public interface Cancel {
        boolean isCancelled();
    }

    /** The export was cancelled. */
    public static final class CancelledException extends Exception {
        public CancelledException() {
            super("export cancelled");
        }
    }

    /** Progress is reported every this many lines. */
    static final int PROGRESS_EVERY = 200;

    private CsvExporter() {
    }

    /**
     * Writes the CSV to a file, all or nothing: the text goes to a {@code .part} file that is
     * renamed when complete, and removed when the export fails or is cancelled.
     */
    public static void export(Recording recording, CsvFormat format, Units.UnitSystem units, File target,
            Progress progress, Cancel cancel) throws IOException, CancelledException {
        File part = new File(target.getPath() + ".part");
        boolean done = false;
        try {
            try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(part),
                    StandardCharsets.UTF_8))) {
                write(recording, format, units, w, progress, cancel);
            }
            if (target.exists() && !target.delete()) {
                throw new IOException("cannot replace " + target);
            }
            if (!part.renameTo(target)) {
                throw new IOException("cannot rename " + part + " to " + target);
            }
            done = true;
        } finally {
            if (!done) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    /** Writes the CSV to a writer, which is flushed but not closed. */
    public static void write(Recording recording, CsvFormat format, Units.UnitSystem units, Writer out,
            Progress progress, Cancel cancel) throws IOException, CancelledException {
        List<Recording.Channel> channels = recording.channels();
        List<Recording.Sample> samples = recording.samplesInTimeOrder();
        String sep = String.valueOf(format.fieldSeparator().character);
        String eol = format.lineSeparator().text;
        int total = countMoments(samples);

        StringBuilder line = new StringBuilder();
        line.append(format.textField("time [s]"));
        for (Recording.Channel c : channels) {
            line.append(sep).append(format.textField(header(c, units)));
        }
        out.write(line.append(eol).toString());

        String[] cells = new String[channels.size()];
        int done = 0;
        int i = 0;
        while (i < samples.size()) {
            if (cancel != null && cancel.isCancelled()) {
                throw new CancelledException();
            }
            long at = samples.get(i).offsetMillis();
            java.util.Arrays.fill(cells, "");
            while (i < samples.size() && samples.get(i).offsetMillis() == at) {
                Recording.Sample s = samples.get(i);
                cells[s.channel()] = cell(channels.get(s.channel()), s, format, units);
                i++;
            }
            line.setLength(0);
            line.append(String.format(Locale.ROOT, "%.3f", at / 1000.0));
            for (String cell : cells) {
                line.append(sep).append(cell);
            }
            out.write(line.append(eol).toString());
            done++;
            if (progress != null && done % PROGRESS_EVERY == 0) {
                progress.onProgress(done, total);
            }
        }
        out.flush();
        if (progress != null) {
            progress.onProgress(done, total);
        }
    }

    /** {@code label [unit]} in the chosen unit system, or the label alone. */
    static String header(Recording.Channel c, Units.UnitSystem units) {
        String unit = unitFor(c, units);
        return unit.isEmpty() ? c.label() : c.label() + " [" + unit + "]";
    }

    private static String unitFor(Recording.Channel c, Units.UnitSystem units) {
        Units.Measurement m = Units.convert(0, c.unitMetric(), units);
        return m.unit == null ? "" : m.unit;
    }

    private static String cell(Recording.Channel c, Recording.Sample s, CsvFormat format, Units.UnitSystem units) {
        if (s.hasNumber() && !Double.isInfinite(s.value())) {
            double v = Units.convert(s.value(), c.unitMetric(), units).value;
            return String.format(Locale.ROOT, "%." + c.decimals() + "f", v);
        }
        return s.text() == null ? "" : format.textField(s.text());
    }

    private static int countMoments(List<Recording.Sample> ordered) {
        int n = 0;
        long last = Long.MIN_VALUE;
        for (Recording.Sample s : ordered) {
            if (s.offsetMillis() != last) {
                n++;
                last = s.offsetMillis();
            }
        }
        return n;
    }
}
