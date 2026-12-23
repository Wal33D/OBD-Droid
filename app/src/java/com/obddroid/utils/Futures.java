package com.obddroid.utils;

import java.util.concurrent.CompletableFuture;

/** CompletableFuture helpers that exist on every Android version the app installs on. */
public final class Futures {

    private Futures() {
    }

    /** A future that has already failed. {@code CompletableFuture.failedFuture} needs Android 12. */
    public static <T> CompletableFuture<T> failed(Throwable error) {
        CompletableFuture<T> future = new CompletableFuture<>();
        future.completeExceptionally(error);
        return future;
    }
}
