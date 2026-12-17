package com.obddroid.ui.widgets;

import android.graphics.Matrix;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.FrameLayout;

/**
 * A container that draws its children flipped left to right when mirroring is on, for reading
 * the head-up display as a reflection in the windscreen (docs/ui-spec.md 3.10). With mirroring
 * off it behaves as a plain {@link FrameLayout}. Touches are flipped the same way, so they still
 * land on the child drawn under the finger. The transform is {@link MirrorTransform}.
 */
public class MirroredFrameLayout extends FrameLayout {

    private boolean mirrored;
    private final Matrix touchMatrix = new Matrix();

    public MirroredFrameLayout(android.content.Context host) {
        super(host);
    }

    public MirroredFrameLayout(android.content.Context host, AttributeSet xmlAttributes) {
        super(host, xmlAttributes);
    }

    public MirroredFrameLayout(android.content.Context host, AttributeSet xmlAttributes, int styleAttribute) {
        super(host, xmlAttributes, styleAttribute);
    }

    /** Turns mirroring on or off and redraws. */
    public void setMirrored(boolean mirrored) {
        if (this.mirrored != mirrored) {
            this.mirrored = mirrored;
            invalidate();
        }
    }

    public boolean isMirrored() {
        return mirrored;
    }

    @Override
    protected void dispatchDraw(android.graphics.Canvas surface) {
        if (!mirrored) {
            super.dispatchDraw(surface);
            return;
        }
        int saved = surface.save();
        surface.scale(-1f, 1f, getWidth() / 2f, 0f);
        super.dispatchDraw(surface);
        surface.restoreToCount(saved);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!mirrored) {
            return super.dispatchTouchEvent(event);
        }
        MotionEvent flipped = MotionEvent.obtain(event);
        touchMatrix.setValues(MirrorTransform.matrix(true, getWidth()));
        flipped.transform(touchMatrix);
        try {
            return super.dispatchTouchEvent(flipped);
        } finally {
            flipped.recycle();
        }
    }
}
