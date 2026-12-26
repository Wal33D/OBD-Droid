package com.obddroid.features.fueleconomy.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager;
import com.obddroid.features.fueleconomy.data.FuelUnits;
import com.obddroid.features.fueleconomy.data.FuelEconomyPreferences;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** obd-gk25: MPG readings made with the old VE are not used for a second calibration. */
public class FuelCalibrationDialogTest {

    private static final String VIN = "TESTVN00000000001"; // invented
    private static final float MPH_96_KMH = 96f * 0.621371f;

    private long now = 1_000_000L;
    private float flow = 2f;
    private final ValueStore store = new ValueStore(PidTable.standard(), () -> now);
    private final FuelEconomyDataManager averages = new FuelEconomyDataManager(() -> now);
    private final FuelEconomyTracker tracker = new FuelEconomyTracker(
            new FuelObdReader(store), (rpm, load, speed) -> flow, averages, VIN);
    private final List<String> messages = new ArrayList<>();
    private final FuelEconomyPreferences preferences = new FuelEconomyPreferences(context());

    // No activity: opening the dialog would throw
    private final FuelCalibrationDialog dialog = new FuelCalibrationDialog(null, preferences, null,
            new FuelCalibrationDialog.Host() {
                @Override
                public FuelUnits units() {
                    return FuelUnits.IMPERIAL;
                }

                @Override
                public float appMpg() {
                    return averages.getLongTermAverage();
                }

                @Override
                public void onCalibrationSaved() {
                    tracker.onCalibrationSaved();
                }

                @Override
                public void showSnackbar(String message, int duration) {
                    messages.add(message);
                }
            });

    @Test
    public void aSavedCalibrationNeedsNewReadingsBeforeTheNext() {
        drive(60);
        assertEquals(MPH_96_KMH / 2f, averages.getLongTermAverage(), 0.01f);

        assertTrue(dialog.save(VIN, 100f));

        assertEquals(100f, preferences.getCalibratedVE(VIN), 0f);
        assertEquals(0f, averages.getLongTermAverage(), 0f);
        dialog.show(100f);
        assertEquals(Collections.singletonList(FuelCalibrationDialog.NO_READINGS), messages);

        // Only what is read with the new VE counts
        flow = 2.5f;
        drive(60);
        assertEquals(MPH_96_KMH / 2.5f, averages.getLongTermAverage(), 0.01f);
    }

    @Test
    public void aCalibrationThatWasNotSavedKeepsTheReadings() {
        drive(60);

        assertFalse(dialog.save(VIN, 200f)); // out of range

        assertEquals(MPH_96_KMH / 2f, averages.getLongTermAverage(), 0.01f);
    }

    /** The activity and the dialog's buttons cannot run on the JVM, so their source is read. */
    @Test
    public void applySavesThroughTheHost() throws Exception {
        String dialogSource = source("FuelCalibrationDialog.java");
        assertTrue(dialogSource.contains("if (save(vin, calculatedNewVE[0]))"));
        int save = dialogSource.indexOf("setCalibratedVE(");
        assertTrue(save > dialogSource.indexOf("boolean save("));
        assertEquals("one caller", save, dialogSource.lastIndexOf("setCalibratedVE("));

        assertTrue(source("FuelEconomyActivity.java").contains("tracker.onCalibrationSaved()"));
    }

    private void drive(int seconds) {
        for (int i = 0; i < seconds; i++) {
            now += 1000;
            put(0x0C, 2000);
            put(0x0D, 96);
            tracker.update();
        }
    }

    private void put(int pid, double value) {
        store.put(DecodedValue.computed(0x01, pid, "value", "PID " + pid, "", 0, value, null));
    }

    private static String source(String name) throws Exception {
        File file = new File("src/java/com/obddroid/features/fueleconomy/ui/" + name);
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static Context context() {
        MemoryPreferences saved = new MemoryPreferences();
        return new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return saved;
            }
        };
    }
}
