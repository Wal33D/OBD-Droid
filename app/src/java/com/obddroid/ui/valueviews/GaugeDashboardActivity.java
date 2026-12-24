package com.obddroid.ui.valueviews;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.github.anastr.speedviewlib.SpeedView;
import com.github.anastr.speedviewlib.Speedometer;
import com.github.anastr.speedviewlib.components.Section;
import com.github.anastr.speedviewlib.components.Style;
import com.obddroid.R;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueKey;
import com.obddroid.ui.adapters.RowUpdates;
import com.obddroid.ui.components.VehicleInfoFooter;

import java.util.List;
import java.util.Locale;

/**
 * Gauge dashboard (docs/ui-spec.md 3.3): one half-circle gauge per selected value, in
 * selection order, one column in portrait and two in landscape, the vehicle footer at the
 * bottom. Started with {@link #intent(Context, List)}.
 */
public class GaugeDashboardActivity extends ValueScreenActivity {

    /** Major ticks on a scale; eight intervals. */
    private static final int MAJOR_TICKS = 9;
    /** Minor ticks across the whole scale. */
    private static final int MINOR_TICKS = 32;
    /** How long the needle takes to reach a new value. */
    private static final long NEEDLE_MILLIS = 350L;
    /** Room the footer takes at the bottom. */
    private static final int FOOTER_ROOM_DP = 80;

    private GaugeAdapter adapter;

    /** Opens the dashboard for the values, in the order given. */
    public static Intent intent(Context context, List<ValueKey> keys) {
        return ValueSelection.intent(context, GaugeDashboardActivity.class, keys);
    }

    @Override
    protected int title() {
        return R.string.vs_dashboard_title;
    }

    @Override
    protected int help() {
        return R.string.vs_dashboard_help;
    }

    @Override
    protected boolean floatingControls() {
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScreenWindow.keepScreenOn(this);
    }

    @Override
    protected View buildContent() {
        FrameLayout frame = new FrameLayout(this);

        RecyclerView grid = new RecyclerView(this);
        int side = ScreenViews.dp(this, 6);
        grid.setPadding(side, ScreenViews.dp(this, ScreenViews.TOOLBAR_DP), side, ScreenViews.dp(this, FOOTER_ROOM_DP));
        grid.setClipToPadding(false);
        Configuration c = getResources().getConfiguration();
        grid.setLayoutManager(new GridLayoutManager(this,
                GaugeGrid.columns(c.screenWidthDp, c.orientation == Configuration.ORIENTATION_LANDSCAPE)));
        grid.setItemAnimator(null); // the needle animates; the card must not flash
        adapter = new GaugeAdapter();
        grid.setAdapter(adapter);
        frame.addView(grid, new FrameLayout.LayoutParams(-1, -1));

        View shade = new View(this);
        shade.setBackgroundColor(ScreenViews.colour(this, R.color.background_overlay));
        shade.setClickable(true);
        shade.setVisibility(View.GONE);
        frame.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        VehicleInfoFooter footer = new VehicleInfoFooter(this);
        footer.setBackgroundColor(ScreenViews.colour(this, R.color.background_secondary));
        footer.setElevation(getResources().getDimension(R.dimen.elevation_footer));
        frame.addView(footer, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        footer.attachBackHandler(this);
        footer.setOverlayView(shade);
        return frame;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            board.refresh(store()); // what changed while paused
            RowUpdates.refreshed(adapter);
            board.start(store(), mainThread(), index -> adapter.notifyItemChanged(index, GaugeAdapter.MOVE));
        }
    }

    @Override
    protected void onPause() {
        board.stop();
        super.onPause();
    }

    @Override
    public void onUnitSystemChanged(Units.UnitSystem system) {
        if (adapter != null) {
            RowUpdates.refreshed(adapter);
        }
    }

    private final class GaugeAdapter extends RecyclerView.Adapter<GaugeCard> {
        static final String MOVE = "move";

        @NonNull
        @Override
        public GaugeCard onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new GaugeCard(parent.getContext());
        }

        @Override
        public void onBindViewHolder(@NonNull GaugeCard card, int position) {
            card.show(board.rows().get(position), units.system(), false);
        }

        @Override
        public void onBindViewHolder(@NonNull GaugeCard card, int position, @NonNull List<Object> payloads) {
            card.show(board.rows().get(position), units.system(), payloads.contains(MOVE));
        }

        @Override
        public int getItemCount() {
            return board.rows().size();
        }
    }

    /** One gauge: the half-circle scale, value and unit in its middle, the label under it. */
    private static final class GaugeCard extends RecyclerView.ViewHolder implements GaugeFace.Dial {
        final SpeedView dial;
        final TextView number;
        final TextView unitText;
        final TextView name;
        private final GaugeFace shown;
        private final int needleColour;
        private boolean needleDrawn = true;
        private ValueKey boundKey;
        private int boundColour;

        GaugeCard(Context c) {
            super(new LinearLayout(c));
            LinearLayout card = (LinearLayout) itemView;
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundColor(ScreenViews.colour(c, R.color.vs_surface));
            int pad = ScreenViews.dp(c, 12);
            card.setPadding(pad, pad, pad, ScreenViews.dp(c, 10));
            RecyclerView.LayoutParams at = new RecyclerView.LayoutParams(-1, -2);
            int gap = ScreenViews.dp(c, 6);
            at.setMargins(gap, gap, gap, gap);
            card.setLayoutParams(at);

            FrameLayout face = new FrameLayout(c);
            dial = new SpeedView(c);
            face.addView(dial, new FrameLayout.LayoutParams(-1, -2));
            LinearLayout reading = new LinearLayout(c);
            reading.setGravity(Gravity.CENTER);
            number = ScreenViews.label(c, 30, ScreenViews.colour(c, R.color.vs_text), true);
            number.setFontFeatureSettings("tnum");
            unitText = ScreenViews.label(c, 16, ScreenViews.colour(c, R.color.vs_text_dim), false);
            reading.addView(number);
            LinearLayout.LayoutParams unitAt = new LinearLayout.LayoutParams(-2, -2);
            unitAt.setMarginStart(ScreenViews.dp(c, 6));
            reading.addView(unitText, unitAt);
            face.addView(reading, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            card.addView(face, new LinearLayout.LayoutParams(-1, -2));

            name = ScreenViews.label(c, 15, ScreenViews.colour(c, R.color.vs_text), false);
            name.setGravity(Gravity.CENTER);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameAt = new LinearLayout.LayoutParams(-1, -2);
            nameAt.topMargin = ScreenViews.dp(c, 6);
            card.addView(name, nameAt);

            dial.setSpeedometerMode(Speedometer.Mode.TOP);
            dial.setWithTremble(false);
            dial.setWithIndicatorLight(false);
            dial.setUnit("");
            dial.setSpeedTextListener(speed -> "");
            dial.setSpeedTextSize(0f);
            dial.setUnitTextSize(0f);
            dial.setTickNumber(MAJOR_TICKS);
            dial.setMarksNumber(MINOR_TICKS);
            dial.setTextSize(ScreenViews.sp(c, 11));
            dial.setBackgroundCircleColor(0x00000000);
            needleColour = ScreenViews.colour(c, R.color.vs_needle);
            dial.setCenterCircleColor(needleColour);
            dial.getIndicator().setColor(needleColour);
            shown = new GaugeFace(this); // last: it empties the dial
        }

        /** The card is reused for other values, so everything on it is set from {@code v}. */
        void show(ShownValue v, Units.UnitSystem system, boolean animate) {
            if (!v.key().equals(boundKey) || v.colour() != boundColour) {
                boundKey = v.key();
                boundColour = v.colour();
                tint(v.colour());
                name.setText(v.label());
            }
            shown.show(v, system, animate);
            number.setText(v.text(system, Locale.getDefault()));
            unitText.setText(v.unit(system));
        }

        @Override
        public void scale(float lo, float hi) {
            dial.setMinMaxSpeed(lo, hi);
            final int digits = tickDecimals(lo, hi);
            final Locale locale = Locale.getDefault();
            dial.setOnPrintTickLabel((index, tick) -> ValueFormat.number(tick, digits, locale));
        }

        @Override
        public void noScale() {
            dial.setOnPrintTickLabel((index, tick) -> "");
        }

        @Override
        public void needle(float at, boolean animate) {
            drawNeedle(true);
            if (animate) {
                dial.speedTo(at, NEEDLE_MILLIS);
            } else {
                dial.setSpeedAt(at);
            }
        }

        @Override
        public void noNeedle() {
            dial.stop(); // a glide in progress would otherwise go on
            drawNeedle(false);
        }

        /** Shows or hides the needle and its hub. */
        private void drawNeedle(boolean drawn) {
            if (drawn == needleDrawn) {
                return;
            }
            needleDrawn = drawn;
            int colour = drawn ? needleColour : 0x00000000;
            dial.setCenterCircleColor(colour);
            dial.getIndicator().setColor(colour);
            dial.invalidate();
        }

        /** The scale band, major tick labels and minor ticks in the value's colour (3.3, 2.5). */
        private void tint(int argb) {
            dial.clearSections();
            dial.addSections(new Section(0f, 1f, argb, dial.getSpeedometerWidth(), Style.BUTT));
            dial.setMarkColor((argb & 0x00FFFFFF) | 0x99000000);
            dial.setTextColor(argb);
        }

        /** Tick labels need decimals only on narrow scales. */
        private static int tickDecimals(double min, double max) {
            double step = (max - min) / (MAJOR_TICKS - 1);
            if (step >= 1) {
                return 0;
            }
            return step >= 0.1 ? 1 : 2;
        }
    }
}
