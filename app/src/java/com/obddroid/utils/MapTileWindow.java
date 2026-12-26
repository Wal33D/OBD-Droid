package com.obddroid.utils;

import java.util.ArrayList;
import java.util.List;

/**
 * The square of map, {@link #SIZE} pixels across, centred on a GPS position (Web Mercator, the
 * slippy-map tile scheme). It covers parts of up to four tiles; {@link #tiles()} says which ones and
 * where each sits in the square, so the position always lands at the square's centre.
 * <p>
 * Plain Java, no Android, so it is unit tested on the JVM.
 */
final class MapTileWindow {
    /** Pixels across a tile and across the window. */
    static final int SIZE = 256;
    /** Web Mercator stops here; the poles have no tiles. */
    private static final double MAX_LATITUDE = 85.05112878;

    final int zoom;
    /** World pixel (at this zoom) of the window's top-left corner. */
    final long left;
    final long top;

    private MapTileWindow(int zoom, long left, long top) {
        this.zoom = zoom;
        this.left = left;
        this.top = top;
    }

    /** The window centred on {@code latitude, longitude} at {@code zoom}. */
    static MapTileWindow centredOn(double latitude, double longitude, int zoom) {
        double lat = Math.max(-MAX_LATITUDE, Math.min(MAX_LATITUDE, latitude));
        double worldTiles = Math.pow(2.0, zoom);
        double tileX = (longitude + 180.0) / 360.0 * worldTiles;
        double latRad = Math.toRadians(lat);
        double tileY = (1.0 - Math.log(Math.tan(latRad) + 1.0 / Math.cos(latRad)) / Math.PI) / 2.0 * worldTiles;
        long pixelX = (long) Math.floor(tileX * SIZE);
        long worldPixels = (1L << zoom) * SIZE;
        long pixelY = Math.max(0, Math.min(worldPixels - 1, (long) Math.floor(tileY * SIZE)));
        return new MapTileWindow(zoom, pixelX - SIZE / 2, pixelY - SIZE / 2);
    }

    /**
     * The tiles the window covers, left to right then top to bottom. Columns wrap round the
     * antimeridian; rows above the top or below the bottom of the world are left out (drawn blank).
     */
    List<Tile> tiles() {
        long worldTiles = 1L << zoom;
        long firstColumn = Math.floorDiv(left, SIZE);
        long lastColumn = Math.floorDiv(left + SIZE - 1, SIZE);
        long firstRow = Math.floorDiv(top, SIZE);
        long lastRow = Math.floorDiv(top + SIZE - 1, SIZE);
        List<Tile> tiles = new ArrayList<>(4);
        for (long row = firstRow; row <= lastRow; row++) {
            if (row < 0 || row >= worldTiles) {
                continue;
            }
            for (long column = firstColumn; column <= lastColumn; column++) {
                tiles.add(new Tile((int) Math.floorMod(column, worldTiles), (int) row,
                        (int) (column * SIZE - left), (int) (row * SIZE - top)));
            }
        }
        return tiles;
    }

    /** True when the position {@code other} is centred on lies in this window's square. */
    boolean containsCentreOf(MapTileWindow other) {
        long x = other.left + SIZE / 2 - left;
        long y = other.top + SIZE / 2 - top;
        return zoom == other.zoom && x >= 0 && x < SIZE && y >= 0 && y < SIZE;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof MapTileWindow)) {
            return false;
        }
        MapTileWindow that = (MapTileWindow) other;
        return zoom == that.zoom && left == that.left && top == that.top;
    }

    @Override
    public int hashCode() {
        return (int) (31 * (31 * zoom + left) + top);
    }

    @Override
    public String toString() {
        return "MapTileWindow{z=" + zoom + ", left=" + left + ", top=" + top + "}";
    }

    /** One tile and where its top-left corner falls in the window (may be negative). */
    static final class Tile {
        final int x;
        final int y;
        final int offsetX;
        final int offsetY;

        Tile(int x, int y, int offsetX, int offsetY) {
            this.x = x;
            this.y = y;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
        }
    }
}
