package com.obddroid.ecu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

/** obd-r9so: Compare Scans offers the scans of the car on the list. The VINs are invented. */
public class BaselineScansTest {
    private static final String CAR_A = "TESTVINCARA000001";
    private static final String CAR_B = "TESTVINCARB000002";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private EcuScanHistoryManager history;

    @Before
    public void saveOneScanOfEachCar() {
        Context context = new ContextWrapper(null) {
            @Override
            public File getFilesDir() {
                return folder.getRoot();
            }
        };
        history = new EcuScanHistoryManager(context);
        for (String vin : new String[] {CAR_A, CAR_B, null}) {
            assertTrue(history.saveScan(new EcuScan(vin, engine())));
        }
    }

    private static List<EcuInfo> engine() {
        return List.of(new EcuInfo(0x7E8));
    }

    private BaselineScans offeredFor(EcuReport shown, String connectedVin) {
        return new BaselineScans(shown.baselineVin(connectedVin), history);
    }

    @Test
    public void theCarOnTheListComesBeforeTheConnectedCar() {
        List<EcuScan> offered = offeredFor(EcuReport.scanned(CAR_A, null, engine()), CAR_B).list();
        assertEquals(1, offered.size());
        assertEquals(CAR_A, offered.get(0).getVin());
    }

    @Test
    public void theCarOnTheListIsUsedAfterADisconnect() {
        EcuReport shown = EcuReport.scanned(CAR_A, null, engine());
        assertEquals(CAR_A, shown.baselineVin(null));
        assertEquals(CAR_A, shown.baselineVin(""));
    }

    @Test
    public void aListWithoutAVinUsesTheConnectedCar() {
        EcuReport csv = EcuReport.fromCsv("header\n0x7E8,ECM,Engine,,\n", "a.csv");
        assertEquals(CAR_B, offeredFor(csv, CAR_B).list().get(0).getVin());
    }

    @Test
    public void withoutAnyVinNoScanIsOfferedOrDeleted() {
        EcuReport csv = EcuReport.fromCsv("header\n0x7E8,ECM,Engine,,\n", "a.csv");
        assertNull(csv.baselineVin(null));
        assertNull(csv.baselineVin(" "));
        BaselineScans offered = offeredFor(csv, null);
        assertTrue(offered.list().isEmpty());
        offered.clear();
        assertEquals(3, new File(folder.getRoot(), "ecu_history").list().length);
    }

    @Test
    public void clearAllDeletesTheScansOfTheListedCarOnly() {
        BaselineScans offered = offeredFor(EcuReport.scanned(CAR_A, null, engine()), CAR_B);
        offered.clear();
        assertTrue(offered.list().isEmpty());
        assertEquals(1, history.getScansForVin(CAR_B).size());
    }
}
