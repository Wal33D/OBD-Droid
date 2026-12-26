package com.obddroid.ui.activities;

import static com.obddroid.services.FakeDtcLink.NONE;
import static com.obddroid.services.FakeDtcLink.STORED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;

import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import com.obddroid.R;
import com.obddroid.connection.ObdLink;
import com.obddroid.services.FakeDtcLink;
import com.obddroid.services.FaultCodeService;
import com.obddroid.services.ScannedCar;
import com.obddroid.services.ScannedCar.Connected;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.TimeUnit;

/** obd-tggi: the codes of one car are not used on another. */
public class FaultCodesOtherCarTest {

    private FaultCodesActivity page;
    private Connected connected = Connected.THIS_CAR;
    private int clears;

    @Before
    public void openPageWithAScan() throws Exception {
        // The activity's lifecycle asks for the main thread, which the stub android.jar does not have
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override
            public void executeOnDiskIO(Runnable runnable) {
                runnable.run();
            }

            @Override
            public void postToMainThread(Runnable runnable) {
                runnable.run();
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        });
        page = new FaultCodesActivity() {
            @Override
            public <T extends View> T findViewById(int id) {
                return null;  // no window here, so no message is drawn
            }

            @Override
            ScannedCar.Connected connectedTo(ScannedCar car) {
                return connected;
            }

            @Override
            void showEmptyState() {
                currentScan = null;  // the rest of it needs the views
            }
        };
        page.progressBar = new ProgressBar(null);
        page.scanButton = new Button(null);
        page.emptyView = new LinearLayout(null);
        page.currentScan = new FakeDtcLink().lists(STORED, NONE, NONE).service()
                .scanAllCodes().get(10, TimeUnit.SECONDS);
        page.currentCodes = page.currentScan.codes();

        ObdLink link = new FakeDtcLink().on("clearDtcs", NONE).link();
        page.faultCodeService = new FaultCodeService(() -> {
            clears++;
            return true;
        }, () -> link);
    }

    @After
    public void giveTheMainThreadBack() {
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void anotherCarTakesTheCodesOffThePage() {
        connected = Connected.OTHER_CAR;
        assertTrue(page.dropCodesOfAnotherCar());
        assertNull(page.currentScan);
        assertTrue(page.currentCodes.isEmpty());
        assertFalse(page.dropCodesOfAnotherCar());  // said once
    }

    @Test
    public void theCodesStayReadableForTheSameCarAndWithoutAVehicle() {
        assertFalse(page.dropCodesOfAnotherCar());
        connected = Connected.NONE;
        assertFalse(page.dropCodesOfAnotherCar());
        assertNotNull(page.currentScan);
        assertEquals(1, page.currentCodes.size());
    }

    @Test
    public void theScannedCarCanBeCleared() {
        page.clearConfirmed();
        assertEquals(1, clears);
    }

    @Test
    public void clearIsRefusedBeforeTheQuestionOnAnotherCarAndWithoutAVehicle() {
        // The stub android.jar has no dialog: a clear that gets as far as the question fails here
        connected = Connected.NONE;
        page.clearCodes();
        assertEquals(1, page.currentCodes.size());

        connected = Connected.OTHER_CAR;
        page.clearCodes();
        assertTrue(page.currentCodes.isEmpty());
        assertEquals(0, clears);
    }

    @Test
    public void aChangeOfCarWhileTheQuestionIsOpenStopsTheClear() {
        connected = Connected.NONE;
        page.clearConfirmed();
        connected = Connected.OTHER_CAR;
        page.clearConfirmed();
        assertEquals(0, clears);
    }

    @Test
    public void theFreezeFrameIsReadOnlyFromTheScannedCar() {
        assertEquals(0, FaultCodeDetailsActivity.freezeFrameRefusal(Connected.THIS_CAR, true));
        assertEquals(R.string.fault_codes_freeze_not_available,
                FaultCodeDetailsActivity.freezeFrameRefusal(Connected.THIS_CAR, false));
        assertEquals(R.string.fault_codes_freeze_other_car,
                FaultCodeDetailsActivity.freezeFrameRefusal(Connected.OTHER_CAR, true));
        assertEquals(R.string.fault_codes_freeze_connect_first,
                FaultCodeDetailsActivity.freezeFrameRefusal(Connected.NONE, true));
    }

    @Test
    public void theWebSearchNamesTheScannedCarOrNone() {
        assertEquals("2001 Test Car P0301", FaultCodeDetailsActivity.searchQuery("P0301", "2001 TEST-CAR"));
        assertEquals("P0301", FaultCodeDetailsActivity.searchQuery("P0301", null));
    }

    @Test
    public void coPilotIsToldTheScannedCarOrNone() {
        assertTrue(FaultCodeUiHelper.coPilotMessage("P0301", "Misfire", "2001 Test A")
                .startsWith("I have a fault code: P0301 - Misfire\n\nVehicle: 2001 Test A\n\n"));
        assertFalse(FaultCodeUiHelper.coPilotMessage("P0301", "Misfire", null).contains("Vehicle:"));
    }
}
