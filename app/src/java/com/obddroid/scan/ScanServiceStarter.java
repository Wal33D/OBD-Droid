package com.obddroid.scan;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Binds to {@link ScanOrchestrator} just long enough to start a scan, as the scan screen does. The
 * running scan keeps the service alive by itself.
 */
public final class ScanServiceStarter implements ScanStarter {

    private static final long WAIT_MILLIS = 10_000;

    private final long waitMillis;

    public ScanServiceStarter() {
        this(WAIT_MILLIS);
    }

    ScanServiceStarter(long waitMillis) {
        this.waitMillis = waitMillis;
    }

    @Override
    public ScanStart start(Context context, ScanConfiguration configuration) throws InterruptedException {
        CompletableFuture<ScanStart> answer = new CompletableFuture<>();
        // Taken once: by the service when it starts the scan, or by this call when it stops waiting.
        // So no scan starts after the caller was told that none did.
        AtomicBoolean decided = new AtomicBoolean();
        ServiceConnection connection = new ServiceConnection() {
            /** Android calls this on the main thread, where startScan() has to run. */
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                if (!decided.compareAndSet(false, true)) {
                    return;
                }
                try {
                    answer.complete(((ScanOrchestrator.LocalBinder) service).getService().startScan(configuration));
                } catch (RuntimeException e) {
                    answer.completeExceptionally(e);
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                // The service runs in this process
            }
        };

        try {
            if (!context.bindService(new Intent(context, ScanOrchestrator.class), connection,
                    Context.BIND_AUTO_CREATE)) {
                return ScanStart.NO_SERVICE;
            }
            try {
                return answer.get(waitMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // If the service was just asked, its answer is about to come
                return decided.compareAndSet(false, true) ? ScanStart.NO_SERVICE : answer.get();
            }
        } catch (ExecutionException e) {
            throw new IllegalStateException("The scan could not be started", e.getCause());
        } finally {
            decided.set(true);
            context.unbindService(connection);
        }
    }
}
