package com.obddroid.ui.activities;

import static com.obddroid.services.FakeDtcLink.NONE;
import static org.junit.Assert.assertEquals;

import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;

import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import com.obddroid.connection.ObdLink;
import com.obddroid.services.FakeDtcLink;
import com.obddroid.services.FaultCodeService;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** obd-rpc2: after the vehicle refuses a clear, the page still takes scans and clears. */
public class FaultCodesClearRefusedTest {

    private FaultCodesActivity page;
    private int requests;

    @Before
    public void openPage() {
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
        };
        // The stub runOnUiThread drops what the page posts, so each test gives the vehicle's answer itself
        ObdLink link = new FakeDtcLink().lists(NONE, NONE, NONE).on("clearDtcs", NONE).link();
        page.progressBar = new ProgressBar(null);
        page.scanButton = new Button(null);
        page.emptyView = new LinearLayout(null);
        // The page asks this once for each scan or clear that it lets through
        page.faultCodeService = new FaultCodeService(() -> {
            requests++;
            return true;
        }, () -> link);
    }

    @After
    public void giveTheMainThreadBack() {
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void aScanIsIgnoredWhileTheClearIsUnderWay() {
        page.performClearCodes();
        page.startScan();

        assertEquals(1, requests);
    }

    @Test
    public void aScanRunsAfterTheVehicleRefusedTheClear() {
        page.performClearCodes();
        page.handleClearRefused();
        page.startScan();

        assertEquals(2, requests);
    }
}
