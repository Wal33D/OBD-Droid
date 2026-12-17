package com.obddroid.ui.widgets;

import android.view.View;

/**
 * Hides on-screen controls (a toolbar, buttons) after a quiet spell and shows them again on any
 * touch (docs/ui-spec.md 3.10). Used by the dashboard and the head-up display.
 *
 * <p>{@link #start()} shows the controls and starts the delay. {@link #onUserInteraction()}
 * shows them if hidden and starts the delay again. {@link #stop()} cancels the delay; after it
 * no callback runs until the next {@link #start()}. The delay and the timer are injected, so the
 * logic runs under a fake clock in tests. Use it from one thread (the main thread in the app).
 */
public final class ControlsAutoHide {

    /** Runs a task after a delay. */
    public interface Scheduler {
        /** Schedules {@code task} to run once after {@code delayMillis}; the result cancels it. */
        Cancellable schedule(Runnable task, long delayMillis);
    }

    /** Cancels a scheduled task. */
    public interface Cancellable {
        void cancel();
    }

    /** What to hide and show. */
    public interface Controls {
        void showControls();

        void hideControls();
    }

    /** The usual quiet spell before the controls hide. */
    public static final long DEFAULT_DELAY_MILLIS = 3000L;

    private final Scheduler scheduler;
    private final long delayMillis;
    private final Controls controls;

    private Cancellable pending;
    private boolean armed;
    private boolean hidden;
    /** Bumped on every reschedule and on stop, so a stale task that still fires does nothing. */
    private int generation;

    public ControlsAutoHide(Scheduler scheduler, long delayMillis, Controls controls) {
        if (scheduler == null || controls == null) {
            throw new NullPointerException("scheduler and controls are required");
        }
        if (delayMillis <= 0) {
            throw new IllegalArgumentException("delay must be positive: " + delayMillis);
        }
        this.scheduler = scheduler;
        this.delayMillis = delayMillis;
        this.controls = controls;
    }

    /** A scheduler on a {@link Handler}; the main looper's when {@code handler} is null. */
    public static Scheduler handlerScheduler(android.os.Handler handler) {
        final android.os.Handler h = handler != null ? handler : new android.os.Handler(android.os.Looper.getMainLooper());
        return (task, delay) -> {
            h.postDelayed(task, delay);
            return () -> h.removeCallbacks(task);
        };
    }

    /** Controls that are views: hidden as {@link View#INVISIBLE}, so the layout does not move. */
    public static Controls views(final View... views) {
        return new Controls() {
            @Override
            public void showControls() {
                for (View v : views) {
                    if (v != null) {
                        v.setVisibility(View.VISIBLE);
                    }
                }
            }

            @Override
            public void hideControls() {
                for (View v : views) {
                    if (v != null) {
                        v.setVisibility(View.INVISIBLE);
                    }
                }
            }
        };
    }

    /** Shows the controls and starts the delay (for example in {@code onResume}). */
    public void start() {
        armed = true;
        reveal();
        reschedule();
    }

    /** Shows the controls if hidden and starts the delay again (call it on every touch). */
    public void onUserInteraction() {
        if (!armed) {
            return;
        }
        reveal();
        reschedule();
    }

    /** Cancels the delay (for example in {@code onPause}); the controls stay as they are. */
    public void stop() {
        armed = false;
        generation++;
        cancelPending();
    }

    public boolean isHidden() {
        return hidden;
    }

    public boolean isArmed() {
        return armed;
    }

    private void reveal() {
        if (hidden) {
            hidden = false;
            controls.showControls();
        }
    }

    private void reschedule() {
        cancelPending();
        final int mine = ++generation;
        pending = scheduler.schedule(() -> {
            if (armed && mine == generation) {
                pending = null;
                hidden = true;
                controls.hideControls();
            }
        }, delayMillis);
    }

    private void cancelPending() {
        if (pending != null) {
            pending.cancel();
            pending = null;
        }
    }
}
