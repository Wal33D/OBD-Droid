package com.obddroid.ui.helpers;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.obddroid.R;
import com.obddroid.services.StateManager;

import java.util.logging.Logger;

/**
 * Modern Material Design progress dialog for state cleanup operations.
 *
 * Shows a beautiful animated progress indicator while StateManager runs
 * cleanup on a background thread, preventing UI freezes.
 *
 * USAGE:
 * StateCleanupDialog.show(context, previousService, new StateCleanupDialog.Callback() {
 *     @Override
 *     public void onComplete(boolean success) {
 *         // Cleanup done - update UI
 *     }
 * });
 */
public class StateCleanupDialog {

    private static final Logger log = Logger.getLogger("StateCleanupDialog");

    /**
     * Callback for cleanup completion
     */
    public interface Callback {
        void onComplete(boolean success);
    }

    /**
     * Progress update callback (optional - for advanced use)
     */
    public interface ProgressCallback extends Callback {
        void onProgress(int step, String message);
    }

    /**
     * Show cleanup dialog and run cleanup asynchronously
     *
     * @param context Activity context
     * @param fromService Service mode we're cleaning up from
     * @param callback Called when cleanup completes
     */
    public static void show(Context context, int fromService, Callback callback) {
        // Create modern dialog
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        View view = LayoutInflater.from(context).inflate(
                R.layout.dialog_state_cleanup, new FrameLayout(context), false);
        dialog.setContentView(view);
        dialog.setCancelable(false); // Don't allow dismissal during cleanup

        // Get views
        TextView titleView = view.findViewById(R.id.cleanup_title);
        TextView statusView = view.findViewById(R.id.cleanup_status);
        TextView stepView = view.findViewById(R.id.cleanup_step);

        // Determine cleanup level for UI messaging
        StateManager.CleanupLevel level = StateManager.determineCleanupLevel(fromService);
        String serviceName = String.format(java.util.Locale.ROOT, "service %02X", fromService);

        // Set initial title based on cleanup level; no reset is announced where none is sent
        boolean resetsAdapter = StateManager.resetsAdapter(level);
        if (resetsAdapter && level == StateManager.CleanupLevel.FULL) {
            titleView.setText(R.string.cleanup_resetting_adapter);
            statusView.setText(R.string.cleanup_performing_full_elm327_reset);
        } else if (resetsAdapter) {
            titleView.setText(R.string.cleanup_cleaning_up_state);
            statusView.setText(R.string.cleanup_resetting_adapter_to_defaults);
        } else {
            titleView.setText(R.string.cleanup_cleaning_up_state);
            statusView.setText(R.string.cleanup_clearing_obd_data);
        }

        stepView.setText(R.string.cleanup_preparing);

        // Make dialog background transparent (CardView provides the background)
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        dialog.show();

        // The activity may be gone by the time the worker is done (obd-dow)
        CleanupDialogEnd.Host host = hostOf(context);

        // Run cleanup on background thread
        Handler mainHandler = new Handler(Looper.getMainLooper());

        new Thread(() -> {
            try {
                log.info("Starting async state cleanup from: " + serviceName);

                // Update progress: Step 1/6
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_stopping_service);
                    stepView.setText(R.string.cleanup_step_1_of_6);
                });

                // Small delay so user can see the progress
                Thread.sleep(200);

                // Update progress: Step 2/6
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_clearing_data_collections);
                    stepView.setText(R.string.cleanup_step_2_of_6);
                });

                Thread.sleep(200);

                // Update progress: Step 3/6
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_clearing_ecu_addresses);
                    stepView.setText(R.string.cleanup_step_3_of_6);
                });

                Thread.sleep(200);

                // Run the actual cleanup (this contains the Thread.sleep calls for adapter reset)
                final boolean success = StateManager.cleanupState(fromService);

                // Update progress: Validation
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_validating_cleanup);
                    stepView.setText(R.string.cleanup_step_6_of_6);
                });

                Thread.sleep(200);

                // Cleanup complete
                mainHandler.post(() -> {
                    finish(host, dialog, callback, success);

                    log.info("Async state cleanup complete: " + (success ? "SUCCESS" : "ERRORS"));
                });

            } catch (Exception e) {
                log.severe("Error during async cleanup: " + e.getMessage());

                mainHandler.post(() -> finish(host, dialog, callback, false));
            }
        }, "StateCleanup-Thread").start();
    }

    /**
     * Show cleanup dialog with detailed progress updates
     *
     * @param context Activity context
     * @param fromService Service mode we're cleaning up from
     * @param callback Called with progress updates and completion
     */
    public static void showWithProgress(Context context, int fromService, ProgressCallback callback) {
        // Create modern dialog
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        View view = LayoutInflater.from(context).inflate(
                R.layout.dialog_state_cleanup, new FrameLayout(context), false);
        dialog.setContentView(view);
        dialog.setCancelable(false);

        // Get views
        TextView titleView = view.findViewById(R.id.cleanup_title);
        TextView statusView = view.findViewById(R.id.cleanup_status);
        TextView stepView = view.findViewById(R.id.cleanup_step);

        // Determine cleanup level
        StateManager.CleanupLevel level = StateManager.determineCleanupLevel(fromService);

        // Set title; no reset is announced where none is sent
        boolean resetsAdapter = StateManager.resetsAdapter(level);
        if (resetsAdapter && level == StateManager.CleanupLevel.FULL) {
            titleView.setText(R.string.cleanup_resetting_adapter);
        } else if (level == StateManager.CleanupLevel.HARD) {
            titleView.setText(R.string.cleanup_cleaning_up_state);
        } else {
            titleView.setText(R.string.cleanup_cleaning_up_state);
        }

        // Make background transparent
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        dialog.show();

        // The activity may be gone by the time the worker is done (obd-dow)
        CleanupDialogEnd.Host host = hostOf(context);

        // Run cleanup with detailed progress
        Handler mainHandler = new Handler(Looper.getMainLooper());

        new Thread(() -> {
            try {
                // Step 1: Stop service
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_stopping_service);
                    stepView.setText(R.string.cleanup_step_1_of_6);
                    progress(host, callback, 1, "Stopping service");
                });
                Thread.sleep(300);

                // Step 2: Clear data
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_clearing_data_collections);
                    stepView.setText(R.string.cleanup_step_2_of_6);
                    progress(host, callback, 2, "Clearing data");
                });
                Thread.sleep(300);

                // Step 3: Clear ECU addresses
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_clearing_ecu_addresses);
                    stepView.setText(R.string.cleanup_step_3_of_6);
                    progress(host, callback, 3, "Clearing ECU addresses");
                });
                Thread.sleep(300);

                // Step 4: Reset adapter (this is the long one for HARD/FULL)
                if (resetsAdapter) {
                    mainHandler.post(() -> {
                        statusView.setText(level == StateManager.CleanupLevel.FULL
                            ? "Resetting adapter (ATZ)..."
                            : "Resetting adapter (ATD)...");
                        stepView.setText(R.string.cleanup_step_4_of_6);
                        progress(host, callback, 4, "Resetting adapter");
                    });
                } else {
                    mainHandler.post(() -> {
                        statusView.setText(R.string.cleanup_skipping_adapter_reset);
                        stepView.setText(R.string.cleanup_step_4_of_6);
                        progress(host, callback, 4, "Skipping adapter reset");
                    });
                    Thread.sleep(300);
                }

                // Run actual cleanup
                final boolean success = StateManager.cleanupState(fromService);

                // Step 5: Clear app state
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_clearing_application_state);
                    stepView.setText(R.string.cleanup_step_5_of_6);
                    progress(host, callback, 5, "Clearing app state");
                });
                Thread.sleep(300);

                // Step 6: Validate
                mainHandler.post(() -> {
                    statusView.setText(R.string.cleanup_validating_cleanup);
                    stepView.setText(R.string.cleanup_step_6_of_6);
                    progress(host, callback, 6, "Validating");
                });
                Thread.sleep(300);

                // Complete
                mainHandler.post(() -> finish(host, dialog, callback, success));

            } catch (Exception e) {
                log.severe("Error during async cleanup: " + e.getMessage());
                mainHandler.post(() -> finish(host, dialog, callback, false));
            }
        }, "StateCleanup-Thread").start();
    }

    /**
     * The last step of both workers: closes the dialog and reports the result, unless the activity that
     * opened the dialog is finishing or destroyed (see {@link CleanupDialogEnd}).
     */
    private static void finish(CleanupDialogEnd.Host host, Dialog dialog, Callback callback, boolean success) {
        CleanupDialogEnd.Shown shown = new CleanupDialogEnd.Shown() {
            @Override
            public boolean isShowing() {
                return dialog.isShowing();
            }

            @Override
            public void dismiss() {
                dialog.dismiss();
            }
        };
        Runnable report = callback == null ? null : () -> callback.onComplete(success);
        if (!CleanupDialogEnd.finish(host, shown, report)) {
            log.info("State cleanup ended after its screen closed: dialog and callback left alone");
        }
    }

    /** A progress step for the caller, unless the activity that opened the dialog is gone. */
    private static void progress(CleanupDialogEnd.Host host, ProgressCallback callback, int step, String message) {
        if (callback != null && CleanupDialogEnd.hostAlive(host)) {
            callback.onProgress(step, message);
        }
    }

    /** The activity behind a context, or null when the context belongs to none. */
    private static CleanupDialogEnd.Host hostOf(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) {
                Activity activity = (Activity) current;
                return new CleanupDialogEnd.Host() {
                    @Override
                    public boolean isFinishing() {
                        return activity.isFinishing();
                    }

                    @Override
                    public boolean isDestroyed() {
                        return activity.isDestroyed();
                    }
                };
            }
            current = ((ContextWrapper) current).getBaseContext();
        }
        return null;
    }
}
