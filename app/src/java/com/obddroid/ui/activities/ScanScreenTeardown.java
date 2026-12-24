package com.obddroid.ui.activities;

/**
 * What the scan screen has to undo when it closes, and what must not run after that (obd-vyz).
 *
 * <p>Plain Java, so it is tested without a device. {@link #whileOpen} may be called from any
 * thread; everything else, and the runnable it returns, runs on the main thread.
 */
final class ScanScreenTeardown {

    private boolean bindingHeld;
    private boolean closed;

    /** Records what {@code bindService} returned: true means there is a binding to release. */
    void onBindRequested(boolean accepted) {
        bindingHeld = accepted;
    }

    /**
     * Marks the screen closed. Returns true when the caller has to call {@code unbindService}:
     * the bind was accepted, whether or not the service ever connected. True at most once.
     */
    boolean close() {
        closed = true;
        boolean unbind = bindingHeld;
        bindingHeld = false;
        return unbind;
    }

    /**
     * Wraps the work a scan callback posts to the main thread. The scan thread may post once more
     * after the screen stopped listening; that work is dropped when it runs on a closed screen.
     */
    Runnable whileOpen(Runnable work) {
        return () -> {
            if (!closed) {
                work.run();
            }
        };
    }
}
