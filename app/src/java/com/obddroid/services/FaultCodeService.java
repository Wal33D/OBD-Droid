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
import com.obddroid.utils.Futures;
import com.obddroid.utils.VehicleData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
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

    /** Follows the text of a maker-defined code that is not from the list of the car's own maker. */
    static final String DIFFERS_BY_MAKER = " (maker-specific code: the meaning can differ by maker)";

    private final ExecutorService scanExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "FaultCodeService");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean isScanning = new AtomicBoolean(false);
    private volatile CompletableFuture<FaultCodeScan> currentScan;
    private final BooleanSupplier vehicleReachable;
    private final Supplier<ObdLink> link;

    /** Reads through the app's active link. */
    public FaultCodeService() {
        this(() -> LinkService.get().isVehicleReachable(), () -> LinkService.get().link());
    }

    /** Reads through a link of the caller's; for tests. */
    public FaultCodeService(BooleanSupplier vehicleReachable, Supplier<ObdLink> link) {
        this.vehicleReachable = vehicleReachable;
        this.link = link;
    }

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
        /**
         * True when it makes sense to ask the vehicle for a freeze frame, as for every confirmed code.
         * Not that there is one: a control unit normally keeps a frame for one code, or for none.
         */
        public final boolean mayHaveFreeze;
        /** The ECU that reported the code, or -1 when unknown. */
        public final int ecu;
        public final CodeType type;

        public FaultCodeInfo(String code, String description, boolean isPending, boolean mayHaveFreeze, int ecu) {
            this(code, description, isPending, mayHaveFreeze, ecu,
                 isPending ? CodeType.PENDING : CodeType.CONFIRMED);
        }

        public FaultCodeInfo(String code, String description, boolean isPending, boolean mayHaveFreeze, int ecu, CodeType type) {
            this.code = code;
            this.description = description;
            this.isPending = isPending;
            this.mayHaveFreeze = mayHaveFreeze;
            this.ecu = ecu;
            this.type = type;
        }

        /** The control unit that reported the code, as hex ("7E8"), or "" when unknown. */
        public String ecuText() {
            return ecu < 0 ? "" : String.format(Locale.ROOT, "%X", ecu);
        }

        /** A screen entry for a DTC read from the vehicle, with its description. */
        public static FaultCodeInfo of(Dtc dtc) {
            CodeType type = CodeType.of(dtc.kind());
            return new FaultCodeInfo(dtc.code(), describe(dtc.code()), type == CodeType.PENDING,
                    type == CodeType.CONFIRMED, dtc.ecu(), type);
        }
    }

    /** The description of a code on the connected car, or {@link #UNKNOWN_DESCRIPTION}. */
    public static String describe(String code) {
        VehicleData vehicle = VehicleManager.getInstance().getCurrentVehicleData();
        return describe(code, vehicle != null ? vehicle.make : null, DtcDescriptions.current());
    }

    /**
     * The description of a code on a car of this make (null when not known). A maker-defined code
     * that the maker's own list does not have keeps the generic text, and says that it may not fit.
     */
    static String describe(String code, String make, DtcDescriptions descriptions) {
        boolean makerDefined = isMakerDefined(code);
        String own = makerDefined ? descriptions.describeForMake(code, make) : null;
        if (own != null) {
            return own;
        }
        String generic = descriptions.describe(code);
        return (generic != null ? generic : UNKNOWN_DESCRIPTION) + (makerDefined ? DIFFERS_BY_MAKER : "");
    }

    /**
     * True for the codes that SAE J2012 leaves to the makers: P1, P30 to P33, B1, B2, C1, C2, U1
     * and U2. All others mean the same on every car.
     */
    static boolean isMakerDefined(String code) {
        return code != null && code.toUpperCase(Locale.ROOT).matches("(P1|P3[0-3]|[BCU][12]).*");
    }

    /** Scan for confirmed (Service 03) fault codes. */
    public CompletableFuture<FaultCodeScan> scanFaultCodes() {
        return startScan(EnumSet.of(CodeType.CONFIRMED));
    }

    /** Scan for pending (Service 07) fault codes. */
    public CompletableFuture<FaultCodeScan> scanPendingCodes() {
        return startScan(EnumSet.of(CodeType.PENDING));
    }

    /** Scan for permanent (Service 0A) fault codes. */
    public CompletableFuture<FaultCodeScan> scanPermanentCodes() {
        return startScan(EnumSet.of(CodeType.PERMANENT));
    }

    /**
     * Scan for confirmed, pending and permanent codes in one go. The scan fails if the confirmed
     * codes cannot be read. If only another list cannot be read, the result has the codes that were
     * read and names the missing list ({@link FaultCodeScan#notRead()}). A list that only some
     * control units gave in full keeps its codes and is named too ({@link FaultCodeScan#unreadPart}).
     */
    public CompletableFuture<FaultCodeScan> scanAllCodes() {
        return startScan(EnumSet.allOf(CodeType.class));
    }

    /**
     * Clears all fault codes (Service 04). Only call this after the user confirmed it.
     *
     * @return completes with true when the ECU accepted the clear
     */
    public CompletableFuture<Boolean> clearFaultCodes() {
        if (!vehicleReachable.getAsBoolean()) {
            return Futures.failed(new IllegalStateException("No vehicle connection"));
        }
        return CompletableFuture.supplyAsync(() -> {
            ObdResult<ClearResult> r = await(cb -> link.get()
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

    private CompletableFuture<FaultCodeScan> startScan(EnumSet<CodeType> types) {
        if (!vehicleReachable.getAsBoolean()) {
            log.warning("Cannot scan: no vehicle connection (" + LinkService.get().vehicleStatus() + ")");
            return Futures.failed(new IllegalStateException(
                    "Connection not ready for scanning. Status: " + LinkService.get().vehicleStatus()));
        }

        if (!isScanning.compareAndSet(false, true)) {
            log.warning("Scan already in progress - returning existing future");
            return currentScan != null
                ? currentScan
                : Futures.failed(new IllegalStateException("Scan already in progress"));
        }

        ScannedCar car = ScannedCar.connectedNow();
        CompletableFuture<FaultCodeScan> future =
                CompletableFuture.supplyAsync(() -> executeScan(types, car), scanExecutor);
        currentScan = future;
        future.whenComplete((result, throwable) -> isScanning.set(false));
        return future;
    }

    private FaultCodeScan executeScan(EnumSet<CodeType> types, ScannedCar carAtStart) {
        log.info("Starting fault code scan for " + types);
        List<FaultCodeInfo> results = new ArrayList<>();
        Map<CodeType, ObdError> errors = new EnumMap<>(CodeType.class);
        Map<CodeType, String> unreadParts = new EnumMap<>(CodeType.class);
        ObdError gone = null;
        for (CodeType type : types) {
            ObdResult<List<Dtc>> r = gone != null ? ObdResult.failure(gone) : read(type);
            String unread = LinkRequests.unreadParts(r);
            // Also when one unit has no such list and the reply of another could not be read
            boolean partlyRead = !unread.isEmpty() && (r.isOk() || LinkRequests.vehicleDeclined(r.error()));
            if (partlyRead) {
                log.info(type + " partly read: " + unread);
                unreadParts.put(type, unread);
            }
            if (!r.isOk()) {
                log.info(type + ": " + r.error());
                if (partlyRead) {
                    continue;
                }
                // Without the first list (the stored codes, in a full scan) there is no result
                if (type == types.iterator().next() && !LinkRequests.vehicleDeclined(r.error())) {
                    throw new CompletionException(new IllegalStateException(
                            "Reading " + type + " codes failed: " + r.error()));
                }
                errors.put(type, r.error());
                if (LinkRequests.connectionGone(r.error())) {
                    gone = r.error();
                }
                continue;
            }
            // Two control units can report the same code; the same unit reporting it twice is one code
            Set<String> seen = new HashSet<>();
            for (Dtc dtc : r.value()) {
                if (seen.add(dtc.code() + "/" + dtc.ecu())) {
                    results.add(FaultCodeInfo.of(dtc));
                }
            }
            log.info(type + ": " + seen.size() + " codes");
        }

        // Permanent first, then confirmed, then pending; alphabetical within a type, then by unit.
        results.sort(Comparator
            .comparing((FaultCodeInfo code) -> getTypePriority(code.type))
            .thenComparing(code -> code.code)
            .thenComparing(code -> code.ecu));
        FaultCodeScan scan = new FaultCodeScan(carAtStart.atEnd(ScannedCar.connectedNow()), results, types,
                errors, unreadParts);
        log.info("Scan complete: " + scan.countsText());
        return scan;
    }

    private ObdResult<List<Dtc>> read(CodeType type) {
        try {
            return LinkRequests.awaitResultAcrossReset(cb -> link.get().readDtcs(type.kind(), cb));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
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
