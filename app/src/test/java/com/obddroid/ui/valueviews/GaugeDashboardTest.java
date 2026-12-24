package com.obddroid.ui.valueviews;

import static com.obddroid.ui.valueviews.ValueFixtures.COOLANT;
import static com.obddroid.ui.valueviews.ValueFixtures.MAF;
import static com.obddroid.ui.valueviews.ValueFixtures.RPM;
import static com.obddroid.ui.valueviews.ValueFixtures.SPEED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.ui.model.DisplayPreferences;
import com.obddroid.ui.model.ValuePalette;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

/** UI-DASH-01 to UI-DASH-06 (docs/ui-spec.md 3.3). No device, adapter or car. */
public class GaugeDashboardTest {

    private static final Units.UnitSystem METRIC = Units.UnitSystem.METRIC;
    private final ValueFixtures f = new ValueFixtures();

    // ---- UI-DASH-01 ---------------------------------------------------------------------------

    @Test
    public void dash01_oneGaugePerKeyInHandOffOrder() {
        ValueBoard board = f.board(SPEED, RPM, COOLANT);

        assertEquals(3, board.rows().size());
        assertEquals(SPEED, board.rows().get(0).key());
        assertEquals(RPM, board.rows().get(1).key());
        assertEquals(COOLANT, board.rows().get(2).key());
        assertEquals("Vehicle speed", board.rows().get(0).label());
        assertEquals(ValuePalette.paletteColourFor(RPM), board.rows().get(1).colour());
        assertTrue(board.skipped().isEmpty());
        assertFalse(board.isEmpty());
    }

    @Test
    public void dash01_unknownKeysAreSkippedWithAMessage() {
        List<String> texts = new ArrayList<>(ValueFixtures.texts(RPM));
        texts.add(0, "01/F150/nothing");  // well formed, but the store knows no such value
        texts.add("not a key");
        texts.add(null);

        ValueBoard board = ValueBoard.open(texts, f.store, f.preferences, f.palette);

        assertEquals(1, board.rows().size());
        assertEquals(RPM, board.rows().get(0).key());
        assertEquals(Arrays.asList("01/F150/nothing", "not a key", "null"), board.skipped());
    }

    @Test
    public void dash01_emptyHandOffShowsTheEmptyState() {
        assertTrue(ValueBoard.open(Collections.<String>emptyList(), f.store, f.preferences, f.palette).isEmpty());
        assertTrue(ValueBoard.open(null, f.store, f.preferences, f.palette).isEmpty());
        assertTrue(ValueBoard.open(Arrays.asList("01/F1FF/x"), f.store, f.preferences, f.palette).isEmpty());
    }

    @Test
    public void dash01_aKeyGivenTwiceIsShownOnce() {
        ValueBoard board = ValueBoard.open(ValueFixtures.texts(RPM, SPEED, RPM), f.store, f.preferences, f.palette);
        assertEquals(2, board.rows().size());
        assertEquals(RPM, board.rows().get(0).key());
    }

    @Test
    public void dash01_aValueWithoutDefinitionButWithAReadingIsKnown() {
        ValueKey raw = ValueKey.of(0x01, 0x99, DecodedValue.RAW_FIELD);
        f.store.put(DecodedValue.computed(0x01, 0x99, DecodedValue.RAW_FIELD, "PID 99", "", 0, 7, null));

        ValueBoard board = f.board(raw);

        assertEquals(1, board.rows().size());
        assertEquals("PID 99", board.rows().get(0).label());
        assertEquals("7", board.rows().get(0).text(METRIC, Locale.US));
    }

    @Test
    public void dash01_theHandOffExtraRoundTripsThroughKeyStrings() {
        ValueKey withEcu = new ValueKey(0x01, 0x05, "value", 0x7E8);
        List<String> texts = ValueFixtures.texts(withEcu, RPM);

        ValueSelection selection = ValueSelection.resolve(texts, f.store);

        assertEquals(Arrays.asList(withEcu, RPM), selection.keys());
    }

    // ---- UI-DASH-02 ---------------------------------------------------------------------------

    @Test
    public void dash02_scaleComesFromTheDisplayPreferences() {
        f.preferences.save(RPM, DisplayPreferences.NONE.withScale(500, 6500));

        ShownValue rpm = f.board(RPM).rows().get(0);

        assertTrue(rpm.hasFixedScale());
        assertEquals(500, rpm.scaleMin(METRIC), 0);
        assertEquals(6500, rpm.scaleMax(METRIC), 0);
    }

    @Test
    public void dash02_scaleFallsBackToTheDefinition() {
        ShownValue speed = f.board(SPEED).rows().get(0);
        assertEquals(0, speed.scaleMin(METRIC), 0);
        assertEquals(250, speed.scaleMax(METRIC), 0);
    }

    @Test
    public void dash02_scaleFollowsTheUnitSetting() {
        ShownValue speed = f.board(SPEED).rows().get(0);
        assertEquals(250 / Units.KM_PER_MILE, speed.scaleMax(Units.UnitSystem.IMPERIAL), 1e-9);
        assertEquals("mph", speed.unit(Units.UnitSystem.IMPERIAL));
    }

    @Test
    public void dash02_aValueWithNoRangeGetsADerivedRangeThatWidens() {
        ValueBoard board = f.board(MAF);
        ShownValue maf = board.rows().get(0);
        assertFalse(maf.hasFixedScale());
        assertTrue(Double.isNaN(maf.scaleMin(METRIC)));
        assertFalse(maf.hasNeedle());

        board.onValue(MAF, ValueFixtures.reading(MAF, 20));
        assertTrue(maf.scaleMin(METRIC) < 20);
        assertTrue(maf.scaleMax(METRIC) > 20);

        board.onValue(MAF, ValueFixtures.reading(MAF, 5));
        board.onValue(MAF, ValueFixtures.reading(MAF, 60));
        assertEquals(5, maf.scaleMin(METRIC), 0);
        assertEquals(60, maf.scaleMax(METRIC), 0);
        assertFalse("a widening range never pins", maf.isPinned());
    }

    // ---- UI-DASH-03 ---------------------------------------------------------------------------

    @Test
    public void dash03_anUpdateMovesOnlyItsOwnGauge() {
        ValueBoard board = f.board(RPM, SPEED);
        board.onValue(RPM, ValueFixtures.reading(RPM, 1000));
        board.onValue(SPEED, ValueFixtures.reading(SPEED, 50));

        List<Integer> changed = board.onValue(RPM, ValueFixtures.reading(RPM, 3000));

        assertEquals(Collections.singletonList(0), changed);
        assertEquals(3000, board.rows().get(0).needle(METRIC), 0);
        assertEquals(50, board.rows().get(1).needle(METRIC), 0);
        assertEquals("3000", board.rows().get(0).text(METRIC, Locale.US));
    }

    @Test
    public void dash03_aValueOfAnotherKeyChangesNothing() {
        ValueBoard board = f.board(RPM);
        assertTrue(board.onValue(COOLANT, ValueFixtures.reading(COOLANT, 90)).isEmpty());
    }

    @Test
    public void dash03_unavailableShowsNaAndLeavesTheNeedle() {
        ValueBoard board = f.board(RPM);
        ShownValue rpm = board.rows().get(0);
        board.onValue(RPM, ValueFixtures.reading(RPM, 2400));

        board.onValue(RPM, ValueFixtures.notAvailable(RPM));

        assertEquals(ValueFormat.NOT_AVAILABLE, rpm.text(METRIC, Locale.US));
        assertFalse(rpm.isAvailable());
        assertEquals(2400, rpm.needle(METRIC), 0);
    }

    @Test
    public void dash03_textOnlyReadingIsNotParsed() {
        ValueBoard board = f.board(RPM);
        ShownValue rpm = board.rows().get(0);
        board.onValue(RPM, ValueFixtures.reading(RPM, 900));

        board.onValue(RPM, ValueFixtures.textOnly(RPM, "1234"));

        assertEquals(ValueFormat.NOT_AVAILABLE, rpm.text(METRIC, Locale.US));
        assertEquals(900, rpm.needle(METRIC), 0);
    }

    @Test
    public void dash03_aPidThatStopsAnsweringShowsNa() {
        ValueBoard board = f.board(RPM, SPEED);
        board.onValue(RPM, ValueFixtures.reading(RPM, 800));
        board.onValue(SPEED, ValueFixtures.reading(SPEED, 30));

        assertEquals(Collections.singletonList(1), board.onUnavailable(0x01, 0x0D));
        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(1).text(METRIC, Locale.US));
        assertEquals("800", board.rows().get(0).text(METRIC, Locale.US));
        assertEquals(30, board.rows().get(1).needle(METRIC), 0);
    }

    @Test
    public void dash03_beforeTheFirstReadingTheGaugeWaits() {
        ShownValue rpm = f.board(RPM).rows().get(0);
        assertEquals(ValueFormat.WAITING, rpm.text(METRIC, Locale.US));
        assertTrue(Double.isNaN(rpm.needle(METRIC)));
    }

    @Test
    public void dash03_theStoresCurrentReadingIsShownAtOnce() {
        f.put(SPEED, 88);
        assertEquals("88", f.board(SPEED).rows().get(0).text(METRIC, Locale.US));
    }

    @Test
    public void dash03_aKeyWithoutEcuTakesAnyEcusReading() {
        ValueBoard board = f.board(COOLANT);
        ValueKey fromEcu = new ValueKey(0x01, 0x05, "value", 0x7E8);

        assertEquals(Collections.singletonList(0),
                board.onValue(fromEcu, DecodedValue.replayed(1, 5, "value", "v", "°C", 0, 85, null, 0x7E8)));
        assertEquals("85", board.rows().get(0).text(METRIC, Locale.US));
    }

    @Test
    public void dash03_aKeyWithAnEcuIgnoresOtherEcus() {
        ValueKey ecu1 = new ValueKey(0x01, 0x05, "value", 0x7E8);
        ValueKey ecu2 = new ValueKey(0x01, 0x05, "value", 0x7E9);
        f.store.put(DecodedValue.replayed(1, 5, "value", "v", "°C", 0, 80, null, 0x7E8));
        ValueBoard board = f.board(ecu1);

        assertTrue(board.onValue(ecu2, DecodedValue.replayed(1, 5, "value", "v", "°C", 0, 99, null, 0x7E9)).isEmpty());
        assertEquals("80", board.rows().get(0).text(METRIC, Locale.US));
    }

    @Test
    public void dash03_numbersUseTheValuesDecimalsAndTheDeviceLocale() {
        ValueBoard board = f.board(MAF);
        board.onValue(MAF, ValueFixtures.reading(MAF, 1234.56));
        ShownValue maf = board.rows().get(0);

        assertEquals("1234.6", maf.text(METRIC, Locale.US));
        assertEquals("1234,6", maf.text(METRIC, Locale.GERMANY));
    }

    @Test
    public void dash03_textFollowsTheUnitSetting() {
        ValueBoard board = f.board(COOLANT);
        board.onValue(COOLANT, ValueFixtures.reading(COOLANT, 100));
        ShownValue c = board.rows().get(0);

        assertEquals("212", c.text(Units.UnitSystem.IMPERIAL, Locale.US));
        assertEquals("°F", c.unit(Units.UnitSystem.IMPERIAL));
        assertEquals("100", c.text(METRIC, Locale.US));
    }

    // ---- UI-DASH-04 ---------------------------------------------------------------------------

    @Test
    public void dash04_aboveTheScalePinsTheNeedleAndKeepsTheTrueText() {
        ValueBoard board = f.board(RPM);
        board.onValue(RPM, ValueFixtures.reading(RPM, 9100));
        ShownValue rpm = board.rows().get(0);

        assertEquals(8000, rpm.needle(METRIC), 0);
        assertTrue(rpm.isPinned());
        assertEquals("9100", rpm.text(METRIC, Locale.US));
    }

    @Test
    public void dash04_belowTheScalePinsTheNeedleAtTheStart() {
        f.preferences.save(RPM, DisplayPreferences.NONE.withScale(1000, 7000));
        ValueBoard board = f.board(RPM);
        board.onValue(RPM, ValueFixtures.reading(RPM, 650));
        ShownValue rpm = board.rows().get(0);

        assertEquals(1000, rpm.needle(METRIC), 0);
        assertTrue(rpm.isPinned());
        assertEquals("650", rpm.text(METRIC, Locale.US));
    }

    @Test
    public void dash04_insideTheScaleIsNotPinned() {
        ValueBoard board = f.board(RPM);
        board.onValue(RPM, ValueFixtures.reading(RPM, 8000));
        assertFalse(board.rows().get(0).isPinned());
    }

    // ---- UI-DASH-05 ---------------------------------------------------------------------------

    @Test
    public void dash05_oneColumnInPortraitTwoInLandscape() {
        assertEquals(1, GaugeGrid.columns(360, false));
        assertEquals(1, GaugeGrid.columns(411, false));
        assertEquals(2, GaugeGrid.columns(640, true));
        assertEquals(2, GaugeGrid.columns(915, true));
    }

    @Test
    public void dash05_wideScreensMayHaveMoreColumns() {
        assertEquals(2, GaugeGrid.columns(800, false));
        assertEquals(3, GaugeGrid.columns(1280, true));
    }

    // ---- UI-DASH-06 ---------------------------------------------------------------------------

    @Test
    public void dash06_observationStopsWhenTheScreenIsPaused() {
        ValueBoard board = f.board(RPM);
        List<Integer> told = new ArrayList<>();
        board.start(f.store, Runnable::run, told::add);
        assertTrue(board.isObserving());

        f.put(RPM, 1500);
        assertEquals(Collections.singletonList(0), told);

        board.stop();
        f.put(RPM, 2500);

        assertFalse(board.isObserving());
        assertEquals(1, told.size());
        assertEquals("1500", board.rows().get(0).text(METRIC, Locale.US));
    }

    @Test
    public void dash06_eventsQueuedBeforeThePauseAreDropped() {
        ValueBoard board = f.board(RPM);
        List<Runnable> queued = new ArrayList<>();
        Executor later = queued::add;
        List<Integer> told = new ArrayList<>();
        board.start(f.store, later, told::add);

        f.put(RPM, 4000);
        board.stop();
        for (Runnable r : queued) {
            r.run();
        }

        assertTrue(told.isEmpty());
        assertEquals(ValueFormat.WAITING, board.rows().get(0).text(METRIC, Locale.US));
    }

    @Test
    public void dash06_storeEventsForOtherValuesAreNotPassedOn() {
        ValueBoard board = f.board(RPM);
        List<Runnable> queued = new ArrayList<>();
        board.start(f.store, queued::add, i -> { });

        f.put(SPEED, 10);

        assertTrue(queued.isEmpty());
        board.stop();
    }

    @Test
    public void dash06_aClearedStoreMarksValuesUnavailable() {
        ValueBoard board = f.board(RPM);
        board.start(f.store, Runnable::run, i -> { });
        f.put(RPM, 1200);

        f.store.clear(0x01);

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(0).text(METRIC, Locale.US));
        board.stop();
    }

    @Test
    public void dash06_resumingShowsWhatChangedWhilePaused() {
        ValueBoard board = f.board(RPM, SPEED);
        board.start(f.store, Runnable::run, i -> { });
        f.put(RPM, 1000);
        f.put(SPEED, 20);
        board.stop();

        f.put(RPM, 3300);
        f.store.markUnavailable(0x01, 0x0D);
        board.refresh(f.store);

        assertEquals("3300", board.rows().get(0).text(METRIC, Locale.US));
        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(1).text(METRIC, Locale.US));
        assertEquals(20, board.rows().get(1).needle(METRIC), 0);
    }

    /** obd-r5j: the connection ended while the screen was open. */
    @Test
    public void dash06_theEndOfTheConnectionMarksVehicleValuesUnavailable() {
        ValueKey gps = gpsSpeed();
        ValueBoard board = f.board(RPM, gps, SPEED);
        List<Integer> changed = new ArrayList<>();
        board.start(f.store, Runnable::run, changed::add);
        f.put(RPM, 1200);
        f.store.publish(gps.service(), gps.pid(), gps.field(), 48, null);
        changed.clear();

        f.store.clearVehicleValues();

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(0).text(METRIC, Locale.US));
        assertEquals("the needle stays", 1200, board.rows().get(0).needle(METRIC), 0);
        assertEquals("the phone's own value is still current", "48.0", board.rows().get(1).text(METRIC, Locale.US));
        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(2).text(METRIC, Locale.US));
        assertEquals(Arrays.asList(0, 2), changed);

        f.put(RPM, 900); // the next vehicle
        assertEquals("900", board.rows().get(0).text(METRIC, Locale.US));
        board.stop();
    }

    /** obd-r5j: the connection ended while the screen was paused; refresh used to skip a missing value. */
    @Test
    public void dash06_resumingAfterTheConnectionEndedShowsNoStaleNumber() {
        ValueKey gps = gpsSpeed();
        ValueBoard board = f.board(RPM, gps, SPEED);
        board.start(f.store, Runnable::run, i -> { });
        f.put(RPM, 1000);
        f.store.publish(gps.service(), gps.pid(), gps.field(), 48, null);
        board.stop();

        f.store.clearVehicleValues();
        board.refresh(f.store);

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(0).text(METRIC, Locale.US));
        assertEquals("48.0", board.rows().get(1).text(METRIC, Locale.US));
        assertEquals("never read: still waiting", ValueFormat.WAITING, board.rows().get(2).text(METRIC, Locale.US));
    }

    @Test
    public void dash06_resumingAfterAClearedStoreShowsNoStaleNumber() {
        ValueBoard board = f.board(RPM);
        f.put(RPM, 1000);
        board.refresh(f.store);
        assertEquals("1000", board.rows().get(0).text(METRIC, Locale.US));

        f.store.clear(0x01);
        board.refresh(f.store);

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(0).text(METRIC, Locale.US));
    }

    /** Registers a phone sensor value, as the telemetry managers do. */
    private ValueKey gpsSpeed() {
        ValueDefinition d = ValueDefinition.builder(ValueDefinition.Source.SENSOR, 0x01, 0xF101, "gps_speed")
                .label("GPS speed").unitMetric("km/h").unitImperial("km/h").decimals(1).range(0, 250).build();
        f.store.register(d);
        return d.key();
    }

    @Test
    public void dash06_unavailableEventsForOtherPidsAreNotPassedOn() {
        ValueBoard board = f.board(RPM);
        List<Runnable> queued = new ArrayList<>();
        board.start(f.store, queued::add, i -> { });

        f.store.markUnavailable(0x01, 0x0D);

        assertTrue(queued.isEmpty());
        board.stop();
    }

    @Test
    public void dash01_aPidAlreadyUnavailableOpensAsNa() {
        f.put(SPEED, 30);
        f.store.markUnavailable(0x01, 0x0D);
        assertEquals(ValueFormat.NOT_AVAILABLE, f.board(SPEED).rows().get(0).text(METRIC, Locale.US));
    }
}
