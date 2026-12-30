package com.obddroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Looper;

import androidx.preference.PreferenceManager;

import com.obddroid.connection.LinkService;
import com.obddroid.ecu.DTCDatabaseCodeList;
import com.obddroid.ecu.DtcDescriptions;
import com.obddroid.services.VehicleManager;
import com.obddroid.services.discovery.DiscoveryManager;
import com.obddroid.utils.OnlineVinDecoding;
import com.obddroid.utils.VehicleData;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * obd-foih: the application alone, without any screen, does the work a car needs. The real VIN database of
 * the app is copied and opened; nothing leaves the machine.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StartUpWorkTest {

    private static final String VIN = "1HGBH41JXMN109186"; // the standard test VIN

    private Application app;

    @Before
    public void startTheApp() {
        app = RuntimeEnvironment.getApplication();
        PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean(OnlineVinDecoding.KEY, false).commit();
        forgetTheLastApp();
        app.onCreate();
    }

    /** What lives as long as the process is still there from the test before. */
    @After
    public void forgetTheLastApp() {
        DiscoveryManager.getInstance().shutdown();
        ReflectionHelpers.<List<?>>getField(LinkService.get(), "listeners").clear();
        ReflectionHelpers.setStaticField(VehicleManager.class, "instance", null);
        DtcDescriptions.install(null);
    }

    @Test
    public void aVinSetRightAfterTheStartIsDecoded() throws Exception {
        VehicleManager.getInstance().setVIN(VIN);
        assertHondaDecoded();
    }

    @Test
    public void aDiscoverySessionCanStart() {
        DiscoveryManager.getInstance().startSession("Invented adapter");
        assertTrue(DiscoveryManager.getInstance().isSessionActive());
    }

    @Test
    public void aTroubleCodeHasItsText() {
        assertNotNull(DtcDescriptions.current().describe("P0420"));
    }

    /** The old home screen still does the same work after the application, until obd-7ba.9. */
    @Test
    public void aSecondRunOfTheSameWorkChangesNothing() throws Exception {
        VehicleManager vehicles = VehicleManager.getInstance();
        Object decoder = ReflectionHelpers.getField(vehicles, "vinDecoder");
        List<?> listeners = ReflectionHelpers.getField(vehicles, "listeners");
        List<?> before = new ArrayList<>(listeners);
        String text = DtcDescriptions.current().describe("P0420");
        vehicles.setVIN(VIN);

        assertSame(vehicles, VehicleManager.getInstance(app));
        vehicles.prewarmDatabase();
        DiscoveryManager.getInstance().initialize(app);
        DtcDescriptions.install(new DTCDatabaseCodeList(app));

        assertSame(decoder, ReflectionHelpers.getField(vehicles, "vinDecoder"));
        assertEquals(before, listeners);
        assertEquals(text, DtcDescriptions.current().describe("P0420"));
        assertHondaDecoded();
    }

    private static void assertHondaDecoded() throws InterruptedException {
        VehicleManager vehicles = VehicleManager.getInstance();
        List<String> errors = new ArrayList<>();
        vehicles.addListener(new VehicleManager.SimpleVehicleChangeListener() {
            @Override
            public void onDecodingError(String error) {
                errors.add(error);
            }
        });
        long end = System.currentTimeMillis() + 60_000;
        while (vehicles.getCurrentVehicleData() == null && errors.isEmpty() && System.currentTimeMillis() < end) {
            Thread.sleep(20);
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertEquals("decoding failed", new ArrayList<String>(), errors);
        VehicleData car = vehicles.getCurrentVehicleData();
        assertNotNull("not decoded in a minute", car);
        assertFalse(car.getMake().isEmpty());
        assertEquals("HONDA", car.getMake().toUpperCase(Locale.ROOT));
    }
}
