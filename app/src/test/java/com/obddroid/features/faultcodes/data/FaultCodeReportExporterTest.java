package com.obddroid.features.faultcodes.data;

import static org.junit.Assert.assertEquals;

import com.obddroid.services.FaultCodeService.CodeType;
import com.obddroid.services.FaultCodeService.FaultCodeInfo;

import org.junit.Test;

/** obd-ms6t: the CSV report names the control unit of each code. */
public class FaultCodeReportExporterTest {

    @Test
    public void theCsvHasTheControlUnit() {
        assertEquals("Code,Description,Status,Type,Freeze Frame,Control Unit", FaultCodeReportExporter.CSV_COLUMNS);
        assertEquals("U0100,\"Lost, no answer\",Confirmed,CONFIRMED,Yes,7E9",
            FaultCodeReportExporter.csvRow(code(CodeType.CONFIRMED, true, 0x7E9)));
        assertEquals("U0100,\"Lost, no answer\",Permanent,PERMANENT,No,",
            FaultCodeReportExporter.csvRow(code(CodeType.PERMANENT, false, -1)));
    }

    private static FaultCodeInfo code(CodeType type, boolean hasFreeze, int ecu) {
        return new FaultCodeInfo("U0100", "Lost, no answer", type == CodeType.PENDING, hasFreeze, ecu, type);
    }
}
