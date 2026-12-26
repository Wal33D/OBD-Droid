package com.obddroid.features.trackmode.detection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** An invented drive north from the equator. */
public class LapTraceTest {

    private static final double METRES_PER_DEGREE = Math.toRadians(6371000.0);

    private static PathStep step(double fromMetres, long fromTime, double toMetres, long toTime) {
        return new PathStep(fromMetres / METRES_PER_DEGREE, 0, fromTime,
                toMetres / METRES_PER_DEGREE, 0, toTime);
    }

    /** 100 m in 10 s, 5 s standing, 100 m in 5 s. */
    private static LapTrace drive() {
        LapTrace trace = new LapTrace();
        trace.add(step(0, 1000, 100, 11_000));
        trace.add(step(100, 16_000, 200, 21_000));
        return trace;
    }

    @Test
    public void theTimeToADistanceFollowsTheSpeedThere() {
        LapTrace trace = drive();
        assertEquals(200, trace.length(), 0.001);
        assertEquals(0, trace.timeTo(0));
        assertEquals(5000, trace.timeTo(50));
        assertEquals("10 s, the stop, and half of 5 s", 17_500, trace.timeTo(150));
        assertEquals(20_000, trace.timeTo(200));
        assertEquals("further than ever driven", 20_000, trace.timeTo(500));
    }

    @Test
    public void aLineInsideAStepSplitsIt() {
        LapTrace trace = drive();
        LapTrace next = trace.splitAt(18_500);

        assertEquals(150, trace.length(), 0.001);
        assertEquals(17_500, trace.timeTo(150));
        assertEquals(50, next.length(), 0.001);
        assertEquals(1250, next.timeTo(25));
    }

    @Test
    public void aLineSomeStepsBackMovesThemToTheNextLap() {
        LapTrace trace = drive();
        trace.add(step(200, 21_000, 300, 26_000));
        LapTrace next = trace.splitAt(6000);

        assertEquals(50, trace.length(), 0.001);
        assertEquals(250, next.length(), 0.001);
        assertEquals("just before the stop", 4000, next.timeTo(40));
        assertEquals(20_000, next.timeTo(250));
    }

    @Test
    public void anEmptyTraceHasNoLength() {
        LapTrace trace = new LapTrace();
        assertEquals(0, trace.length(), 0);
        assertEquals(0, trace.timeTo(10));
        assertEquals(0, trace.splitAt(1000).length(), 0);
    }
}
