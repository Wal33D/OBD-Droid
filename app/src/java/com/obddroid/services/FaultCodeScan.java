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
 * so the screens and the reports name it instead of counting no codes in it (obd-qu5).
 */
public final class FaultCodeScan {

    /** The heading when no code was found but a list is missing: neither "codes" nor "no codes". */
    public static final String NOT_FULLY_READ = "Fault codes not fully read";

    private final List<FaultCodeInfo> codes;
    private final Set<CodeType> requested;
    private final Map<CodeType, ObdError> errors;

    /**
     * @param codes     the codes of all lists that were read, in display order
     * @param requested the lists the scan asked for
     * @param errors    the lists that gave no answer, with the reason
     */
    public FaultCodeScan(List<FaultCodeInfo> codes, Set<CodeType> requested, Map<CodeType, ObdError> errors) {
        this.codes = Collections.unmodifiableList(new ArrayList<>(codes));
        this.requested = Collections.unmodifiableSet(EnumSet.copyOf(requested));
        Map<CodeType, ObdError> copy = new EnumMap<>(CodeType.class);
        copy.putAll(errors);
        this.errors = Collections.unmodifiableMap(copy);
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

    /** True only if the vehicle answered both the stored and the pending list, and with no code. */
    public boolean confirmsNoCodes() {
        return codes.isEmpty() && answered(CodeType.CONFIRMED) && answered(CodeType.PENDING);
    }

    private boolean answered(CodeType type) {
        return requested.contains(type) && !errors.containsKey(type);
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

    /** One part per list: "1 confirmed, pending not read (BUS_ERROR), 0 permanent". */
    public String countsText() {
        List<CodeType> notRead = notRead();
        List<String> parts = new ArrayList<>();
        for (CodeType type : requested) {
            parts.add(notRead.contains(type) ? notReadText(type) : count(type) + " " + label(type));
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

    private String notReadText(CodeType type) {
        return label(type) + " not read (" + errors.get(type) + ")";
    }

    private static String label(CodeType type) {
        return type.name().toLowerCase(Locale.ROOT);
    }
}
