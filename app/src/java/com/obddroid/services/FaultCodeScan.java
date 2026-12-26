package com.obddroid.services;

import com.obddroid.connection.LinkRequests;
import com.obddroid.link.ObdError;
import com.obddroid.services.FaultCodeService.CodeType;
import com.obddroid.services.FaultCodeService.FaultCodeInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What a fault code scan read, list by list. A list that could not be read is unknown, not empty,
 * so the screens and the reports name it instead of counting no codes in it (obd-qu5). The same
 * goes for a list that one control unit answered and another did not give in full (obd-2dwj).
 */
public final class FaultCodeScan {

    /** The heading when no code was found but a list is missing: neither "codes" nor "no codes". */
    public static final String NOT_FULLY_READ = "Fault codes not fully read";

    private final ScannedCar car;
    private final List<FaultCodeInfo> codes;
    private final Set<CodeType> requested;
    private final Map<CodeType, ObdError> errors;
    private final Map<CodeType, String> unreadParts;

    /**
     * @param car       the car the codes were read from, and when
     * @param codes     the codes of all lists that were read, in display order
     * @param requested the lists the scan asked for
     * @param errors    the lists that gave no answer, with the reason
     * @param unreadParts the lists that were answered only in part, with what is missing
     *                    ({@link LinkRequests#unreadParts})
     */
    public FaultCodeScan(ScannedCar car, List<FaultCodeInfo> codes, Set<CodeType> requested,
                         Map<CodeType, ObdError> errors, Map<CodeType, String> unreadParts) {
        this.car = car;
        this.codes = Collections.unmodifiableList(new ArrayList<>(codes));
        this.requested = Collections.unmodifiableSet(EnumSet.copyOf(requested));
        Map<CodeType, ObdError> copy = new EnumMap<>(CodeType.class);
        copy.putAll(errors);
        this.errors = Collections.unmodifiableMap(copy);
        Map<CodeType, String> parts = new EnumMap<>(CodeType.class);
        parts.putAll(unreadParts);
        this.unreadParts = Collections.unmodifiableMap(parts);
    }

    /** The car the codes were read from, and when; not always the car connected now. */
    public ScannedCar car() {
        return car;
    }

    /** The codes found, permanent first, then confirmed, then pending. */
    public List<FaultCodeInfo> codes() {
        return codes;
    }

    /** Why a list was not answered, or null if it was. */
    public ObdError error(CodeType type) {
        return errors.get(type);
    }

    /**
     * The lists the user has to be told about, in the order they were asked for. A vehicle without
     * permanent codes (Service 0A came late to the standard) is normal and not among them.
     */
    public List<CodeType> notRead() {
        List<CodeType> out = new ArrayList<>();
        for (Map.Entry<CodeType, ObdError> e : errors.entrySet()) {
            if (e.getKey() != CodeType.PERMANENT || !LinkRequests.vehicleDeclined(e.getValue())) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    /** What is missing from a list that was answered only in part, or null if nothing is. */
    public String unreadPart(CodeType type) {
        return unreadParts.get(type);
    }

    /** True if there is nothing to tell the user about: no list is missing, in whole or in part. */
    public boolean isComplete() {
        return unreadParts.isEmpty() && notRead().isEmpty();
    }

    /** True only if the vehicle answered both the stored and the pending list in full, and with no code. */
    public boolean confirmsNoCodes() {
        return codes.isEmpty() && answered(CodeType.CONFIRMED) && answered(CodeType.PENDING);
    }

    private boolean answered(CodeType type) {
        return requested.contains(type) && !errors.containsKey(type) && !unreadParts.containsKey(type);
    }

    public int count(CodeType type) {
        int n = 0;
        for (FaultCodeInfo code : codes) {
            if (code.type == type) {
                n++;
            }
        }
        return n;
    }

    /**
     * One part per list: "1 confirmed, pending not read (BUS_ERROR), 0 permanent". A count that may
     * be too low says so: "1 confirmed (partly read, control unit 7E9: MALFORMED_RESPONSE)".
     */
    public String countsText() {
        List<CodeType> notRead = notRead();
        List<String> parts = new ArrayList<>();
        for (CodeType type : requested) {
            if (notRead.contains(type)) {
                parts.add(notReadText(type));
            } else {
                String unread = unreadPart(type);
                parts.add(count(type) + " " + label(type) + (unread == null ? "" : " (partly read, " + unread + ")"));
            }
        }
        return String.join(", ", parts);
    }

    /** The lists that were not read: "pending not read (BUS_ERROR)"; empty if none is missing. */
    public String notReadText() {
        List<String> parts = new ArrayList<>();
        for (CodeType type : notRead()) {
            parts.add(notReadText(type));
        }
        return String.join(", ", parts);
    }

    /** The lists read in part: "pending partly read (control unit 7E9: MALFORMED_RESPONSE)", or empty. */
    public String partlyReadText() {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<CodeType, String> e : unreadParts.entrySet()) {
            parts.add(label(e.getKey()) + " partly read (" + e.getValue() + ")");
        }
        return String.join(", ", parts);
    }

    /** {@link #notReadText} and {@link #partlyReadText} together; empty if the scan is complete. */
    public String missingText() {
        String notRead = notReadText();
        String partlyRead = partlyReadText();
        return notRead + (notRead.isEmpty() || partlyRead.isEmpty() ? "" : ", ") + partlyRead;
    }

    private String notReadText(CodeType type) {
        return label(type) + " not read (" + errors.get(type) + ")";
    }

    private static String label(CodeType type) {
        return type.name().toLowerCase(Locale.ROOT);
    }
}
