package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

import java.util.List;

public class MapTileWindowTest {

    private static final int SIZE = MapTileWindow.SIZE;

    /** World pixel of a position at a zoom, the slippy-map formula the window is built on. */
    private static double worldPixelX(double longitude, int zoom) {
        return (longitude + 180.0) / 360.0 * Math.pow(2.0, zoom) * SIZE;
    }

    private static double worldPixelY(double latitude, int zoom) {
        double latRad = Math.toRadians(latitude);
        return (1.0 - Math.log(Math.tan(latRad) + 1.0 / Math.cos(latRad)) / Math.PI) / 2.0 * Math.pow(2.0, zoom) * SIZE;
    }

    @Test
    public void positionIsAtTheWindowCentre() {
        double lat = 42.2917;
        double lon = -85.5872; // a position well inside a tile, nowhere near its centre
        int zoom = 15;
        MapTileWindow window = MapTileWindow.centredOn(lat, lon, zoom);

        assertEquals(worldPixelX(lon, zoom), window.left + SIZE / 2.0, 1.0);
        assertEquals(worldPixelY(lat, zoom), window.top + SIZE / 2.0, 1.0);
    }

    @Test
    public void tilesAreTheOnesUnderTheWindowAndPlacedWhereTheyOverlapIt() {
        double lat = 42.2917;
        double lon = -85.5872;
        int zoom = 15;
        MapTileWindow window = MapTileWindow.centredOn(lat, lon, zoom);
        List<MapTileWindow.Tile> tiles = window.tiles();

        assertEquals(4, tiles.size());
        int positionTileX = (int) Math.floor(worldPixelX(lon, zoom) / SIZE);
        int positionTileY = (int) Math.floor(worldPixelY(lat, zoom) / SIZE);
        boolean found = false;
        for (MapTileWindow.Tile tile : tiles) {
            // Every tile reaches into the window and sits on the grid.
            assertEquals(tile.x * (long) SIZE - window.left, tile.offsetX);
            assertEquals(tile.y * (long) SIZE - window.top, tile.offsetY);
            assertEquals(true, tile.offsetX > -SIZE && tile.offsetX < SIZE);
            assertEquals(true, tile.offsetY > -SIZE && tile.offsetY < SIZE);
            if (tile.x == positionTileX && tile.y == positionTileY) {
                found = true;
                // The centre of the window is the position, inside the tile that holds it.
                double inTileX = worldPixelX(lon, zoom) - positionTileX * (double) SIZE;
                assertEquals(SIZE / 2.0, tile.offsetX + inTileX, 1.0);
            }
        }
        assertEquals("the tile holding the position is drawn", true, found);
    }

    @Test
    public void windowAlignedWithTheGridNeedsOneTile() {
        // At zoom 1 this position is the centre of tile (1, 1), world pixel (384, 384): the window is that tile.
        MapTileWindow window = MapTileWindow.centredOn(-66.5134, 90.0001, 1);
        List<MapTileWindow.Tile> tiles = window.tiles();

        assertEquals(1, tiles.size());
        assertEquals(1, tiles.get(0).x);
        assertEquals(1, tiles.get(0).y);
        assertEquals(0, tiles.get(0).offsetX);
        assertEquals(0, tiles.get(0).offsetY);
    }

    @Test
    public void columnsWrapRoundTheAntimeridian() {
        MapTileWindow window = MapTileWindow.centredOn(0.0, 179.99, 3);
        int lastColumn = (1 << 3) - 1;
        boolean east = false;
        boolean west = false;
        for (MapTileWindow.Tile tile : window.tiles()) {
            east |= tile.x == lastColumn;
            west |= tile.x == 0;
            assertEquals(true, tile.x >= 0 && tile.x <= lastColumn);
        }
        assertEquals(true, east && west);
    }

    @Test
    public void noRowsBeyondTheTopOfTheWorld() {
        MapTileWindow window = MapTileWindow.centredOn(89.0, 10.0, 2); // clamped to the Mercator limit
        List<MapTileWindow.Tile> tiles = window.tiles();

        assertEquals(2, tiles.size());
        for (MapTileWindow.Tile tile : tiles) {
            assertEquals(0, tile.y);
            assertEquals(SIZE / 2, tile.offsetY);
        }
    }

    @Test
    public void sameWindowForPositionsInTheSamePixel() {
        MapTileWindow a = MapTileWindow.centredOn(42.2917, -85.5872, 15);
        MapTileWindow b = MapTileWindow.centredOn(42.2917, -85.5872, 15);
        MapTileWindow moved = MapTileWindow.centredOn(42.2917, -85.5800, 15);
        MapTileWindow zoomed = MapTileWindow.centredOn(42.2917, -85.5872, 16);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, moved);
        assertNotEquals(a, zoomed);
    }
}
