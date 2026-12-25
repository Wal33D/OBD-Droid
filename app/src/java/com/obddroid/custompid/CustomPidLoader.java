package com.obddroid.custompid;

import android.content.Context;
import android.util.Log;

import java.util.concurrent.Executor;

/**
 * Keeps the app's value store up to date with the saved custom PIDs, whichever screen is open:
 * they are loaded once at app start and again after each change in the custom PID manager.
 *
 * <p>A load that fails is logged and leaves the values as they were. It is tried again when a
 * screen that shows the custom values (Live Data, Settings) calls {@link #ensureLoaded}.
 */
public final class CustomPidLoader {
    private static final String TAG = "CustomPidLoader";

    private static CustomPidLoader instance;

    private final Runnable load;
    private final Executor background;

    /** The saved custom PIDs may differ from the loaded ones. */
    private volatile boolean stale = true;

    public static synchronized CustomPidLoader getInstance(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            // The integration opens the database, so it is made inside the load: that can fail too
            instance = new CustomPidLoader(
                    () -> new CustomPidIntegration(app).loadIntoLiveData(),
                    task -> new Thread(task, "custom-pid-load").start());
        }
        return instance;
    }

    /**
     * @param load       hands the saved custom PIDs to the value store and the link
     * @param background runs a load off the caller's thread
     */
    CustomPidLoader(Runnable load, Executor background) {
        this.load = load;
        this.background = background;
    }

    /** Loads the saved custom PIDs in the background: at app start, and after each change to them. */
    public void reload() {
        stale = true;
        background.execute(this::ensureLoaded);
    }

    /**
     * Returns once the saved custom PIDs are loaded: at once if they are, after a load that is
     * running, or after loading them on this thread. If that load fails, the next call tries again.
     */
    public synchronized void ensureLoaded() {
        if (!stale) {
            return;
        }
        // Before the load, so that a change made while it runs is not missed
        stale = false;
        try {
            load.run();
        } catch (RuntimeException e) {
            stale = true;
            Log.e(TAG, "Failed to load custom PIDs", e);
        }
    }
}
