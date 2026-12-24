package com.obddroid.ui.valueviews;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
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
    private HudRowPlan plan;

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
        // the rows are as wide as the screen; the screen is built again when that changes
        Configuration config = getResources().getConfiguration();
        plan = HudRowPlan.of(config.screenWidthDp, config.fontScale);
        int side = ScreenViews.dp(this, HudRowPlan.ROW_PADDING_DP);
        int ends = ScreenViews.dp(this, 16);
        rows.setPadding(side, ends, side, ends);
        for (ShownValue v : board.rows()) {
            rows.addView(row(v), new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        glass.addView(rows, new android.widget.FrameLayout.LayoutParams(-1, -1));
        return glass;
    }

    /**
     * The number as large as the row allows, unit and label beside it. The side column takes at
     * most the share of the row that {@link HudRowPlan} gives it: a long label wraps and ends in
     * an ellipsis there, and the number keeps the larger part of the row.
     */
    private View row(ShownValue v) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView number = numberView(this, v.colour());
        row.addView(number, new LinearLayout.LayoutParams(0, -1, 1f));
        numbers.add(number);

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setMinimumWidth(ScreenViews.dp(this, plan.sideMinDp()));
        int sideMax = ScreenViews.dp(this, plan.sideMaxDp());
        TextView unit = ScreenViews.label(this, HudRowPlan.UNIT_SP, ScreenViews.colour(this, R.color.vs_text), false);
        unit.setMaxWidth(sideMax);
        unit.setEllipsize(TextUtils.TruncateAt.END);
        side.addView(unit);
        unitTexts.add(unit);
        TextView name = ScreenViews.label(this, HudRowPlan.LABEL_SP, ScreenViews.colour(this, R.color.vs_text_dim), false);
        name.setMaxLines(2);
        name.setMaxWidth(sideMax);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setText(v.label());
        side.addView(name);
        LinearLayout.LayoutParams sideAt = new LinearLayout.LayoutParams(-2, -2);
        sideAt.setMarginStart(ScreenViews.dp(this, HudRowPlan.GAP_DP));
        row.addView(side, sideAt);
        return row;
    }

    /**
     * The view of a number: one line, sized to fit its bounds. Below Android 8.1 only the
     * AppCompat text view fits its text; on a platform {@code TextView} the TextViewCompat call
     * does nothing there and a long number is cut at the fixed size. So the type returned here is
     * part of the behaviour (HeadUpDisplayTest). The sizes it may take are {@link HudRowPlan}'s:
     * the smallest is low enough that the longest number is not cut (HudRowPlanTest).
     */
    static AppCompatTextView numberView(Context context, int colour) {
        AppCompatTextView number = ScreenViews.style(new AppCompatTextView(context), 96, colour, true);
        number.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        number.setFontFeatureSettings("tnum");
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(number, HudRowPlan.NUMBER_MIN_SP,
                HudRowPlan.NUMBER_MAX_SP, HudRowPlan.NUMBER_STEP_SP, TypedValue.COMPLEX_UNIT_SP);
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
