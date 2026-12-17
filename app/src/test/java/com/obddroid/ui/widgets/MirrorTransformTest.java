package com.obddroid.ui.widgets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** docs/ui-spec.md 3.10: UI-HLP-02. */
public class MirrorTransformTest {

    private static float[] apply(float[] m, float x, float y) {
        return new float[] {m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5]};
    }

    @Test
    public void uiHlp02_offIsTheIdentity() {
        float[] m = MirrorTransform.matrix(false, 1080);
        assertArrayEquals(new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1}, m, 0f);
        assertArrayEquals(new float[] {123, 456}, apply(m, 123, 456), 0f);
        assertEquals(123f, MirrorTransform.mapX(123, 1080, false), 0f);
    }

    @Test
    public void uiHlp02_onIsAHorizontalFlipAboutTheCentre() {
        float w = 1080;
        float[] m = MirrorTransform.matrix(true, w);
        assertArrayEquals(new float[] {-1, 0, w, 0, 1, 0, 0, 0, 1}, m, 0f);
        // Edges swap, the centre line stays, y never changes.
        assertArrayEquals(new float[] {w, 10}, apply(m, 0, 10), 0f);
        assertArrayEquals(new float[] {0, 20}, apply(m, w, 20), 0f);
        assertArrayEquals(new float[] {w / 2, 30}, apply(m, w / 2, 30), 0f);
        assertArrayEquals(new float[] {w - 100, 777}, apply(m, 100, 777), 0f);
        assertEquals(w - 100, MirrorTransform.mapX(100, w, true), 0f);
    }

    @Test
    public void uiHlp02_flipIsItsOwnInverseSoTouchesLandOnTheDrawnChild() {
        float w = 720;
        float[] m = MirrorTransform.matrix(true, w);
        for (float x : new float[] {0, 1, 99.5f, 360, 719}) {
            float[] there = apply(m, x, 5);
            float[] back = apply(m, there[0], there[1]);
            assertEquals(x, back[0], 0f);
            assertEquals(x, MirrorTransform.mapX(MirrorTransform.mapX(x, w, true), w, true), 0f);
        }
    }
}
