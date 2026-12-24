package com.obddroid.ui.valueviews;

import static com.obddroid.ui.valueviews.ValueFixtures.COOLANT;
import static com.obddroid.ui.valueviews.ValueFixtures.RPM;
import static com.obddroid.ui.valueviews.ValueFixtures.SPEED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.appcompat.widget.AppCompatTextView;

import com.obddroid.link.decode.Units;
import com.obddroid.ui.model.DisplayPreferences;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** UI-HUD-01 to UI-HUD-03 (docs/ui-spec.md 3.4). No device, adapter or car. */
public class HeadUpDisplayTest {

    private static final Units.UnitSystem METRIC = Units.UnitSystem.METRIC;
    private final ValueFixtures f = new ValueFixtures();

    @Test
    public void hud01_oneRowPerValueInOrderWithValueUnitAndLabel() {
        f.put(SPEED, 72);
        f.put(RPM, 2100);
        f.preferences.save(RPM, DisplayPreferences.NONE.withLabel("Revs").withColour(0xFF00FF00));

        ValueBoard board = f.board(SPEED, RPM);

        assertEquals(2, board.rows().size());
        ShownValue speed = board.rows().get(0);
        ShownValue rpm = board.rows().get(1);
        assertEquals("72", speed.text(METRIC, Locale.US));
        assertEquals("km/h", speed.unit(METRIC));
        assertEquals("Vehicle speed", speed.label());
        assertEquals("2100", rpm.text(METRIC, Locale.US));
        assertEquals("rpm", rpm.unit(METRIC));
        assertEquals("Revs", rpm.label());
        assertEquals(0xFF00FF00, rpm.colour());
    }

    /**
     * obd-4ji: before Android 8.1 a platform TextView does not size its text to fit, only the
     * AppCompat one does, so the number has to be built as one. This pins the type; how the
     * digits fit on a screen is not something a JVM test can see.
     */
    @Test
    public void hud01_theNumberIsBuiltAsATextViewThatFitsItsTextOnAndroid7And8() throws Exception {
        Class<?> built = HeadUpDisplayActivity.class
                .getDeclaredMethod("numberView", Context.class, int.class).getReturnType();

        assertTrue(built.getName(), AppCompatTextView.class.isAssignableFrom(built));
    }

    @Test
    public void hud02_mirroringIsOnByDefaultAndTheToggleFlipsIt() {
        HudMirror mirror = new HudMirror();
        assertTrue(mirror.isMirrored());

        assertFalse(mirror.toggle());
        assertFalse(mirror.isMirrored());

        assertTrue(mirror.toggle());
        assertTrue(mirror.isMirrored());
    }

    @Test
    public void hud03_updatesReachOnlyTheirRow() {
        ValueBoard board = f.board(SPEED, COOLANT);
        List<Integer> told = new ArrayList<>();
        board.start(f.store, Runnable::run, told::add);

        f.put(COOLANT, 91);

        assertEquals(Collections.singletonList(1), told);
        assertEquals("91", board.rows().get(1).text(METRIC, Locale.US));
        assertEquals(ValueFormat.WAITING, board.rows().get(0).text(METRIC, Locale.US));
        board.stop();
    }

    @Test
    public void hud03_unavailableValuesShowNa() {
        ValueBoard board = f.board(SPEED);
        board.start(f.store, Runnable::run, i -> { });
        f.put(SPEED, 40);

        f.store.put(ValueFixtures.notAvailable(SPEED));

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(0).text(METRIC, Locale.US));
        board.stop();
    }

    @Test
    public void hud03_aPidMarkedUnavailableByTheStoreShowsNa() {
        ValueBoard board = f.board(SPEED);
        board.start(f.store, Runnable::run, i -> { });
        f.put(SPEED, 40);

        f.store.markUnavailable(0x01, 0x0D);

        assertEquals(ValueFormat.NOT_AVAILABLE, board.rows().get(0).text(METRIC, Locale.US));
        board.stop();
    }
}
