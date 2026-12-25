package com.obddroid.connection;

import android.os.Looper;

import com.obddroid.link.EcuFailure;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.elm.EcuMessage;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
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

    /**
     * The engine's detail for a fault code reply whose whole codes were all read and that has one
     * byte left over. A control unit that fills its reply up with zeros sends that on every scan.
     */
    private static final String LEFTOVER_BYTE = "half a DTC at the end";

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

    /**
     * {@link #awaitResult}, sent once more if the adapter reset during the request: the engine has
     * initialised the adapter again by the time it reports {@link ObdError#ADAPTER_RESET}.
     */
    public static <T> ObdResult<T> awaitResultAcrossReset(Consumer<ObdLink.Callback<ObdResult<T>>> request)
            throws InterruptedException {
        ObdResult<T> first = awaitResult(request);
        return first.error() == ObdError.ADAPTER_RESET ? awaitResult(request) : first;
    }

    /** True for an error that means the vehicle has nothing for the request, not that reading failed. */
    public static boolean vehicleDeclined(ObdError error) {
        return error == ObdError.NO_DATA || error == ObdError.NEGATIVE_RESPONSE || error == ObdError.NOT_SUPPORTED;
    }

    /**
     * The parts of an answer that could not be read although another control unit answered:
     * "control unit 7E9: MALFORMED_RESPONSE", or the request that failed ("06 05: BUS_ERROR").
     * Empty if nothing is missing. A unit that has nothing for the request is not missing, but a
     * later range of supported numbers with NO DATA is ("06 20: NO_DATA"): the vehicle announced it.
     */
    public static String unreadParts(ObdResult<?> result) {
        Set<String> parts = new LinkedHashSet<>();
        for (EcuFailure f : result.ecuFailures()) {
            if ((vehicleDeclined(f.error()) && !isSilentRange(f)) || LEFTOVER_BYTE.equals(f.detail())) {
                continue;
            }
            if (f.service() >= 0 && f.detail() != null) {
                parts.add(f.detail()); // one request of several failed as a whole, and the detail names it
            } else {
                String unit = f.ecu() == EcuMessage.UNKNOWN_ECU
                    ? "unidentified control unit"
                    : String.format(Locale.ROOT, "control unit %X", f.ecu());
                parts.add(unit + ": " + f.error());
            }
        }
        return String.join(", ", parts);
    }

    /**
     * True for a request for a later range of supported numbers (20, 40 ... E0) that got NO DATA.
     * The engine asks for such a range only after the one before announced it.
     */
    private static boolean isSilentRange(EcuFailure f) {
        if (f.error() != ObdError.NO_DATA || f.service() < 0) {
            return false;
        }
        for (int range = 0x20; range <= 0xE0; range += 0x20) {
            if (String.format(Locale.ROOT, "%02X %02X: %s", f.service(), range, f.error()).equals(f.detail())) {
                return true;
            }
        }
        return false;
    }

    /** True for an error after which the next request would fail too, perhaps after a long wait. */
    public static boolean connectionGone(ObdError error) {
        return error == ObdError.LINK_LOST || error == ObdError.TIMEOUT || error == ObdError.CANCELLED
                || error == ObdError.ADAPTER_NOT_RESPONDING;
    }
}
