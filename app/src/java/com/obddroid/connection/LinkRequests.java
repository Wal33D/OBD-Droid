package com.obddroid.connection;

import android.os.Looper;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Waits for an {@link ObdLink} request from a worker thread, for code that runs step by step
 * (the scan stages, background services). Never call it on the main thread: link callbacks
 * arrive there.
 */
public final class LinkRequests {

    /** Long enough for a multi-ECU request on a slow K-line vehicle. */
    public static final long DEFAULT_TIMEOUT_MILLIS = 30_000L;

    private LinkRequests() {
    }

    /**
     * Starts a request and waits for its callback.
     *
     * @param request starts the request, handing it the callback to complete
     * @throws TimeoutException     if no answer came in time
     * @throws InterruptedException if the waiting thread was interrupted
     */
    public static <T> T await(Consumer<ObdLink.Callback<T>> request, long timeoutMillis)
            throws InterruptedException, TimeoutException {
        if (Looper.getMainLooper() != null && Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("LinkRequests.await on the main thread would never return");
        }
        CompletableFuture<T> answer = new CompletableFuture<>();
        request.accept(answer::complete);
        try {
            return answer.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException("link request failed", e.getCause());
        }
    }

    /** {@link #await} with the default timeout; a timeout becomes {@link ObdError#TIMEOUT}. */
    public static <T> ObdResult<T> awaitResult(Consumer<ObdLink.Callback<ObdResult<T>>> request)
            throws InterruptedException {
        try {
            return await(request, DEFAULT_TIMEOUT_MILLIS);
        } catch (TimeoutException e) {
            return ObdResult.failure(ObdError.TIMEOUT);
        }
    }
}
