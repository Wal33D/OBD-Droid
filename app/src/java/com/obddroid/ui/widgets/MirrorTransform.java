package com.obddroid.ui.widgets;

/**
 * The transform of the {@link MirroredFrameLayout} (docs/ui-spec.md 3.10): the identity when
 * mirroring is off, a left-to-right flip about the vertical centre line when it is on (scale X
 * of -1 around {@code width / 2}, so {@code x' = width - x}). The flip is its own inverse, so the
 * same transform maps a touch on the screen back to the child under it. Plain Java, for tests.
 */
public final class MirrorTransform {

    private MirrorTransform() {
    }

    /**
     * The 3 x 3 matrix in row-major order, as {@code android.graphics.Matrix#setValues} takes it.
     *
     * @param width the container's width in pixels
     */
    public static float[] matrix(boolean mirrored, float width) {
        if (!mirrored) {
            return new float[] {1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f};
        }
        return new float[] {-1f, 0f, width, 0f, 1f, 0f, 0f, 0f, 1f};
    }

    /** Where an x coordinate lands: unchanged when off, {@code width - x} when on. */
    public static float mapX(float x, float width, boolean mirrored) {
        return mirrored ? width - x : x;
    }
}
