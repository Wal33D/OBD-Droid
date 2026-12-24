package com.obddroid.ui.helpers;

/**
 * What the cleanup worker may still do to the screen that opened the cleanup dialog (obd-dow).
 *
 * The worker posts its last step seconds after the dialog opened. By then the activity may be finishing
 * or destroyed, for instance recreated for dark mode, font size or language. Its window is gone, so
 * dismissing the dialog throws "not attached to window manager", and a callback would work on views
 * nobody sees. Once the activity is gone the worker leaves both alone.
 *
 * Plain Java, no Android types, so the rule is unit tested on the JVM.
 */
final class CleanupDialogEnd {

    /** The activity that opened the dialog, reduced to the two questions asked of it. */
    interface Host {
        boolean isFinishing();

        boolean isDestroyed();
    }

    /** The dialog, reduced to what the last step does with it. */
    interface Shown {
        boolean isShowing();

        void dismiss();
    }

    private CleanupDialogEnd() {
    }

    /**
     * True when the activity is still there to be called.
     *
     * @param host the activity, or null when the dialog was opened without one
     */
    static boolean hostAlive(Host host) {
        return host == null || !(host.isFinishing() || host.isDestroyed());
    }

    /**
     * The last step of a cleanup: closes the dialog and reports the result, unless the activity is gone.
     *
     * @param host the activity, or null when the dialog was opened without one
     * @param dialog the cleanup dialog; dismissed only while it is showing
     * @param report tells the caller the result, or null when the caller did not ask
     * @return true when the activity was still there, so the dialog was closed and the result reported
     */
    static boolean finish(Host host, Shown dialog, Runnable report) {
        if (!hostAlive(host)) {
            return false;
        }
        if (dialog.isShowing()) {
            dialog.dismiss();
        }
        if (report != null) {
            report.run();
        }
        return true;
    }
}
