package com.obddroid.ui.valueviews;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.widget.TextViewCompat;

import com.obddroid.R;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueKey;
import com.obddroid.ui.widgets.MirroredFrameLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Head-up display (docs/ui-spec.md 3.4): one row per selected value, the number very large in
 * the value's colour, drawn mirrored so its reflection in the windscreen reads the right way
 * round. Black background, screen on at full brightness, system bars hidden, controls
 * auto-hide. Started with {@link #intent(Context, List)}.
 */
public class HeadUpDisplayActivity extends ValueScreenActivity {

    private static final String STATE_MIRRORED = "vs_hud_mirrored";
    private static final int ITEM_MIRROR = FIRST_SCREEN_ITEM;

    private final HudMirror mirror = new HudMirror();
    private final List<TextView> numbers = new ArrayList<>();
    private final List<TextView> unitTexts = new ArrayList<>();
    private MirroredFrameLayout glass;

    /** Opens the head-up display for the values, in the order given. */
    public static Intent intent(Context context, List<ValueKey> keys) {
        return ValueSelection.intent(context, HeadUpDisplayActivity.class, keys);
    }

    @Override
    protected int title() {
        return R.string.vs_hud_title;
    }

    @Override
    protected int help() {
        return R.string.vs_hud_help;
    }

    @Override
    protected boolean floatingControls() {
        return true;
    }

    @Override
    protected boolean alwaysImmersive() {
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (savedInstanceState != null) {
            mirror.setMirrored(savedInstanceState.getBoolean(STATE_MIRRORED, true));
        }
        super.onCreate(savedInstanceState);
        ScreenWindow.keepScreenOn(this);
        ScreenWindow.fullBrightness(this);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_MIRRORED, mirror.isMirrored());
    }

    @Override
    protected View buildContent() {
        glass = new MirroredFrameLayout(this);
        glass.setMirrored(mirror.isMirrored());
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        int side = ScreenViews.dp(this, 24);
        int ends = ScreenViews.dp(this, 16);
        rows.setPadding(side, ends, side, ends);
        for (ShownValue v : board.rows()) {
            rows.addView(row(v), new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        glass.addView(rows, new android.widget.FrameLayout.LayoutParams(-1, -1));
        return glass;
    }

    /** The number as large as the row allows, unit and label beside it. */
    private View row(ShownValue v) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView number = numberView(this, v.colour());
        row.addView(number, new LinearLayout.LayoutParams(0, -1, 1f));
        numbers.add(number);

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setMinimumWidth(ScreenViews.dp(this, 96));
        TextView unit = ScreenViews.label(this, 28, ScreenViews.colour(this, R.color.vs_text), false);
        side.addView(unit);
        unitTexts.add(unit);
        TextView name = ScreenViews.label(this, 18, ScreenViews.colour(this, R.color.vs_text_dim), false);
        name.setMaxLines(2);
        name.setMaxWidth(ScreenViews.dp(this, 220));
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setText(v.label());
        side.addView(name);
        LinearLayout.LayoutParams sideAt = new LinearLayout.LayoutParams(-2, -2);
        sideAt.setMarginStart(ScreenViews.dp(this, 16));
        row.addView(side, sideAt);
        return row;
    }

    /**
     * The view of a number: one line, sized to fit its bounds. Below Android 8.1 only the
     * AppCompat text view fits its text; on a platform {@code TextView} the TextViewCompat call
     * does nothing there and a long number is cut at the fixed size. So the type returned here is
     * part of the behaviour (HeadUpDisplayTest).
     */
    static AppCompatTextView numberView(Context context, int colour) {
        AppCompatTextView number = ScreenViews.style(new AppCompatTextView(context), 96, colour, true);
        number.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        number.setFontFeatureSettings("tnum");
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(number, 24, 160, 2, TypedValue.COMPLEX_UNIT_SP);
        return number;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!board.isEmpty()) {
            board.refresh(store()); // what changed while paused
            showAll();
            board.start(store(), mainThread(), this::show);
        }
    }

    @Override
    protected void onPause() {
        board.stop();
        super.onPause();
    }

    @Override
    public void onUnitSystemChanged(Units.UnitSystem system) {
        showAll();
    }

    @Override
    protected void addMenuItems(Menu menu) {
        menu.add(Menu.NONE, ITEM_MIRROR, 10, R.string.vs_action_mirror).setCheckable(true)
                .setChecked(mirror.isMirrored());
    }

    @Override
    protected boolean onMenuItem(MenuItem item) {
        if (item.getItemId() != ITEM_MIRROR) {
            return false;
        }
        boolean on = mirror.toggle();
        item.setChecked(on);
        glass.setMirrored(on);
        return true;
    }

    private void showAll() {
        for (int i = 0; i < numbers.size(); i++) {
            show(i);
        }
    }

    private void show(int index) {
        if (index < 0 || index >= numbers.size()) {
            return;
        }
        ShownValue v = board.rows().get(index);
        Units.UnitSystem system = units.system();
        numbers.get(index).setText(v.text(system, Locale.getDefault()));
        unitTexts.get(index).setText(v.unit(system));
    }
}
