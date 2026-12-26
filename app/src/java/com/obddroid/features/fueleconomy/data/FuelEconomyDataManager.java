package com.obddroid.features.fueleconomy.data;

import com.obddroid.link.Clock;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Average fuel economy over the last 5 minutes, 30 minutes and 3 hours.
 *
 * Each average is the distance driven in that time divided by the fuel used for it, so a minute at
 * a high fuel flow weighs as much as it burned. Distance and fuel are added up between one reading
 * and the next; nothing is added across a gap in the readings or a stop.
 *
 * This class is thread-safe for concurrent updates.
 */
public class FuelEconomyDataManager {

    /** Readings further apart than this are a gap: what the car did in between is not known. */
    static final long MAX_GAP_MILLIS = 10_000L;

    private static final long RECENT_MILLIS = 5 * 60_000L;
    private static final long MEDIUM_MILLIS = 30 * 60_000L;
    private static final long LONG_TERM_MILLIS = 3 * 60 * 60_000L;

    /** Distance and fuel are kept in slices this long, so 3 hours stay small. */
    private static final long SLICE_MILLIS = 5_000L;

    private static final double MILLIS_PER_HOUR = 3_600_000.0;

    private static final class Slice {
        final long startMillis;
        double miles;
        double gallons;

        Slice(long startMillis) {
            this.startMillis = startMillis;
        }
    }

    private final Clock clock;
    private final Deque<Slice> slices = new ArrayDeque<>();

    // The reading in force since lastAtMillis, until the next one arrives
    private boolean hasLast = false;
    private long lastAtMillis;
    private float lastSpeedMph;
    private float lastFuelRateGalH;

    /**
     * @param clock the clock the readings are stamped with; the averages end at its current time
     */
    public FuelEconomyDataManager(Clock clock) {
        this.clock = clock;
    }

    /**
     * Add a reading taken while driving. It counts from now until the next one, so the same
     * reading given twice (same time) adds nothing.
     *
     * @param atMillis when the speed was read, on this object's clock
     */
    public synchronized void addReading(long atMillis, float speedMph, float fuelRateGalH) {
        if (!isPositive(speedMph) || !isPositive(fuelRateGalH)) {
            pause();
            return;
        }

        if (hasLast) {
            long elapsed = atMillis - lastAtMillis;
            if (elapsed > 0 && elapsed <= MAX_GAP_MILLIS) {
                double hours = elapsed / MILLIS_PER_HOUR;
                Slice slice = sliceAt(lastAtMillis);
                slice.miles += lastSpeedMph * hours;
                slice.gallons += lastFuelRateGalH * hours;
            }
        }

        hasLast = true;
        lastAtMillis = atMillis;
        lastSpeedMph = speedMph;
        lastFuelRateGalH = fuelRateGalH;
    }

    /** The car stopped or the readings ended: the time until the next reading does not count. */
    public synchronized void pause() {
        hasLast = false;
    }

    /**
     * Get average MPG for long period (0-3 hours), 0 without readings
     */
    public synchronized float getLongTermAverage() {
        return averageSince(clock.nowMillis() - LONG_TERM_MILLIS);
    }

    /**
     * Get all three averages at once for chart display; each is 0 without readings in its period
     */
    public synchronized HistoricalData getHistoricalData() {
        long now = clock.nowMillis();
        return new HistoricalData(
            averageSince(now - RECENT_MILLIS),
            averageSince(now - MEDIUM_MILLIS),
            averageSince(now - LONG_TERM_MILLIS)
        );
    }

    /**
     * Reset all historical data
     */
    public synchronized void reset() {
        slices.clear();
        pause();
    }

    /**
     * Check if we have enough data for display
     */
    public synchronized boolean hasData() {
        return getLongTermAverage() > 0;
    }

    private static boolean isPositive(float value) {
        return value > 0 && !Float.isInfinite(value);
    }

    private Slice sliceAt(long atMillis) {
        Slice newest = slices.peekLast();
        if (newest == null || atMillis - newest.startMillis >= SLICE_MILLIS) {
            newest = new Slice(atMillis);
            slices.addLast(newest);
            while (atMillis - slices.peekFirst().startMillis > LONG_TERM_MILLIS) {
                slices.removeFirst();
            }
        }
        return newest;
    }

    private float averageSince(long sinceMillis) {
        double miles = 0;
        double gallons = 0;
        for (Slice slice : slices) {
            if (slice.startMillis >= sinceMillis) {
                miles += slice.miles;
                gallons += slice.gallons;
            }
        }
        return gallons > 0 ? (float) (miles / gallons) : 0f;
    }

    /**
     * Data class to hold all three historical averages
     */
    public static class HistoricalData {
        public final float recentAverage;   // 0-5 min
        public final float mediumAverage;   // 0-30 min
        public final float longTermAverage; // 0-3 hours

        public HistoricalData(float recent, float medium, float longTerm) {
            this.recentAverage = recent;
            this.mediumAverage = medium;
            this.longTermAverage = longTerm;
        }
    }
}
