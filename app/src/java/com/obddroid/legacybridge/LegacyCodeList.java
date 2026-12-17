package com.obddroid.legacybridge;

import com.obddroid.ecu.DtcDescriptions;
import com.obddroid.ecu.EcuCodeItem;
import com.obddroid.ecu.EcuConversions;
import com.obddroid.ecu.ObdCodeList;
import com.obddroid.obd.Messages;

import java.util.HashSet;
import java.util.Set;

/**
 * The old engine's code list over the app's {@link DtcDescriptions}, so the DTCs it decodes
 * carry the same descriptions as the rest of the app. Type conversion only (PLAN.md 5.3);
 * deleted with the old engine (P5).
 */
public final class LegacyCodeList extends ObdCodeList {

    private static final long serialVersionUID = 1L;

    private final transient DtcDescriptions descriptions;

    private LegacyCodeList(DtcDescriptions descriptions) {
        super();
        this.descriptions = descriptions;
    }

    /** Makes the old engine look codes up in {@code descriptions}. */
    public static void install(DtcDescriptions descriptions) {
        LegacyCodeList list = new LegacyCodeList(descriptions);
        ObdCodeList.setDatabaseInstance(list);
        EcuConversions.codeList = list;
    }

    @Override
    public EcuCodeItem get(Number value) {
        if (value == null) {
            return new EcuCodeItem("", Messages.getString("unknown.code"));
        }
        String code = getCode(value);
        String description = descriptions.describe(code);
        if (description == null) {
            description = Messages.getString("customer.specific.trouble.code.see.manual");
        }
        return new EcuCodeItem(code, description);
    }

    /** The database is too large to list. */
    @Override
    public Set<String> values() {
        return new HashSet<>();
    }
}
