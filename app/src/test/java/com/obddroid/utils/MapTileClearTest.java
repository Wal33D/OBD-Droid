package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import org.junit.Test;

/** obd-7oyi: without a position the map preview shows no map. Invented position, nothing is downloaded. */
public class MapTileClearTest {

    /** android.jar's ImageView is a stub in unit tests: this one keeps its picture and tag. */
    private static final class MapView extends ImageView {
        private Drawable picture = new ColorDrawable();
        private Object tag;
        private int changes;

        MapView() {
            super(null);
        }

        @Override
        public Drawable getDrawable() {
            return picture;
        }

        @Override
        public void setImageDrawable(Drawable drawable) {
            picture = drawable;
            changes++;
        }

        @Override
        public Object getTag(int key) {
            return tag;
        }

        @Override
        public void setTag(int key, Object value) {
            tag = value;
        }
    }

    private final MapView view = new MapView();

    @Test
    public void theLastMapIsTakenOffOnce() {
        MapTileHelper.clearMap(view);
        MapTileHelper.clearMap(view); // the screen asks ten times a second

        assertNull(view.getDrawable());
        assertEquals(1, view.changes);
    }

    /** Otherwise the fetch would draw the old position, and the same position would not be drawn again. */
    @Test
    public void theViewNoLongerWantsTheLastWindow() {
        MapTileHelper.stateOf(view).wanted = MapTileWindow.centredOn(1.5, -2.25, 16);

        MapTileHelper.clearMap(view);

        assertNull(MapTileHelper.stateOf(view).wanted);
    }

    @Test
    public void aScreenWithoutAMapIsLeftAlone() {
        MapTileHelper.clearMap(null);
    }
}
