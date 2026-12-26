package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * obd-hwt5: the map of a position the car has left does not stay up when the new map cannot be drawn.
 * Invented positions; this build has no tile source, so every tile URL is "" and nothing is downloaded.
 */
public class MapTileFailureTest {
    private static final int ZOOM = 16;
    private static final String TILE_URL = MapTileConfig.tileUrl(ZOOM, 0, 0);
    private static final MapTileWindow OLD = MapTileWindow.centredOn(1.5, -2.25, ZOOM);
    /** About 30 m from OLD: still in its picture. */
    private static final MapTileWindow NEAR = MapTileWindow.centredOn(1.5, -2.2497, ZOOM);
    /** About 2 km from OLD: outside its picture. */
    private static final MapTileWindow FAR = MapTileWindow.centredOn(1.5, -2.23, ZOOM);

    /** android.jar's ImageView is a stub in unit tests: this one keeps its picture and tag. */
    private static final class MapView extends ImageView {
        private Drawable picture = new ColorDrawable();
        private Object tag;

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
    private final MapTileHelper.ViewState state = MapTileHelper.stateOf(view);

    @Before
    public void theOldMapIsShown() {
        MapTileHelper.failedAt.clear();
        state.shown = OLD;
    }

    @After
    public void forgetFailures() {
        MapTileHelper.failedAt.clear();
    }

    @Test
    public void aFailedTileTakesTheOldMapOff() {
        MapTileHelper.failedAt.put(TILE_URL, System.currentTimeMillis());
        state.wanted = NEAR;

        MapTileHelper.show(view, state);

        assertNull(view.getDrawable());
        assertNull(state.shown);
        assertNull("the same position is asked for again later", state.wanted);
    }

    @Test
    public void aSlowFetchTakesTheMapOffOnceTheCarHasLeftIt() {
        state.fetching = true;
        state.wanted = FAR;

        MapTileHelper.show(view, state);

        assertNull(view.getDrawable());
        assertNull(state.shown);
        assertEquals(FAR, state.wanted);
    }

    /** Otherwise the map would blink at every tile border. */
    @Test
    public void aFetchLeavesTheMapUpWhileTheCarIsStillOnIt() {
        state.fetching = true;
        state.wanted = NEAR;

        MapTileHelper.show(view, state);

        assertNotNull(view.getDrawable());
        assertEquals(OLD, state.shown);
        assertEquals(NEAR, state.wanted);
    }

    @Test
    public void aWindowContainsThePositionsInItsSquareAtItsZoom() {
        assertTrue(OLD.containsCentreOf(OLD));
        assertTrue(OLD.containsCentreOf(NEAR));
        assertFalse(OLD.containsCentreOf(FAR));
        assertFalse(FAR.containsCentreOf(OLD));
        assertFalse(OLD.containsCentreOf(MapTileWindow.centredOn(1.52, -2.25, ZOOM)));
        assertFalse(OLD.containsCentreOf(MapTileWindow.centredOn(1.5, -2.25, ZOOM - 1)));
    }
}
