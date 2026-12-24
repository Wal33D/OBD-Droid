package com.obddroid.ui.activities;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.obddroid.R;
import com.obddroid.utils.SnackbarHelper;

import java.util.logging.Logger;

/**
 * The bar that counts down before the startup auto-reconnect, with a cancel button.
 * <p>
 * Tapping the bar or its button cancels; when the countdown runs out the reconnect callback runs.
 * {@link #stop()} ends it without a message, for when the screen goes away or the user starts
 * connecting by hand.
 */
final class AutoReconnectCountdown {

    /** Supplies the name shown in the countdown text. */
    interface AdapterName {
        String get();
    }

    /** The bar's views: the layout in the app, a fake in tests. */
    interface Bar {
        /** Make the bar visible with this text and an empty progress bar. */
        void show(String message);

        void setProgress(int progress);

        /** Replace the text of a bar that is already showing. */
        void setCountdownText(String message);

        void hide();
    }

    /** The clock and the queue the tick runs on: the main thread in the app, a fake in tests. */
    interface Ticker {
        long now();

        void post(Runnable task, long delayMs);

        void remove(Runnable task);
    }

    static final int DURATION_MS = 5000;
    /** Progress and text refresh, every 100 ms for a smooth bar. */
    static final int UPDATE_INTERVAL_MS = 100;
    private static final int START_SECONDS = 5;

    private final Activity activity;
    private final Logger log;
    private final AdapterName adapterName;
    private final Runnable reconnect;
    private final Runnable cancelNotice;

    /** Null until {@link #bind()} finds the bar in the layout. */
    private Bar bar;
    private Ticker ticker;
    /** The countdown that is running, or null. */
    private Runnable tick;
    private int secondsRemaining = START_SECONDS;

    AutoReconnectCountdown(Activity activity, Logger log, AdapterName adapterName, Runnable reconnect) {
        this.activity = activity;
        this.log = log;
        this.adapterName = adapterName;
        this.reconnect = reconnect;
        this.cancelNotice = () -> SnackbarHelper.showInfo(activity, "Auto-reconnect cancelled");
    }

    /** For tests: already bound to this bar and ticker, with the cancel message replaced. */
    AutoReconnectCountdown(Logger log, AdapterName adapterName, Runnable reconnect,
                           Bar bar, Ticker ticker, Runnable cancelNotice) {
        this.activity = null;
        this.log = log;
        this.adapterName = adapterName;
        this.reconnect = reconnect;
        this.cancelNotice = cancelNotice;
        this.bar = bar;
        this.ticker = ticker;
    }

    /** Whole seconds left, rounded up, for the countdown text. */
    static int secondsLeft(long remainingMs) {
        return (int) Math.ceil(remainingMs / 1000.0);
    }

    /** Progress bar position (0 .. DURATION_MS) for the time left. */
    static int progress(long remainingMs) {
        return (int) (DURATION_MS - remainingMs);
    }

    @SuppressLint("DefaultLocale") // same formatting as before the split
    static String message(String adapterName, int seconds) {
        return String.format("Auto-reconnecting to %s in %ds...", adapterName, seconds);
    }

    /** Find the bar in the activity's layout and wire its cancel handlers. */
    void bind() {
        View barView = activity.findViewById(R.id.auto_reconnect_countdown_bar);
        if (barView == null) {
            log.warning("This screen's layout has no auto-reconnect bar; show() will reconnect without a countdown");
            return;
        }

        // Find child views
        ProgressBar progressBar = barView.findViewById(R.id.countdown_progress);
        TextView text = barView.findViewById(R.id.countdown_text);
        View cancelBtn = barView.findViewById(R.id.countdown_cancel_btn);

        bar = new ViewBar(barView, progressBar, text);
        ticker = new MainThreadTicker();

        if (cancelBtn != null) {
            cancelBtn.setOnClickListener(v -> cancel());
        }

        // Clicking anywhere on the bar also cancels
        barView.setOnClickListener(v -> cancel());

        log.info("Auto-reconnect bar bound: a tap on it or on its button cancels");
    }

    /** Show the bar and start counting down; without a bar, reconnect at once. */
    void show() {
        if (bar == null) {
            log.warning("No auto-reconnect bar is bound, so there is nothing to count down on: reconnecting at once");
            reconnect.run();
            return;
        }

        String name = adapterName.get();

        // A countdown that is still running must not reconnect as well.
        removeTick();

        // Reset countdown
        secondsRemaining = START_SECONDS;
        bar.show(message(name, secondsRemaining));

        log.info("Showing auto-reconnect countdown for adapter: " + name);

        start();
    }

    /**
     * Stop the countdown and hide the bar without telling the user: the screen is going away or
     * the user is connecting by hand. Does nothing when no countdown is running.
     */
    void stop() {
        if (tick != null) {
            log.info("Auto-reconnect countdown stopped");
        }
        end();
    }

    /** Stop the countdown, hide the bar and tell the user. */
    void cancel() {
        log.info("The user cancelled the auto-reconnect countdown");
        end();
        cancelNotice.run();
    }

    private void end() {
        removeTick();
        if (bar != null) {
            bar.hide();
        }
    }

    private void removeTick() {
        if (ticker != null && tick != null) {
            ticker.remove(tick);
        }
        tick = null;
    }

    private void start() {
        final long endTime = ticker.now() + DURATION_MS;

        tick = new Runnable() {
            @Override
            public void run() {
                long remaining = endTime - ticker.now();

                if (remaining > 0) {
                    bar.setProgress(progress(remaining));

                    int seconds = secondsLeft(remaining);
                    if (seconds != secondsRemaining) {
                        secondsRemaining = seconds;
                        bar.setCountdownText(message(adapterName.get(), seconds));
                    }

                    ticker.post(this, UPDATE_INTERVAL_MS);
                    return;
                }

                // Out of time, exactly or on a late tick: the bar goes and the reconnect runs, once.
                tick = null;
                bar.hide();
                log.info("Auto-reconnect countdown ran out; handing over to the reconnect");
                reconnect.run();
            }
        };

        ticker.post(tick, 0);
    }

    /** The bar in the activity's layout; the progress bar and the text may be missing. */
    private static final class ViewBar implements Bar {
        private final View bar;
        private final ProgressBar progressBar;
        private final TextView text;

        ViewBar(View bar, ProgressBar progressBar, TextView text) {
            this.bar = bar;
            this.progressBar = progressBar;
            this.text = text;
        }

        @Override
        public void show(String message) {
            setCountdownText(message);
            setProgress(0);
            bar.setVisibility(View.VISIBLE);
        }

        @Override
        public void setProgress(int progress) {
            if (progressBar != null) {
                progressBar.setProgress(progress);
            }
        }

        @Override
        public void setCountdownText(String message) {
            if (text != null) {
                text.setText(message);
            }
        }

        @Override
        public void hide() {
            bar.setVisibility(View.GONE);
        }
    }

    private static final class MainThreadTicker implements Ticker {
        private final Handler handler = new Handler(Looper.getMainLooper());

        @Override
        public long now() {
            return System.currentTimeMillis();
        }

        @Override
        public void post(Runnable task, long delayMs) {
            handler.postDelayed(task, delayMs);
        }

        @Override
        public void remove(Runnable task) {
            handler.removeCallbacks(task);
        }
    }
}
