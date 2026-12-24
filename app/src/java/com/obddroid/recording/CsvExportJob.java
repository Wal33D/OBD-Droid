package com.obddroid.recording;

import com.obddroid.link.decode.Units;

import java.io.File;
import java.util.concurrent.Executor;

/**
 * Runs one CSV export off the main thread, with progress, and can be cancelled
 * (docs/ui-spec.md 3.9). The work runs on {@code background}; every callback is delivered on
 * {@code main} (in the app, {@code ContextCompat.getMainExecutor(context)}). Exactly one of
 * {@link Callback#onFinished}, {@link Callback#onCancelled} and {@link Callback#onFailed} is
 * called. A cancelled or failed export leaves no file behind. Nothing thrown by the export leaves
 * the background task: an {@link Error} such as running out of memory is reported as a failure too.
 */
public final class CsvExportJob {

    /** Hears the export. Called on the main executor. */
    public interface Callback {
        void onProgress(int done, int total);

        /** The file is complete. {@code shareAfterExport} repeats the setting, for the share prompt. */
        void onFinished(File file, boolean shareAfterExport);

        void onCancelled();

        /**
         * The export stopped. {@code error} is what the export threw; an {@link Error} arrives as
         * the cause of a {@link RuntimeException}.
         */
        void onFailed(Exception error);
    }

    private final Recording recording;
    private final CsvFormat format;
    private final Units.UnitSystem units;
    private final File target;
    private final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean();

    public CsvExportJob(Recording recording, CsvFormat format, Units.UnitSystem units, File target) {
        if (recording == null || format == null || units == null || target == null) {
            throw new NullPointerException("recording, format, units and target are required");
        }
        this.recording = recording;
        this.format = format;
        this.units = units;
        this.target = target;
    }

    /**
     * Starts the export.
     *
     * @throws IllegalStateException if started before
     */
    public void start(Executor background, final Executor main, final Callback callback) {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("already started");
        }
        background.execute(() -> {
            try {
                CsvExporter.export(recording, format, units, target,
                        (done, total) -> main.execute(() -> callback.onProgress(done, total)),
                        cancelled::get);
                if (cancelled.get()) {
                    // Cancelled after the last line: the user asked for no file.
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                    main.execute(callback::onCancelled);
                } else {
                    main.execute(() -> callback.onFinished(target, format.shareAfterExport()));
                }
            } catch (CsvExporter.CancelledException e) {
                main.execute(callback::onCancelled);
            } catch (Exception e) {
                main.execute(() -> callback.onFailed(e));
            } catch (Error e) {
                // Not rethrown: on a plain background thread it would end the app, and the caller
                // would never hear that the export is over. The exporter has removed its part file.
                main.execute(() -> callback.onFailed(new RuntimeException("the export failed: " + e, e)));
            }
        });
    }

    /** Asks the export to stop at the next line. */
    public void cancel() {
        cancelled.set(true);
    }

    public boolean isCancelled() {
        return cancelled.get();
    }
}
