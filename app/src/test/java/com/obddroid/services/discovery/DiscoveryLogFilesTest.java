package com.obddroid.services.discovery;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.obddroid.services.VehicleManager;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

/**
 * obd-5snh: a debug build keeps the discovery logs of the last 10 sessions with the VIN masked, a
 * release build writes none and deletes those of earlier versions.
 */
public class DiscoveryLogFilesTest {

    private static final String VIN = "1ZZTEST00XY004321"; // invented

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final DiscoveryManager manager = DiscoveryManager.getInstance();
    private Context context;
    private File logs;

    @Before
    public void setUp() {
        logs = new File(folder.getRoot(), "logs/discovery");
        context = new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getExternalFilesDir(String type) {
                return folder.getRoot();
            }
        };
        manager.initialize(context, VehicleManager.getInstance());
    }

    @After
    public void tearDown() {
        manager.shutdown();
        manager.writesFiles = true;
    }

    @Test
    public void afterTwelveSessionsTheNewestTenFilesAreLeft() throws Exception {
        for (int i = 1; i <= 12; i++) {
            new DiscoveryManager.DiscoveryLogWriter(context, session(i)).close();
        }
        String[] left = logs.list();
        Arrays.sort(left);
        String[] expected = new String[10];
        for (int i = 0; i < 10; i++) {
            expected[i] = session(i + 3) + ".jsonl";
        }
        assertArrayEquals(expected, left);
    }

    @Test
    public void theFileOfTheRunningSessionStaysWhenThePhonesClockWentBack() throws Exception {
        for (int i = 2; i <= 12; i++) {
            new DiscoveryManager.DiscoveryLogWriter(context, session(i)).close();
        }
        new DiscoveryManager.DiscoveryLogWriter(context, session(1)).close();
        assertEquals(10, logs.list().length);
        assertTrue(new File(logs, session(1) + ".jsonl").exists());
    }

    @Test
    public void theVinEventHoldsTheMaskedVin() throws Exception {
        manager.startSession("Invented adapter");
        manager.onVINChanged(VIN);

        File log = logs.listFiles()[0];
        JSONObject event = waitForEvent(log, "VEHICLE_ID");
        assertEquals("***4321", event.getJSONObject("data").getString("vin"));
        assertFalse(read(log).contains(VIN));
    }

    /** obd-gtdb */
    @Test
    public void aCarThatGivesNoVinIsNotAnError() throws Exception {
        VehicleManager vehicles = VehicleManager.getInstance();
        vehicles.clearVehicle();
        manager.startSession("Invented adapter");
        vehicles.handleVINTimeout();

        File log = logs.listFiles()[0];
        assertEquals("The vehicle gave no VIN", waitForEvent(log, "VEHICLE_ID").getString("message"));
        assertFalse(read(log).contains("\"ERROR\""));

        vehicles.setVIN("TESTTESTTESTTESTA"); // made up; without a decoder this fails at once
        assertEquals("a failed decode still is one", "Unable to decode VIN: VIN Decoder not initialized",
                waitForEvent(log, "ERROR").getJSONObject("data").getString("error"));
        vehicles.clearVehicle();
    }

    @Test
    public void withoutFilesTheSessionStillCollectsTheControlUnits() {
        manager.writesFiles = false;
        manager.startSession("Invented adapter");
        manager.recordEcuAddressSnapshot(Collections.singleton(0x7E8));

        assertTrue(manager.isSessionActive());
        assertEquals(Collections.singleton(0x7E8), manager.getDiscoveredAddressesSnapshot());
        assertFalse(logs.exists());
    }

    @Test
    public void theFilesOfEarlierVersionsAreDeletedAndNothingElse() throws Exception {
        for (int i = 1; i <= 3; i++) {
            new DiscoveryManager.DiscoveryLogWriter(context, session(i)).close();
        }
        File other = folder.newFile("trip.csv");

        DiscoveryManager.DiscoveryLogWriter.deleteAll(context);
        assertFalse(new File(folder.getRoot(), "logs").exists());
        assertTrue(other.exists());

        DiscoveryManager.DiscoveryLogWriter.deleteAll(context); // nothing left to delete
        assertTrue(other.exists());
    }

    private static String session(int day) {
        return String.format(Locale.ROOT, "202501%02d_120000_abcdef01", day);
    }

    /** The first event of a type; the manager writes on a thread of its own. */
    private static JSONObject waitForEvent(File log, String type) throws Exception {
        JSONObject found = null;
        for (int i = 0; i < 500 && found == null; i++) {
            String text = read(log);
            for (String line : text.substring(0, text.lastIndexOf('\n') + 1).split("\n")) {
                if (!line.isEmpty() && type.equals(new JSONObject(line).getString("type"))) {
                    found = new JSONObject(line);
                }
            }
            Thread.sleep(10);
        }
        assertNotNull("no " + type + " event in the file", found);
        return found;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
