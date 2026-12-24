package com.obddroid.ui.valueviews;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * What the chart plots (docs/ui-spec.md 3.5), apart from drawing.
 *
 * <ul>
 *   <li><b>Series.</b> One per selected value, in hand-off order, with its label, unit and
 *       colour (UI-CHART-01).</li>
 *   <li><b>X axis.</b> Seconds since the first point the chart received.</li>
 *   <li><b>Rolling window.</b> Each line keeps the last {@link #WINDOW_SECONDS} seconds (5
 *       minutes), and at most {@link #MAX_POINTS} points, whichever is fewer; older points are
 *       dropped (UI-CHART-03). The view follows the newest {@link #VISIBLE_SECONDS} seconds.</li>
 *   <li><b>Different ranges.</b> Each line is drawn normalised to its own scale, 0 to 100 % of
 *       its range; the legend gives each line's real range. The range is the value's scale from
 *       the display preferences or the definition, else derived from the values seen.</li>
 *   <li><b>Gaps.</b> A reading that is not available or has no number adds no point and ends
 *       the line's current segment, so the line shows a gap (UI-CHART-02). The chart never
 *       reads display text: only {@link DecodedValue#value()} when {@link DecodedValue#hasNumber()}.
 *       The time the screen was paused is a gap in every line ({@link #screenPaused}).</li>
 *   <li><b>Frozen.</b> After a zoom, a pan or a long press the visible window stops following;
 *       points are still recorded. Resuming jumps to the newest data (UI-CHART-04).</li>
 * </ul>
 *
 * Not thread-safe: use it on the screen's thread.
 */
public final class ChartModel {

    /** How much history each line keeps: 5 minutes. */
    public static final double WINDOW_SECONDS = 300.0;
    /** How many points each line keeps at most. */
    public static final int MAX_POINTS = 2000;
    /** How much of the newest history the view shows while following. */
    public static final double VISIBLE_SECONDS = 60.0;

    /** One plotted point: seconds on the X axis, the value in metric units. */
    public static final class Point {
        public final double x;
        public final double value;

        Point(double x, double value) {
            this.x = x;
            this.value = value;
        }
    }

    /** One line. */
    public static final class Series {
        private final ShownValue value;
        /** Runs of points without a gap; the last one grows. */
        private final List<List<Point>> segments = new ArrayList<>();
        private int size;
        private boolean broken = true;

        Series(ShownValue value) {
            this.value = value;
        }

        public ValueKey key() {
            return value.key();
        }

        public String label() {
            return value.label();
        }

        /** ARGB. */
        public int colour() {
            return value.colour();
        }

        public String unit(Units.UnitSystem system) {
            return value.unit(system);
        }

        /** The runs of points between gaps, oldest first. */
        public List<List<Point>> segments() {
            return Collections.unmodifiableList(segments);
        }

        /** The number of points kept. */
        public int size() {
            return size;
        }

        /** The newest point, or null. */
        public Point newest() {
            for (int i = segments.size() - 1; i >= 0; i--) {
                List<Point> s = segments.get(i);
                if (!s.isEmpty()) {
                    return s.get(s.size() - 1);
                }
            }
            return null;
        }

        /**
         * A point's place on the shared Y axis: 0 to 100 % of the line's range. NaN while a
         * derived range has no value yet.
         */
        public double normalised(Point p) {
            double lo = value.scaleMin(Units.UnitSystem.METRIC);
            double hi = value.scaleMax(Units.UnitSystem.METRIC);
            if (Double.isNaN(lo) || Double.isNaN(hi) || hi <= lo) {
                return Double.NaN;
            }
            return (p.value - lo) / (hi - lo) * 100.0;
        }

        /** The legend text: "label (unit) min–max", the range in the chosen units. */
        public String legend(Units.UnitSystem system, Locale locale) {
            StringBuilder b = new StringBuilder(value.label());
            String unit = value.unit(system);
            if (!unit.isEmpty()) {
                b.append(" (").append(unit).append(')');
            }
            double lo = value.scaleMin(system);
            double hi = value.scaleMax(system);
            if (!Double.isNaN(lo) && !Double.isNaN(hi)) {
                b.append(' ').append(ValueFormat.number(lo, value.decimals(), locale)).append('–')
                        .append(ValueFormat.number(hi, value.decimals(), locale));
            }
            return b.toString();
        }

        void add(Point p) {
            if (broken || segments.isEmpty()) {
                segments.add(new ArrayList<>());
                broken = false;
            }
            segments.get(segments.size() - 1).add(p);
            size++;
        }

        void breakLine() {
            broken = true;
        }

        /** Drops points older than {@code oldestX}, and the oldest beyond {@link #MAX_POINTS}. */
        void trim(double oldestX) {
            while (!segments.isEmpty()) {
                List<Point> first = segments.get(0);
                while (!first.isEmpty() && (first.get(0).x < oldestX || size > MAX_POINTS)) {
                    first.remove(0);
                    size--;
                }
                if (!first.isEmpty()) {
                    return;
                }
                segments.remove(0);
                if (segments.isEmpty()) {
                    broken = true;
                }
            }
        }
    }

    private final List<Series> series;
    private final List<String> skipped;
    private long originMillis = Long.MIN_VALUE;
    private double newestX = Double.NaN;
    private boolean frozen;
    private double frozenFrom;
    private double frozenTo;

    ChartModel(List<ShownValue> values, List<String> skipped) {
        List<Series> s = new ArrayList<>(values.size());
        for (ShownValue v : values) {
            s.add(new Series(v));
        }
        this.series = Collections.unmodifiableList(s);
        this.skipped = skipped;
    }

    /** One series per selected value, in hand-off order. */
    public static ChartModel of(ValueBoard board) {
        return new ChartModel(board.rows(), new ArrayList<>(board.skipped()));
    }

    public List<Series> series() {
        return series;
    }

    /** Hand-off texts that named no value the store knows. */
    public List<String> skipped() {
        return Collections.unmodifiableList(skipped);
    }

    public boolean isEmpty() {
        return series.isEmpty();
    }

    /**
     * Records a reading taken at {@code atMillis} (the store's clock).
     *
     * @return true when a point was added
     */
    public boolean onValue(ValueKey key, DecodedValue value, long atMillis) {
        boolean added = false;
        for (Series s : series) {
            if (!ValueSelection.matches(s.key(), key)) {
                continue;
            }
            s.value.update(value);
            if (value == null || !value.hasNumber()) {
                s.breakLine();
                continue;
            }
            if (originMillis == Long.MIN_VALUE) {
                originMillis = atMillis;
            }
            double x = (atMillis - originMillis) / 1000.0;
            if (!Double.isNaN(newestX) && x < newestX) {
                // a late reading would make the line run backwards; plot it at the newest time
                x = newestX;
            }
            s.add(new Point(x, value.value()));
            newestX = Double.isNaN(newestX) ? x : Math.max(newestX, x);
            added = true;
        }
        if (added) {
            for (Series s : series) {
                s.trim(newestX - WINDOW_SECONDS);
            }
        }
        return added;
    }

    /** A PID stopped answering, or values were cleared: its lines get a gap. */
    public void onUnavailable(int service, int pid) {
        for (Series s : series) {
            ValueKey k = s.key();
            if ((service == ValueStore.ANY || k.service() == service) && (pid == ValueStore.ANY || k.pid() == pid)) {
                s.value.markUnavailable();
                s.breakLine();
            }
        }
    }

    /**
     * The screen was paused, so no readings reach the chart until it is back: every line ends
     * its segment here. The time away then shows as a gap, not as a straight line to the next
     * reading (3.5, 2.6). This is not the frozen state: a frozen chart keeps recording.
     */
    public void screenPaused() {
        for (Series s : series) {
            s.breakLine();
        }
    }

    /**
     * The screen is back from a pause. Every value is brought up to the store's state, as
     * {@link ValueBoard#refresh(ValueStore)} does for the gauges: a derived range takes in the newest
     * reading, and a value that became unavailable meanwhile (the PID stopped answering, the
     * store was cleared, or the connection to the vehicle ended) gets a gap. No point is added
     * for a reading taken while away.
     */
    public void screenResumed(ValueStore store) {
        for (Series s : series) {
            ValueBoard.refresh(s.value, store);
            if (!s.value.isAvailable()) {
                s.breakLine();
            }
        }
    }

    /** The newest X, or NaN before the first point. */
    public double newestX() {
        return newestX;
    }

    /** The oldest X still kept, or NaN. */
    public double oldestX() {
        double oldest = Double.NaN;
        for (Series s : series) {
            for (List<Point> seg : s.segments) {
                if (!seg.isEmpty()) {
                    double x = seg.get(0).x;
                    oldest = Double.isNaN(oldest) ? x : Math.min(oldest, x);
                    break;
                }
            }
        }
        return oldest;
    }

    /** True while the view does not follow new data. */
    public boolean isFrozen() {
        return frozen;
    }

    /** Stops following: the visible window stays where it is now. */
    public void freeze() {
        if (!frozen) {
            frozenFrom = visibleFrom();
            frozenTo = visibleTo();
            frozen = true;
        }
    }

    /** Follows new data again, from the newest point. */
    public void resume() {
        frozen = false;
    }

    /** The left end of the visible window, in seconds. */
    public double visibleFrom() {
        if (frozen) {
            return frozenFrom;
        }
        double to = visibleTo();
        return Math.max(0.0, to - VISIBLE_SECONDS);
    }

    /** The right end of the visible window, in seconds. */
    public double visibleTo() {
        if (frozen) {
            return frozenTo;
        }
        return Double.isNaN(newestX) ? VISIBLE_SECONDS : Math.max(newestX, VISIBLE_SECONDS);
    }
}
