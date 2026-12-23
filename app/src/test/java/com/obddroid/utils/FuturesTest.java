package com.obddroid.utils;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import org.junit.Test;

public class FuturesTest {

    @Test
    public void failedIsAlreadyDoneAndCarriesTheError() throws Exception {
        IllegalStateException error = new IllegalStateException("No vehicle connection");
        CompletableFuture<Boolean> future = Futures.failed(error);
        assertTrue(future.isCompletedExceptionally());
        try {
            future.get();
            fail("expected the error");
        } catch (ExecutionException e) {
            assertSame(error, e.getCause());
        }
    }
}
