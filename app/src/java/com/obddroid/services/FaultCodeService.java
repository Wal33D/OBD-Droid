package com.obddroid.services;

import com.obddroid.connection.LinkRequests;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.ecu.DtcDescriptions;
import com.obddroid.link.ClearConfirmation;
import com.obddroid.link.ClearResult;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Reads stored (Service 03), pending (07) and permanent (0A) fault codes through the active
 * {@link com.obddroid.connection.ObdLink}, and clears them (04). Used by the Fault Codes page,
 * the scan stages and the CoPilot tools.
 */
public class FaultCodeService {

    private static final Logger log = Logger.getLogger(FaultCodeService.class.getSimpleName());

    /** Text for a code the description database does not know. */
    public static final String UNKNOWN_DESCRIPTION = "Unknown fault code";

    private final ExecutorService scanExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "FaultCodeService");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean isScanning = new AtomicBoolean(false);
    private volatile CompletableFuture<List<FaultCodeInfo>> currentScan;

    /** Fault code type. */
    public enum CodeType {
        /** Service 03: stored codes that turned the MIL on. */
        CONFIRMED(Dtc.Kind.STORED),
        /** Service 07: potential issues not confirmed yet. */
        PENDING(Dtc.Kind.PENDING),
        /** Service 0A: emissions codes that a clear does not remove. */
        PERMANENT(Dtc.Kind.PERMANENT);

        private final Dtc.Kind kind;

        CodeType(Dtc.Kind kind) {
            this.kind = kind;
        }

        public Dtc.Kind kind() {
            return kind;
        }

        /** The type of a DTC kind; freeze-frame DTCs count as confirmed. */
        public static CodeType of(Dtc.Kind kind) {
            switch (kind) {
                case PENDING:
                    return PENDING;
                case PERMANENT:
                    return PERMANENT;
                default:
                    return CONFIRMED;
            }
        }
    }

    /** One fault code as the screens show it. */
    public static class FaultCodeInfo {
        public final String code;
        public final String description;
        public final boolean isPending;
        public final boolean hasFreeze;
        /** The ECU that reported the code, or -1 when unknown. */
        public final int ecu;
        public final CodeType type;

        public FaultCodeInfo(String code, String description, boolean isPending, boolean hasFreeze, int ecu) {
            this(code, description, isPending, hasFreeze, ecu,
                 isPending ? CodeType.PENDING : CodeType.CONFIRMED);
        }

        public FaultCodeInfo(String code, String description, boolean isPending, boolean hasFreeze, int ecu, CodeType type) {
            this.code = code;
            this.description = description;
            this.isPending = isPending;
            this.hasFreeze = hasFreeze;
            this.ecu = ecu;
            this.type = type;
        }

        /** A screen entry for a DTC read from the vehicle, with its description. */
        public static FaultCodeInfo of(Dtc dtc) {
            CodeType type = CodeType.of(dtc.kind());
            return new FaultCodeInfo(dtc.code(), describe(dtc.code()), type == CodeType.PENDING,
                    type == CodeType.CONFIRMED, dtc.ecu(), type);
        }
    }

    /** The description of a code, or {@link #UNKNOWN_DESCRIPTION}. */
    public static String describe(String code) {
        String description = DtcDescriptions.current().describe(code);
        return description != null ? description : UNKNOWN_DESCRIPTION;
    }

    /** Scan for confirmed (Service 03) fault codes. */
    public CompletableFuture<List<FaultCodeInfo>> scanFaultCodes() {
        return startScan(EnumSet.of(CodeType.CONFIRMED));
    }

    /** Scan for pending (Service 07) fault codes. */
    public CompletableFuture<List<FaultCodeInfo>> scanPendingCodes() {
        return startScan(EnumSet.of(CodeType.PENDING));
    }

    /** Scan for permanent (Service 0A) fault codes. */
    public CompletableFuture<List<FaultCodeInfo>> scanPermanentCodes() {
        return startScan(EnumSet.of(CodeType.PERMANENT));
    }

    /** Scan for confirmed, pending and permanent codes in one go. */
    public CompletableFuture<List<FaultCodeInfo>> scanAllCodes() {
        return startScan(EnumSet.allOf(CodeType.class));
    }

    /**
     * Clears all fault codes (Service 04). Only call this after the user confirmed it.
     *
     * @return completes with true when the ECU accepted the clear
     */
    public CompletableFuture<Boolean> clearFaultCodes() {
        if (!LinkService.get().isVehicleReachable()) {
            return CompletableFuture.failedFuture(new IllegalStateException("No vehicle connection"));
        }
        return CompletableFuture.supplyAsync(() -> {
            ObdResult<ClearResult> r = await(cb -> LinkService.get().link()
                    .clearDtcs(ClearConfirmation.userConfirmed(), cb));
            if (!r.isOk()) {
                throw new CompletionException(new IllegalStateException("Clearing codes failed: " + r.error()));
            }
            ClearResult result = r.value();
            log.info("Clear: " + result.outcome() + " - " + result.message());
            if (result.outcome() == ClearResult.Outcome.FAILED) {
                throw new CompletionException(new IllegalStateException(result.message()));
            }
            return result.outcome() == ClearResult.Outcome.ACCEPTED;
        }, scanExecutor);
    }

    private CompletableFuture<List<FaultCodeInfo>> startScan(EnumSet<CodeType> types) {
        if (!LinkService.get().isVehicleReachable()) {
            log.warning("Cannot scan: no vehicle connection (" + LinkService.get().vehicleStatus() + ")");
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "Connection not ready for scanning. Status: " + LinkService.get().vehicleStatus()));
        }

        if (!isScanning.compareAndSet(false, true)) {
            log.warning("Scan already in progress - returning existing future");
            return currentScan != null
                ? currentScan
                : CompletableFuture.failedFuture(new IllegalStateException("Scan already in progress"));
        }

        CompletableFuture<List<FaultCodeInfo>> future = CompletableFuture.supplyAsync(() -> executeScan(types), scanExecutor);
        currentScan = future;
        future.whenComplete((result, throwable) -> isScanning.set(false));
        return future;
    }

    private List<FaultCodeInfo> executeScan(EnumSet<CodeType> types) {
        log.info(() -> "Starting fault code scan for " + types);
        List<FaultCodeInfo> results = new ArrayList<>();
        for (CodeType type : types) {
            ObdResult<List<Dtc>> r = await(cb -> LinkService.get().link().readDtcs(type.kind(), cb));
            if (!r.isOk()) {
                if (isFatal(r.error())) {
                    throw new CompletionException(new IllegalStateException(
                            "Reading " + type + " codes failed: " + r.error()));
                }
                // No answer, or the vehicle does not support this service (0A on older cars).
                log.info(type + ": " + r.error());
                continue;
            }
            Set<String> seen = new HashSet<>();
            for (Dtc dtc : r.value()) {
                if (seen.add(dtc.code())) {
                    results.add(FaultCodeInfo.of(dtc));
                }
            }
            log.info(type + ": " + seen.size() + " codes");
        }

        // Permanent first, then confirmed, then pending; alphabetical within a type.
        results.sort(Comparator
            .comparing((FaultCodeInfo code) -> getTypePriority(code.type))
            .thenComparing(code -> code.code));
        log.info(() -> "Scan complete. Found " + results.size() + " codes.");
        return results;
    }

    /** Errors that mean the vehicle cannot be reached at all, so the scan fails. */
    private static boolean isFatal(ObdError error) {
        return error == ObdError.LINK_LOST || error == ObdError.TIMEOUT || error == ObdError.CANCELLED
                || error == ObdError.ADAPTER_NOT_RESPONDING;
    }

    private static <T> ObdResult<T> await(Consumer<ObdLink.Callback<ObdResult<T>>> request) {
        try {
            return LinkRequests.await(request, LinkRequests.DEFAULT_TIMEOUT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        } catch (TimeoutException e) {
            throw new CompletionException(e);
        }
    }

    private int getTypePriority(CodeType type) {
        switch (type) {
            case PERMANENT: return 0;
            case CONFIRMED: return 1;
            case PENDING: return 2;
            default: return 3;
        }
    }

    /** True while a scan runs. */
    public boolean isScanning() {
        return isScanning.get();
    }
}
