package com.obddroid.features.fueleconomy.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager;
import com.obddroid.features.fueleconomy.data.FuelUnits;
import com.obddroid.features.fueleconomy.data.FuelEconomyReportExporter;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** obd-p8s3: before the first reading the screen, the report and the calibration have no MPG to show. */
public class FuelEconomyNoReadingsTest {

    private static final String NO_READINGS_YET = "No readings yet";

    private long now = 1_000_000L;
    private final FuelEconomyDataManager history = new FuelEconomyDataManager(() -> now);

    @Test
    public void calibrationDoesNotOpenWithoutReadings() {
        List<String> messages = new ArrayList<>();
        // No activity: opening the dialog would throw
        FuelCalibrationDialog dialog = new FuelCalibrationDialog(null, null, null, new FuelCalibrationDialog.Host() {
            @Override
            public FuelUnits units() {
                return FuelUnits.IMPERIAL;
            }

            @Override
            public float appMpg() {
                return history.getLongTermAverage();
            }

            @Override
            public void onCalibrationSaved() {
            }

            @Override
            public void showSnackbar(String message, int duration) {
                messages.add(message);
            }
        });

        dialog.show(null);

        assertEquals(1, messages.size());
        assertEquals(FuelCalibrationDialog.NO_READINGS, messages.get(0));
    }

    @Test
    public void reportLeavesOutAveragesWithoutReadings() {
        FuelEconomyReportExporter.Snapshot snapshot = new FuelEconomyReportExporter.Snapshot();
        snapshot.setHistory(history.getHistoricalData());
        assertTrue(Float.isNaN(snapshot.recentAvgMpg));
        assertTrue(Float.isNaN(snapshot.mediumAvgMpg));
        assertTrue(Float.isNaN(snapshot.longTermAvgMpg));

        history.addReading(now, 60f, 2f);
        now += 1000;
        history.addReading(now, 60f, 2f);
        snapshot.setHistory(history.getHistoricalData());
        assertEquals(30f, snapshot.recentAvgMpg, 0.001f);
        assertEquals(30f, snapshot.mediumAvgMpg, 0.001f);
        assertEquals(30f, snapshot.longTermAvgMpg, 0.001f);
    }

    @Test
    public void newChartHasNoBarsAndSaysSo() {
        FuelEconomyChart chart = new FuelEconomyChart(context());
        RecordingCanvas canvas = new RecordingCanvas();

        chart.onDraw(canvas);

        assertEquals(0, canvas.bars);
        assertTrue(canvas.texts.contains(NO_READINGS_YET));
    }

    @Test
    public void chartWithReadingsDrawsBars() {
        FuelEconomyChart chart = new FuelEconomyChart(context());
        chart.setData(new float[]{30f}, new float[]{0f}, new float[]{30f});
        RecordingCanvas canvas = new RecordingCanvas();

        chart.onDraw(canvas);

        assertTrue(canvas.bars > 0);
        assertFalse(canvas.texts.contains(NO_READINGS_YET));
    }

    @Test
    public void chartAxisAndBarsFollowTheUnits() {
        FuelEconomyChart chart = new FuelEconomyChart(context());
        chart.setData(new float[]{30f}, new float[]{0f}, new float[]{0f});

        chart.setUnits(FuelUnits.IMPERIAL);
        RecordingCanvas imperial = new RecordingCanvas();
        chart.onDraw(imperial);
        assertTrue(imperial.texts.contains("50"));

        chart.setUnits(FuelUnits.METRIC);
        RecordingCanvas metric = new RecordingCanvas();
        chart.onDraw(metric);
        assertTrue(metric.texts.contains("25"));
        assertFalse(metric.texts.contains("50"));
        assertEquals("a period without readings stays empty", imperial.bars, metric.bars);
    }

    /**
     * The activity cannot run on the JVM, so its source is read: it adds no readings itself, the
     * tracker does, and it tells the tracker about the vehicle.
     */
    @Test
    public void onlyTheTrackerAddsReadings() throws Exception {
        String activity = source("FuelEconomyActivity.java");
        assertFalse(activity.contains("addReading("));
        assertTrue(activity.contains("tracker.update()"));
        assertTrue(activity.contains("tracker.onVin(vin)"));
        assertTrue(activity.contains("tracker.onVehicleForgotten()"));
        assertTrue(activity.contains("tracker.onVinNotRead()"));

        String tracker = source("FuelEconomyTracker.java");
        int first = tracker.indexOf("addReading(");
        assertTrue(first > tracker.indexOf("Reading update()"));
        assertEquals("one caller", first, tracker.lastIndexOf("addReading("));
    }

    /**
     * obd-zfp6: the activity shows the fuel level of the tracker's reading, also when there is none, and
     * takes range and time to empty from that reading, not from what the views still show.
     */
    @Test
    public void fuelLevelRangeAndTimeToEmptyComeFromTheReading() throws Exception {
        String activity = source("FuelEconomyActivity.java");
        String show = "views.showFuelLevel(";
        int first = activity.indexOf(show);
        assertTrue(activity.startsWith(show + "reading.fuelLevelPercent)", first));
        assertEquals("one caller", first, activity.lastIndexOf(show));
        assertTrue(activity.contains("views.showRange(reading.rangeMiles("));
        assertTrue(activity.contains("views.showTimeToEmpty(reading.timeToEmpty("));
        assertFalse(activity.contains("views.fuelLevel()"));
    }

    private static String source(String name) throws Exception {
        File file = new File("src/java/com/obddroid/features/fueleconomy/ui/" + name);
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @SuppressWarnings("deprecation") // the only public Resources constructor
    private static Context context() {
        Resources resources = new Resources(null, null, null) {
            @Override
            public String getString(int id) {
                return NO_READINGS_YET;
            }
        };
        return new ContextWrapper(null) {
            @Override
            public Resources getResources() {
                return resources;
            }
        };
    }

    private static final class RecordingCanvas extends Canvas {
        int bars;
        final List<String> texts = new ArrayList<>();

        @Override
        public void drawRect(RectF rect, Paint paint) {
            bars++;
        }

        @Override
        public void drawText(String text, float x, float y, Paint paint) {
            texts.add(text);
        }
    }
}
