package com.obddroid.ui.valueviews;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.github.mikephil.charting.charts.LineChart;
import com.github.mikephil.charting.components.Legend;
import com.github.mikephil.charting.components.LegendEntry;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import com.github.mikephil.charting.formatter.ValueFormatter;
import com.github.mikephil.charting.listener.ChartTouchListener;
import com.github.mikephil.charting.listener.OnChartGestureListener;
import com.obddroid.R;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueKey;
import com.obddroid.recording.AppFiles;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Chart (docs/ui-spec.md 3.5): the selected values over time, one line each in its colour,
 * each normalised to its own range (the legend gives the range). Pinch, drag or a long press
 * freezes the view; a tap on "Paused" follows new data again. The camera action saves the visible
 * chart as a PNG and offers it through the share sheet. The rules live in {@link ChartModel};
 * this class draws. Started with {@link #intent(Context, List)}.
 */
public class ValueChartActivity extends ValueScreenActivity implements OnChartGestureListener {

    /** Keeps the recorded lines across a rotation. */
    public static final class History extends ViewModel {
        ChartModel model;
    }

    private static final int ITEM_SNAPSHOT = FIRST_SCREEN_ITEM;

    /** At most this often the chart is redrawn while following. */
    private static final long REDRAW_MILLIS = 250L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable redraw = this::redrawNow;
    private boolean redrawPending;

    private ChartModel model;
    private ValueFeed feed;
    private LineChart chart;
    private TextView paused;

    /** Opens the chart for the values, in the order given. */
    public static Intent intent(Context context, List<ValueKey> keys) {
        return ValueSelection.intent(context, ValueChartActivity.class, keys);
    }

    @Override
    protected int title() {
        return R.string.vs_chart_title;
    }

    @Override
    protected int help() {
        return R.string.vs_chart_help;
    }

    @Override
    protected View buildContent() {
        History history = new ViewModelProvider(this).get(History.class);
        if (history.model == null) {
            history.model = ChartModel.of(board);
        }
        model = history.model;
        List<ValueKey> keys = new ArrayList<>();
        for (ChartModel.Series s : model.series()) {
            keys.add(s.key());
        }
        feed = new ValueFeed(keys);
        if (model.isFrozen()) {
            // a rotation keeps the history but not the zoom: show it from the newest data
            model.resume();
        }

        FrameLayout frame = new FrameLayout(this);
        chart = new LineChart(this);
        int inset = ScreenViews.dp(this, 4);
        chart.setPadding(inset, inset, inset, inset);
        frame.addView(chart, new FrameLayout.LayoutParams(-1, -1));

        paused = ScreenViews.label(this, 14, ScreenViews.colour(this, R.color.vs_paused), true);
        paused.setText(R.string.vs_chart_paused);
        paused.setBackgroundColor(ScreenViews.colour(this, R.color.vs_controls_background));
        int padX = ScreenViews.dp(this, 14);
        int padY = ScreenViews.dp(this, 6);
        paused.setPadding(padX, padY, padX, padY);
        paused.setVisibility(View.GONE);
        paused.setOnClickListener(v -> resume());
        FrameLayout.LayoutParams pausedAt = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        pausedAt.topMargin = ScreenViews.dp(this, 8);
        frame.addView(paused, pausedAt);

        setUpChart();
        return frame;
    }

    private void setUpChart() {
        int text = ContextCompat.getColor(this, R.color.vs_text);
        int dim = ContextCompat.getColor(this, R.color.vs_text_dim);
        int grid = ContextCompat.getColor(this, R.color.vs_grid);

        chart.setNoDataText(getString(R.string.vs_chart_waiting));
        chart.setNoDataTextColor(dim);
        chart.setBackgroundColor(ContextCompat.getColor(this, R.color.vs_background));
        // touch, drag, zoom and double-tap zoom are on by default (3.5: pinch and pan)
        chart.setClipValuesToContent(true);
        chart.setHighlightPerTapEnabled(false);
        chart.setHighlightPerDragEnabled(false);
        chart.setOnChartGestureListener(this);
        chart.getDescription().setText(getString(R.string.vs_chart_axis_hint));
        chart.getDescription().setTextColor(dim);

        XAxis x = chart.getXAxis();
        x.setPosition(XAxis.XAxisPosition.BOTTOM);
        x.setTextColor(dim);
        x.setGridColor(grid);
        x.setDrawGridLines(false);
        x.setGranularity(1f);
        x.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float seconds) {
                int s = Math.max(0, Math.round(seconds));
                return String.format(Locale.getDefault(), "%d:%02d", s / 60, s % 60);
            }
        });

        YAxis left = chart.getAxisLeft();
        left.setAxisMinimum(0f);
        left.setAxisMaximum(100f);
        left.setTextColor(dim);
        left.setGridColor(grid);
        left.setDrawGridLines(true);
        left.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float percent) {
                return String.format(Locale.getDefault(), "%d %%", Math.round(percent));
            }
        });
        chart.getAxisRight().setEnabled(false);

        // the legend sits below the chart, left to right, by default
        chart.getLegend().setTextColor(text);
        chart.getLegend().setWordWrapEnabled(true);
        setLegend();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (model != null) {
            feed.start(store(), mainThread(), new ValueFeed.Sink() {
                @Override
                public void onValue(ValueKey key, DecodedValue value, long atMillis) {
                    if (model.onValue(key, value, atMillis) || !value.hasNumber()) {
                        scheduleRedraw();
                    }
                }

                @Override
                public void onUnavailable(int service, int pid) {
                    model.onUnavailable(service, pid);
                    scheduleRedraw();
                }
            });
            model.screenResumed(store()); // what became unavailable while paused
            redrawNow();
        }
    }

    @Override
    protected void onPause() {
        if (feed != null) {
            feed.stop();
        }
        if (model != null) {
            model.screenPaused(); // the time away is a gap, not a line to the next reading (3.5)
        }
        handler.removeCallbacks(redraw);
        redrawPending = false;
        super.onPause();
    }

    @Override
    public void onUnitSystemChanged(Units.UnitSystem system) {
        if (model != null) {
            setLegend();
            chart.invalidate();
        }
    }

    @Override
    protected void addMenuItems(Menu menu) {
        menu.add(Menu.NONE, ITEM_SNAPSHOT, 10, R.string.vs_action_snapshot).setIcon(R.drawable.ic_camera_24)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
    }

    @Override
    protected boolean onMenuItem(MenuItem item) {
        if (item.getItemId() != ITEM_SNAPSHOT) {
            return false;
        }
        snapshot();
        return true;
    }

    // ---- drawing --------------------------------------------------------------------------

    private void scheduleRedraw() {
        if (!redrawPending && !model.isFrozen()) {
            redrawPending = true;
            handler.postDelayed(redraw, REDRAW_MILLIS);
        }
    }

    /** Draws the model while following; a frozen chart keeps what it shows. */
    private void redrawNow() {
        redrawPending = false;
        if (model == null || model.isFrozen()) {
            return;
        }
        LineData data = new LineData();
        for (ChartModel.Series s : model.series()) {
            for (List<ChartModel.Point> segment : s.segments()) {
                List<Entry> entries = new ArrayList<>(segment.size());
                for (ChartModel.Point p : segment) {
                    double y = s.normalised(p);
                    if (!Double.isNaN(y)) {
                        entries.add(new Entry((float) p.x, (float) y));
                    }
                }
                if (!entries.isEmpty()) {
                    data.addDataSet(line(entries, s));
                }
            }
        }
        setLegend();
        if (data.getDataSetCount() == 0) {
            chart.clear();
            return;
        }
        chart.setData(data);
        chart.setVisibleXRangeMaximum((float) ChartModel.VISIBLE_SECONDS);
        chart.moveViewToX((float) model.visibleFrom());
        chart.invalidate();
    }

    private static LineDataSet line(List<Entry> entries, ChartModel.Series s) {
        LineDataSet set = new LineDataSet(entries, s.label());
        set.setColor(s.colour());
        set.setLineWidth(2f);
        // a lone point between two gaps would be invisible without its dot
        set.setDrawCircles(entries.size() == 1);
        set.setCircleColor(s.colour());
        set.setCircleRadius(2.5f);
        set.setDrawCircleHole(false);
        set.setDrawValues(false);
        set.setHighlightEnabled(false);
        set.setAxisDependency(YAxis.AxisDependency.LEFT);
        set.setMode(LineDataSet.Mode.LINEAR);
        return set;
    }

    /** One legend entry per value (segments share it), with its real range. */
    private void setLegend() {
        List<LegendEntry> entries = new ArrayList<>();
        Locale locale = Locale.getDefault();
        for (ChartModel.Series s : model.series()) {
            entries.add(new LegendEntry(s.legend(units.system(), locale), Legend.LegendForm.LINE, 14f, 3f, null,
                    s.colour()));
        }
        chart.getLegend().setCustom(entries);
    }

    // ---- frozen state -----------------------------------------------------------------------

    private void freeze() {
        if (model == null || model.isFrozen()) {
            return;
        }
        model.freeze();
        handler.removeCallbacks(redraw);
        redrawPending = false;
        // let the user zoom out over the whole recorded window
        chart.setVisibleXRangeMaximum((float) ChartModel.WINDOW_SECONDS);
        paused.setVisibility(View.VISIBLE);
    }

    private void resume() {
        if (model == null) {
            return;
        }
        model.resume();
        paused.setVisibility(View.GONE);
        chart.fitScreen();
        redrawNow();
    }

    @Override
    public void onChartGestureStart(MotionEvent me, ChartTouchListener.ChartGesture lastPerformedGesture) {
    }

    @Override
    public void onChartGestureEnd(MotionEvent me, ChartTouchListener.ChartGesture lastPerformedGesture) {
        switch (lastPerformedGesture) {
            case DRAG:
            case X_ZOOM:
            case Y_ZOOM:
            case PINCH_ZOOM:
            case DOUBLE_TAP:
                freeze();
                break;
            default:
                break;
        }
    }

    @Override
    public void onChartLongPressed(MotionEvent me) {
        freeze();
    }

    @Override
    public void onChartDoubleTapped(MotionEvent me) {
        freeze();
    }

    @Override
    public void onChartSingleTapped(MotionEvent me) {
    }

    @Override
    public void onChartFling(MotionEvent me1, MotionEvent me2, float velocityX, float velocityY) {
    }

    @Override
    public void onChartScale(MotionEvent me, float scaleX, float scaleY) {
        freeze();
    }

    @Override
    public void onChartTranslate(MotionEvent me, float dX, float dY) {
        freeze();
    }

    // ---- snapshot ---------------------------------------------------------------------------

    private void snapshot() {
        final Bitmap picture = chart.getChartBitmap();
        final Context app = getApplicationContext();
        final long now = System.currentTimeMillis();
        new Thread(() -> {
            ChartSnapshot.Shot shot = null;
            try {
                File folder = AppFiles.exportsDir(app);
                shot = new ChartSnapshot(folder, f -> AppFiles.contentUri(app, f).toString())
                        .save(out -> picture.compress(Bitmap.CompressFormat.PNG, 100, out), now, TimeZone.getDefault());
            } catch (Exception e) {
                shot = null;
            } finally {
                picture.recycle();
            }
            final ChartSnapshot.Shot saved = shot;
            runOnUiThread(() -> share(saved));
        }, "chart-snapshot").start();
    }

    private void share(ChartSnapshot.Shot shot) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (shot == null) {
            Toast.makeText(this, R.string.vs_snapshot_failed, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(AppFiles.shareIntent(this, shot.file, shot.mimeType, getString(R.string.vs_snapshot_share_title)));
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.vs_snapshot_failed, Toast.LENGTH_LONG).show();
        }
    }
}
