package com.obddroid.custompid;

import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueStore;

import java.util.Locale;

/**
 * Turns a CustomPid into a custom value for the value store: a {@link ValueDefinition} under
 * service 01 and a reserved PID (0xF100-0xF1FF, protocol-spec.md 6.4) plus the request the user
 * typed.
 *
 * @author Wal33D
 */
public class CustomPidAdapter {

    /** The field every custom value uses; a custom PID has one value. */
    public static final String FIELD = "value";

    /**
     * Convert a CustomPid to a custom value.
     *
     * @param customPid   The custom PID to convert
     * @param reservedPid Its key in the value store, 0xF100-0xF1FF
     * @return the definition and request
     * @throws IllegalArgumentException if the link does not send the request
     *     ({@link CustomPidRequest}) or the reserved PID is invalid
     */
    public static CustomValue toCustomValue(CustomPid customPid, int reservedPid) {
        String refusal = CustomPidRequest.refusal(customPid.getPidHex());
        if (refusal != null) {
            throw new IllegalArgumentException(refusal);
        }
        if (!ValueStore.isReserved(ValueStore.RESERVED_SERVICE, reservedPid)) {
            throw new IllegalArgumentException("not a reserved PID: " + Integer.toHexString(reservedPid));
        }
        ValueDefinition.Builder b = ValueDefinition.builder(ValueDefinition.Source.CUSTOM,
                        ValueStore.RESERVED_SERVICE, reservedPid, FIELD)
                .label(customPid.getName())
                .description(customPid.getDescription())
                .mnemonic(generateMnemonic(customPid))
                .unitMetric(customPid.getUnits())
                .decimals(getDecimals(customPid))
                .pollPeriodMillis(Math.max(0, customPid.getUpdatePeriod()))
                .formula(customPid.getFormula());
        // Both limits 0 means "not set"; a minimum at or above the maximum is no range either.
        // Otherwise the limits go through as they are, 0 and negative ones too (ui-spec.md 2.4).
        if (customPid.getMinValue() < customPid.getMaxValue()) {
            b.range(customPid.getMinValue(), customPid.getMaxValue());
        }
        return new CustomValue(b.build(), customPid.getPidHex());
    }

    /**
     * Generate a unique mnemonic for a custom PID
     * Format: custom_<make>_<name>_<pid>
     *
     * @param pid Custom PID
     * @return Unique mnemonic string
     */
    private static String generateMnemonic(CustomPid pid) {
        StringBuilder mnemonic = new StringBuilder("custom_");

        // Add manufacturer prefix if available
        if (pid.getVehicleMake() != null && !pid.getVehicleMake().isEmpty()) {
            mnemonic.append(pid.getVehicleMake().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_"));
            mnemonic.append("_");
        }

        // Add sanitized name
        String name = pid.getName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
        mnemonic.append(name);

        // Add PID hex for uniqueness
        mnemonic.append("_");
        mnemonic.append(pid.getPidHex().toLowerCase(Locale.ROOT));

        return mnemonic.toString();
    }

    /**
     * Decimal places to show, by unit
     *
     * @param pid Custom PID
     * @return decimal places
     */
    static int getDecimals(CustomPid pid) {
        String units = pid.getUnits();

        if (units == null || units.isEmpty()) {
            return 2;
        }

        switch (units.toLowerCase(Locale.ROOT)) {
            case "rpm":
            case "km/h":
            case "mph":
            case "%":
                return 0;

            case "°c":
            case "°f":
            case "v":           // Voltage
            case "a":           // Current
            case "psi":
            case "kpa":
            case "bar":
                return 1;

            default:
                return 2;
        }
    }

    /**
     * Check if a custom PID is compatible with current vehicle
     *
     * @param pid Custom PID to check
     * @param vehicleMake Current vehicle make
     * @param vehicleModel Current vehicle model
     * @param vehicleYear Current vehicle year
     * @return true if PID matches vehicle or is universal
     */
    public static boolean isCompatible(CustomPid pid, String vehicleMake, String vehicleModel, int vehicleYear) {
        return pid.matchesVehicle(vehicleMake, vehicleModel, vehicleYear);
    }

    /**
     * Convert a raw OBD response to physical value using custom PID
     *
     * @param pid Custom PID with formula
     * @param bytes OBD response bytes
     * @return Converted physical value
     * @throws PidFormulaParser.FormulaException if formula evaluation fails
     */
    public static double evaluateResponse(CustomPid pid, int[] bytes) throws PidFormulaParser.FormulaException {
        return PidFormulaParser.evaluate(pid.getFormula(), bytes);
    }

    /**
     * Validate that a custom PID can be converted to a custom value
     *
     * @param pid Custom PID to validate
     * @return true if valid, false otherwise
     */
    public static boolean isValid(CustomPid pid) {
        return pid != null && notReadReason(pid) == null;
    }

    /**
     * Why a saved custom PID can not be read, for the custom PID list. A PID saved by an earlier
     * version can have a request or a formula that is refused now; it is kept as it was saved.
     *
     * @param pid Custom PID to check
     * @return the reason, or null if the PID is valid ({@link #isValid})
     */
    public static String notReadReason(CustomPid pid) {
        String request = CustomPidRequest.refusal(pid.getPidHex());
        if (request != null) {
            return request;
        }
        String formula = PidFormulaParser.refusal(pid.getFormula());
        if (formula != null) {
            return "the formula is not valid: " + formula;
        }
        return pid.getName() == null || pid.getName().isEmpty() ? "the PID has no name" : null;
    }
}
