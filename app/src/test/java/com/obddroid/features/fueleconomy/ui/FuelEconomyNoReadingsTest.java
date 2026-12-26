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

    private final FuelEconomyDataManager history = new FuelEconomyDataManager();

    @Test
    public void calibrationDoesNotOpenWithoutReadings() {
        List<String> messages = new ArrayList<>();
        // No activity: opening the dialog would throw
        FuelCalibrationDialog dialog = new FuelCalibrationDialog(null, null, null, new FuelCalibrationDialog.Host() {
            @Override
            public float appMpg() {
                return history.getLongTermAverage();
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

        history.addDataPoint(30f);
        snapshot.setHistory(history.getHistoricalData());
        assertEquals(30f, snapshot.recentAvgMpg, 0.001f);
        assertTrue("the medium average starts at the fifth reading", Float.isNaN(snapshot.mediumAvgMpg));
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

    /** The activity cannot run on the JVM, so its source is read: one place adds readings, the live update. */
    @Test
    public void onlyTheLiveUpdateAddsReadings() throws Exception {
        File file = new File("src/java/com/obddroid/features/fueleconomy/ui/FuelEconomyActivity.java");
        String source = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        int first = source.indexOf("addDataPoint(");
        assertTrue(first > source.indexOf("private void updateMPGCalculation()"));
        assertEquals("one caller", first, source.lastIndexOf("addDataPoint("));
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
