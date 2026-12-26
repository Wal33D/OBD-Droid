package com.obddroid.features.faultcodes.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import com.obddroid.services.FaultCodeService.CodeType;
import com.obddroid.services.FaultCodeService.FaultCodeInfo;

import org.json.JSONObject;
import org.junit.Test;

/**
 * obd-ms6t: the CSV report names the control unit of each code. obd-mk5z: a report does not claim a
 * freeze frame that nobody read.
 */
public class FaultCodeReportExporterTest {

    @Test
    public void theCsvHasTheControlUnit() {
        assertEquals("Code,Description,Status,Type,Freeze Frame,Control Unit", FaultCodeReportExporter.CSV_COLUMNS);
        assertEquals("U0100,\"Lost, no answer\",Confirmed,CONFIRMED,Not checked,7E9",
            FaultCodeReportExporter.csvRow(code(CodeType.CONFIRMED, true, 0x7E9)));
        assertEquals("U0100,\"Lost, no answer\",Permanent,PERMANENT,Not checked,",
            FaultCodeReportExporter.csvRow(code(CodeType.PERMANENT, false, -1)));
    }

    @Test
    public void confirmedCodesWithoutAReadFrameClaimNone() throws Exception {
        for (String name : new String[] {"P0300", "P0420"}) {
            FaultCodeInfo confirmed = new FaultCodeInfo(name, "Test", false, true, 0x7E8, CodeType.CONFIRMED);

            assertEquals(name + ",Test,Confirmed,CONFIRMED,Not checked,7E8",
                FaultCodeReportExporter.csvRow(confirmed));
            JSONObject item = FaultCodeReportExporter.jsonItem(confirmed);
            assertEquals(name, item.getString("code"));
            assertFalse(item.has("hasFreezeFrame"));
        }
    }

    private static FaultCodeInfo code(CodeType type, boolean mayHaveFreeze, int ecu) {
        return new FaultCodeInfo("U0100", "Lost, no answer", type == CodeType.PENDING, mayHaveFreeze, ecu, type);
    }
}
