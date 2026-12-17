package com.obddroid.ui.valueviews;

import static com.obddroid.ui.valueviews.ValueFixtures.MAF;
import static com.obddroid.ui.valueviews.ValueFixtures.RPM;
import static com.obddroid.ui.valueviews.ValueFixtures.SPEED;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.Units;
import com.obddroid.ui.model.DisplayPreferences;
import com.obddroid.ui.model.ValuePalette;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** UI-CHART-01 to UI-CHART-05 (docs/ui-spec.md 3.5). No device, adapter or car. */
public class ValueChartTest {

    private static final Units.UnitSystem METRIC = Units.UnitSystem.METRIC;
    private static final long T0 = 1_000_000L;

    @Rule
    public final TemporaryFolder disk = new TemporaryFolder();

    private final ValueFixtures f = new ValueFixtures();

    private ChartModel chart(com.obddroid.link.value.ValueKey... keys) {
        return ChartModel.of(f.board(keys));
    }

    // ---- UI-CHART-01 --------------------------------------------------------------------------

    @Test
    public void chart01_oneSeriesPerKeyInOrderWithLabelUnitAndColour() {
        f.preferences.save(SPEED, DisplayPreferences.NONE.withColour(0xFF112233));

        ChartModel model = chart(RPM, SPEED);

        assertEquals(2, model.series().size());
        ChartModel.Series rpm = model.series().get(0);
        ChartModel.Series speed = model.series().get(1);
        assertEquals(RPM, rpm.key());
        assertEquals("Engine speed", rpm.label());
        assertEquals("rpm", rpm.unit(METRIC));
        assertEquals(ValuePalette.paletteColourFor(RPM), rpm.colour());
        assertEquals(SPEED, speed.key());
        assertEquals("km/h", speed.unit(METRIC));
        assertEquals("mph", speed.unit(Units.UnitSystem.IMPERIAL));
        assertEquals(0xFF112233, speed.colour());
    }

    @Test
    public void chart01_legendGivesLabelUnitAndRealRange() {
        ChartModel model = chart(RPM, SPEED);
        assertEquals("Engine speed (rpm) 0–8000", model.series().get(0).legend(METRIC, Locale.US));
        assertEquals("Vehicle speed (mph) 0–155", model.series().get(1).legend(Units.UnitSystem.IMPERIAL, Locale.US));
    }

    @Test
    public void chart01_eachLineIsNormalisedToItsOwnRange() {
        ChartModel model = chart(RPM, SPEED);
        model.onValue(RPM, ValueFixtures.reading(RPM, 2000), T0);
        model.onValue(SPEED, ValueFixtures.reading(SPEED, 125), T0);

        ChartModel.Series rpm = model.series().get(0);
        ChartModel.Series speed = model.series().get(1);
        assertEquals(25.0, rpm.normalised(rpm.newest()), 1e-9);
        assertEquals(50.0, speed.normalised(speed.newest()), 1e-9);
        assertEquals(2000, rpm.newest().value, 0);
    }

    @Test
    public void chart01_xIsSecondsSinceTheFirstPoint() {
        ChartModel model = chart(RPM);
        model.onValue(RPM, ValueFixtures.reading(RPM, 800), T0);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 2500);

        assertEquals(2.5, model.series().get(0).newest().x, 1e-9);
        assertEquals(2.5, model.newestX(), 1e-9);
    }

    // ---- UI-CHART-02 --------------------------------------------------------------------------

    @Test
    public void chart02_unavailableValueAddsNoPointAndDoesNotThrow() {
        ChartModel model = chart(RPM, SPEED);
        try {
            assertFalse(model.onValue(RPM, ValueFixtures.notAvailable(RPM), T0));
            assertFalse(model.onValue(SPEED, ValueFixtures.textOnly(SPEED, "n/a"), T0));
        } catch (RuntimeException e) {
            fail("an n/a value must not throw: " + e);
        }
        assertEquals(0, model.series().get(0).size());
        assertEquals(0, model.series().get(1).size());
        assertNull(model.series().get(0).newest());
    }

    @Test
    public void chart02_aSelectionStartingOnNaOpensWithoutError() {
        f.store.put(ValueFixtures.textOnly(SPEED, "n/a"));
        ChartModel model = chart(SPEED);
        assertEquals(1, model.series().size());
        assertEquals(0, model.series().get(0).size());
    }

    @Test
    public void chart02_unavailableValueLeavesAGap() {
        ChartModel model = chart(RPM);
        model.onValue(RPM, ValueFixtures.reading(RPM, 1000), T0);
        model.onValue(RPM, ValueFixtures.reading(RPM, 1100), T0 + 1000);
        model.onValue(RPM, ValueFixtures.notAvailable(RPM), T0 + 2000);
        model.onValue(RPM, ValueFixtures.reading(RPM, 1300), T0 + 3000);

        List<List<ChartModel.Point>> segments = model.series().get(0).segments();
        assertEquals(2, segments.size());
        assertEquals(2, segments.get(0).size());
        assertEquals(1, segments.get(1).size());
        assertEquals(3.0, segments.get(1).get(0).x, 1e-9);
    }

    @Test
    public void chart02_aPidThatStopsAnsweringLeavesAGap() {
        ChartModel model = chart(RPM, SPEED);
        model.onValue(RPM, ValueFixtures.reading(RPM, 1000), T0);
        model.onValue(SPEED, ValueFixtures.reading(SPEED, 10), T0);

        model.onUnavailable(0x01, 0x0C);
        model.onValue(RPM, ValueFixtures.reading(RPM, 1000), T0 + 1000);
        model.onValue(SPEED, ValueFixtures.reading(SPEED, 11), T0 + 1000);

        assertEquals(2, model.series().get(0).segments().size());
        assertEquals(1, model.series().get(1).segments().size());
    }

    @Test
    public void chart02_aDerivedRangeHasNoPlaceBeforeItsFirstValue() {
        ChartModel model = chart(MAF);
        model.onValue(MAF, ValueFixtures.reading(MAF, 12.5), T0);
        ChartModel.Series maf = model.series().get(0);
        double y = maf.normalised(maf.newest());
        assertTrue(y > 0 && y < 100);
    }

    // ---- UI-CHART-03 --------------------------------------------------------------------------

    @Test
    public void chart03_theRollingWindowDropsPointsOlderThanFiveMinutes() {
        ChartModel model = chart(RPM);
        for (int s = 0; s <= 400; s++) {
            model.onValue(RPM, ValueFixtures.reading(RPM, 1000 + s), T0 + s * 1000L);
        }

        assertEquals(400 - ChartModel.WINDOW_SECONDS, model.oldestX(), 1e-9);
        assertEquals(400, model.newestX(), 1e-9);
        assertEquals(301, model.series().get(0).size());
    }

    @Test
    public void chart03_theRollingWindowKeepsAtMostMaxPointsPerLine() {
        ChartModel model = chart(RPM);
        int n = ChartModel.MAX_POINTS + 250;
        for (int i = 0; i < n; i++) {
            model.onValue(RPM, ValueFixtures.reading(RPM, i), T0 + i * 10L);
        }

        assertEquals(ChartModel.MAX_POINTS, model.series().get(0).size());
        assertEquals(250 * 0.01, model.oldestX(), 1e-9);
    }

    @Test
    public void chart03_theWindowTrimsEveryLineIncludingQuietOnes() {
        ChartModel model = chart(RPM, SPEED);
        model.onValue(SPEED, ValueFixtures.reading(SPEED, 50), T0);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 301_000);

        assertEquals(0, model.series().get(1).size());
        assertTrue(model.series().get(1).segments().isEmpty());
        // the quiet line starts a fresh segment when it speaks again
        model.onValue(SPEED, ValueFixtures.reading(SPEED, 60), T0 + 302_000);
        assertEquals(1, model.series().get(1).segments().size());
    }

    @Test
    public void chart03_theViewFollowsTheNewestMinute() {
        ChartModel model = chart(RPM);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0);
        assertEquals(0, model.visibleFrom(), 0);
        assertEquals(ChartModel.VISIBLE_SECONDS, model.visibleTo(), 0);

        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 90_000);
        assertEquals(30, model.visibleFrom(), 1e-9);
        assertEquals(90, model.visibleTo(), 1e-9);
    }

    // ---- UI-CHART-04 --------------------------------------------------------------------------

    @Test
    public void chart04_frozenRecordsPointsButTheWindowDoesNotMove() {
        ChartModel model = chart(RPM);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 100_000);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 200_000);
        model.freeze();
        double from = model.visibleFrom();
        double to = model.visibleTo();

        model.onValue(RPM, ValueFixtures.reading(RPM, 1500), T0 + 230_000);
        model.onValue(RPM, ValueFixtures.reading(RPM, 1600), T0 + 240_000);

        assertTrue(model.isFrozen());
        assertEquals(from, model.visibleFrom(), 0);
        assertEquals(to, model.visibleTo(), 0);
        assertEquals(4, model.series().get(0).size());
        assertEquals(1600, model.series().get(0).newest().value, 0);
    }

    @Test
    public void chart04_resumingJumpsToTheNewestData() {
        ChartModel model = chart(RPM);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 100_000);
        model.freeze();
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 150_000);

        model.resume();

        assertFalse(model.isFrozen());
        assertEquals(150, model.visibleTo(), 1e-9);
        assertEquals(90, model.visibleFrom(), 1e-9);
    }

    @Test
    public void chart04_freezingTwiceKeepsTheFirstWindow() {
        ChartModel model = chart(RPM);
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 70_000);
        model.freeze();
        model.onValue(RPM, ValueFixtures.reading(RPM, 900), T0 + 170_000);
        model.freeze();
        // the first point fixes the origin, so the window frozen at the first freeze is 0..60 s
        assertEquals(0, model.visibleFrom(), 1e-9);
        assertEquals(ChartModel.VISIBLE_SECONDS, model.visibleTo(), 1e-9);
    }

    // ---- UI-CHART-05 --------------------------------------------------------------------------

    @Test
    public void chart05_snapshotWritesAPngIntoTheShareFolderAndNamesAContentUri() throws IOException {
        File exports = new File(disk.getRoot(), "files/exports");
        ChartSnapshot snapshot = new ChartSnapshot(exports,
                file -> "content://com.obddroid.provider/exports/" + file.getName());
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1, 2, 3};
        TimeZone utc = TimeZone.getTimeZone("UTC");

        ChartSnapshot.Shot shot = snapshot.save(out -> out.write(png), 1_781_680_500_000L, utc);

        assertEquals(exports, shot.file.getParentFile());
        assertEquals("chart-20260617-071500.png", shot.file.getName());
        assertArrayEquals(png, Files.readAllBytes(shot.file.toPath()));
        assertEquals("content://com.obddroid.provider/exports/chart-20260617-071500.png", shot.contentUri);
        assertEquals("image/png", shot.mimeType);
    }

    @Test
    public void chart05_aSecondSnapshotInTheSameSecondDoesNotReplaceTheFirst() throws IOException {
        File exports = disk.newFolder("exports");
        ChartSnapshot snapshot = new ChartSnapshot(exports, file -> "content://x/" + file.getName());
        TimeZone utc = TimeZone.getTimeZone("UTC");

        ChartSnapshot.Shot a = snapshot.save(out -> out.write(1), 0L, utc);
        ChartSnapshot.Shot b = snapshot.save(out -> out.write(2), 0L, utc);

        assertEquals("chart-19700101-000000.png", a.file.getName());
        assertEquals("chart-19700101-000000-2.png", b.file.getName());
        assertEquals(1, Files.readAllBytes(a.file.toPath())[0]);
    }

    @Test
    public void chart05_aFailedWriteLeavesNoFile() throws IOException {
        File exports = disk.newFolder("exports");
        ChartSnapshot snapshot = new ChartSnapshot(exports, file -> "content://x/" + file.getName());
        try {
            snapshot.save(out -> {
                out.write(1);
                throw new IOException("disk full");
            }, 0L, TimeZone.getTimeZone("UTC"));
            fail("expected the write error");
        } catch (IOException expected) {
            assertEquals("disk full", expected.getMessage());
        }
        String[] left = exports.list();
        assertEquals(0, left == null ? 0 : left.length);
    }
}
