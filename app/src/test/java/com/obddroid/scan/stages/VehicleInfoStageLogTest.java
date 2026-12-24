package com.obddroid.scan.stages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.StageResult;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** The scan stage that reads the VIN never writes it in full to the log (obd-a0w). */
public class VehicleInfoStageLogTest {

    /** The documentation example VIN, no real vehicle. */
    private static final String VIN = "1HGBH41JXMN109186";
    private static final String CALIBRATION_ID = "CALID-0123456789";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final Logger logger = Logger.getLogger(VehicleInfoStage.class.getName());
    private final List<String> logged = new ArrayList<>();
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logged.add(record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };
    private Level levelBefore;

    @Before
    public void captureTheLog() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
    }

    @After
    public void releaseTheLog() {
        logger.removeHandler(handler);
        logger.setLevel(levelBefore);
    }

    @Test
    public void theLogMasksTheVinAndTheResultKeepsIt() throws Exception {
        StageResult result = new VehicleInfoStage().execute(scanContext());

        assertTrue(result.isSuccess());
        assertEquals(2, result.getData().getInt("count"));
        assertEquals(VIN, result.getData().getJSONArray("vids").getJSONObject(0).getString("value"));
        assertTrue(result.getMessage().contains("(VIN: " + VIN + ")"));

        String log = String.join("\n", logged);
        assertFalse(log, log.contains(VIN));
        assertTrue(log, log.contains("Vehicle Identification Number = ***9186"));
        assertTrue(log, log.contains("(VIN: ***9186)"));
        assertTrue("other items stay readable: " + log, log.contains("Calibration ID = " + CALIBRATION_ID));
    }

    private ScanContext scanContext() {
        Context context = new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return null;
            }

            @Override
            public File getExternalFilesDir(String type) {
                return folder.getRoot();
            }
        };
        return new ScanContext(context, "scan-test", link(), null);
    }

    /** A link that knows a VIN and a calibration ID and declines everything else. */
    @SuppressWarnings("unchecked")
    private static ObdLink link() {
        return (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(),
            new Class<?>[] {ObdLink.class}, (proxy, method, args) -> {
                if (!"vehicleInfo".equals(method.getName())) {
                    throw new UnsupportedOperationException(method.getName());
                }
                int infoType = (Integer) args[0];
                ObdLink.Callback<ObdResult<List<VehicleInfo>>> callback =
                    (ObdLink.Callback<ObdResult<List<VehicleInfo>>>) args[1];
                if (infoType == VehicleInfo.VIN) {
                    callback.onResult(ObdResult.ok(answer(infoType, VIN)));
                } else if (infoType == VehicleInfo.CALIBRATION_ID) {
                    callback.onResult(ObdResult.ok(answer(infoType, CALIBRATION_ID)));
                } else {
                    callback.onResult(ObdResult.failure(ObdError.TIMEOUT));
                }
                return null;
            });
    }

    private static List<VehicleInfo> answer(int infoType, String text) {
        int[] payload = new int[3 + text.length()];
        payload[0] = 0x49;
        payload[1] = infoType;
        payload[2] = 1;
        for (int i = 0; i < text.length(); i++) {
            payload[3 + i] = text.charAt(i);
        }
        return VehicleInfoDecoder.decode(infoType,
            Collections.singletonList(EcuMessage.of(0x7E8, payload)), true);
    }
}
