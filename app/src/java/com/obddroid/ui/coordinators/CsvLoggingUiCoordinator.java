package com.obddroid.ui.coordinators;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;

import com.obddroid.R;
import com.obddroid.features.common.FeatureToggleNotifier;
import com.obddroid.services.CsvLoggingService;
import com.obddroid.utils.SnackbarHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Handles UI integration points for CSV logging – namely listening for the
 * {@link CsvLoggingService} status broadcasts and surfacing snackbars above the
 * {@code VehicleInfoFooter}. This keeps {@link com.obddroid.ui.activities.MainActivity}
 * light while still reusing existing feature infrastructure under
 * {@code com.obddroid.features.csvlogging.data}.
 */
public final class CsvLoggingUiCoordinator {

    /** Shows one message above the footer; the last two are its button, or null without one. */
    interface Snackbars {
        void show(String message, SnackbarHelper.MessageType type, SnackbarHelper.Duration duration,
                  @Nullable String action, @Nullable View.OnClickListener listener);
    }

    private final Activity host;
    private final Snackbars snackbars;
    private final FeatureToggleNotifier notifier;
    private final Runnable menuInvalidator;

    private boolean receiverRegistered;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, android.content.Intent intent) {
            if (!Objects.equals(intent.getAction(), CsvLoggingService.ACTION_STATUS_BROADCAST)) {
                return;
            }
            menuInvalidator.run();

            final int status = intent.getIntExtra(
                CsvLoggingService.EXTRA_STATUS,
                CsvLoggingService.STATUS_STOPPED
            );
            final String fileName = intent.getStringExtra(CsvLoggingService.EXTRA_FILE_NAME);

            switch (status) {
                case CsvLoggingService.STATUS_STARTED:
                    notifier.showToggle(true, R.string.csv_logging_started);
                    break;
                case CsvLoggingService.STATUS_STOPPED:
                    notifier.showToggle(false, R.string.csv_logging_stopped);
                    if (fileName != null && !fileName.isEmpty()) {
                        showFinished(intent, host.getString(CsvLoggingService.finishedText(status), fileName),
                            SnackbarHelper.MessageType.SUCCESS);
                    }
                    break;
                case CsvLoggingService.STATUS_AUTO_PAUSED:
                    // One message: a second one would take the place of the first at once
                    if (fileName != null && !fileName.isEmpty()) {
                        showFinished(intent, host.getString(CsvLoggingService.finishedText(status), fileName),
                            SnackbarHelper.MessageType.WARNING);
                    } else {
                        show(R.string.csv_logging_auto_pause_message, SnackbarHelper.MessageType.WARNING);
                    }
                    break;
                case CsvLoggingService.STATUS_STORAGE_FAILED:
                    if (fileName != null && !fileName.isEmpty()) {
                        showFinished(intent, host.getString(CsvLoggingService.finishedText(status), fileName),
                            SnackbarHelper.MessageType.ERROR);
                    } else {
                        show(R.string.csv_logging_storage_failed_empty, SnackbarHelper.MessageType.ERROR);
                    }
                    break;
                case CsvLoggingService.STATUS_ERROR:
                    show(R.string.csv_logging_error, SnackbarHelper.MessageType.ERROR);
                    break;
                default:
                    break;
            }
        }
    };

    private void show(@StringRes int message, SnackbarHelper.MessageType type) {
        snackbars.show(host.getString(message), type, SnackbarHelper.Duration.LONG, null, null);
    }

    /** Says where a finished recording is and offers to share it, as its notification does. */
    private void showFinished(Intent status, String message, SnackbarHelper.MessageType type) {
        List<File> files = new ArrayList<>();
        List<String> paths = status.getStringArrayListExtra(CsvLoggingService.EXTRA_FILE_PATHS);
        if (paths != null) {
            for (String path : paths) {
                files.add(new File(path));
            }
        }
        if (files.isEmpty()) {
            snackbars.show(message, type, SnackbarHelper.Duration.LONG, null, null);
            return;
        }
        snackbars.show(message, type, SnackbarHelper.Duration.ACTION,
            host.getString(R.string.csv_logging_share),
            view -> host.startActivity(CsvLoggingService.shareIntent(host, files)));
    }

    public CsvLoggingUiCoordinator(Activity host,
                                   FeatureToggleNotifier notifier,
                                   Runnable menuInvalidator) {
        this(host, notifier, menuInvalidator, (message, type, duration, action, listener) ->
            SnackbarHelper.showSnackbar(host, message, type, duration, action, listener));
    }

    /** Package-private for tests. */
    CsvLoggingUiCoordinator(Activity host, FeatureToggleNotifier notifier, Runnable menuInvalidator,
                            Snackbars snackbars) {
        this.host = host;
        this.snackbars = snackbars;
        this.notifier = notifier;
        this.menuInvalidator = menuInvalidator;
    }

    public void onResume() {
        if (receiverRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter(CsvLoggingService.ACTION_STATUS_BROADCAST);
        ContextCompat.registerReceiver(
            host,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        );
        receiverRegistered = true;
    }

    public void onPause() {
        if (!receiverRegistered) {
            return;
        }
        try {
            host.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
            // Receiver already unregistered – safe to ignore.
        }
        receiverRegistered = false;
    }

    public void onDestroy() {
        onPause();
    }
}
