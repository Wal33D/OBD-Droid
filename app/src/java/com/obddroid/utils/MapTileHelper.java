package com.obddroid.utils;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import com.obddroid.R;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Loads one map tile around a GPS position into an ImageView (Track Mode, the GPS Telemetry tile).
 * <p>
 * The tile source, credit and User-Agent come from {@link MapTileConfig} (review P-9). Callers ask
 * every UI tick (Track Mode: ten times a second), so a tile is downloaded only when the view needs a
 * tile it has not got: tiles are kept in a small memory cache, a view that already shows (or is
 * fetching) a tile is left alone, and a tile that failed is not asked for again for a while.
 */
public class MapTileHelper {
    private static final String TAG = "MapTileHelper";
    private static final int DEFAULT_ZOOM = 15; // Street-level zoom
    private static final int CACHE_TILES = 12;
    private static final long RETRY_AFTER_FAILURE_MS = 30_000L;
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> cache = new LruCache<>(CACHE_TILES);
    private static final Map<String, Long> failedAt = new ConcurrentHashMap<>();

    /**
     * Load map tile centered on GPS coordinates
     * @param latitude GPS latitude
     * @param longitude GPS longitude
     * @param imageView ImageView to display the map
     */
    public static void loadMapTile(double latitude, double longitude, ImageView imageView) {
        loadMapTile(latitude, longitude, DEFAULT_ZOOM, imageView);
    }

    /**
     * Load map tile with custom zoom level
     * @param latitude GPS latitude
     * @param longitude GPS longitude
     * @param zoom Zoom level (0-19, higher = more zoomed in)
     * @param imageView ImageView to display the map
     */
    public static void loadMapTile(double latitude, double longitude, int zoom, ImageView imageView) {
        DebugLog.d(TAG, String.format("loadMapTile called with lat=%f, lon=%f, zoom=%d", latitude, longitude, zoom));

        if (imageView == null || !MapTileConfig.isAvailable()) {
            return; // no tile source in this build: never ask tile.openstreetmap.org
        }

        // Convert lat/lon to tile coordinates
        int tileX = (int) Math.floor((longitude + 180.0) / 360.0 * Math.pow(2.0, zoom));
        int tileY = (int) Math.floor((1.0 - Math.log(Math.tan(Math.toRadians(latitude)) + 1.0 / Math.cos(Math.toRadians(latitude))) / Math.PI) / 2.0 * Math.pow(2.0, zoom));
        String tileUrl = MapTileConfig.tileUrl(zoom, tileX, tileY);

        // The view already shows this tile, or is fetching it: nothing to do.
        if (tileUrl.equals(imageView.getTag(R.id.map_tile_url))) {
            return;
        }
        Bitmap cached = cache.get(tileUrl);
        if (cached != null) {
            imageView.setTag(R.id.map_tile_url, tileUrl);
            imageView.setImageBitmap(cached);
            return;
        }
        Long failed = failedAt.get(tileUrl);
        if (failed != null && System.currentTimeMillis() - failed < RETRY_AFTER_FAILURE_MS) {
            return;
        }
        imageView.setTag(R.id.map_tile_url, tileUrl);

        executor.execute(() -> {
            Bitmap marked = cache.get(tileUrl);
            if (marked == null) {
                marked = download(tileUrl, tileX, tileY);
            }
            Bitmap result = marked;
            mainHandler.post(() -> {
                // The view may have moved on to another tile (or been recycled) meanwhile.
                if (!tileUrl.equals(imageView.getTag(R.id.map_tile_url))) {
                    return;
                }
                if (result != null) {
                    imageView.setImageBitmap(result);
                    DebugLog.d(TAG, "Map tile set to ImageView successfully");
                } else {
                    imageView.setTag(R.id.map_tile_url, null); // retry once RETRY_AFTER_FAILURE_MS has passed
                }
            });
        });
    }

    /** Downloads one tile and marks its centre, caching the result; null on failure. Executor thread. */
    private static Bitmap download(String tileUrl, int tileX, int tileY) {
        DebugLog.d(TAG, String.format("Downloading map tile X=%d, Y=%d", tileX, tileY));
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(tileUrl).openConnection();
            connection.setRequestProperty("User-Agent", MapTileConfig.userAgent());
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.connect();

            int responseCode = connection.getResponseCode();
            if (responseCode != 200) {
                Log.e(TAG, "Map tile request failed with HTTP " + responseCode);
                failedAt.put(tileUrl, System.currentTimeMillis());
                return null;
            }
            Bitmap tileBitmap;
            try (InputStream input = connection.getInputStream()) {
                tileBitmap = BitmapFactory.decodeStream(input);
            }
            if (tileBitmap == null) {
                Log.e(TAG, "Failed to decode map tile");
                failedAt.put(tileUrl, System.currentTimeMillis());
                return null;
            }
            // Add location marker to the center
            Bitmap marked = addLocationMarker(tileBitmap);
            cache.put(tileUrl, marked);
            failedAt.remove(tileUrl);
            return marked;
        } catch (Exception e) {
            // The URL can carry a provider key: log the failure, not the URL.
            Log.e(TAG, "Failed to load map tile: " + e.getClass().getSimpleName());
            failedAt.put(tileUrl, System.currentTimeMillis());
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Shows the map credit in {@code attributionView}, or hides the map and its credit when this build
     * has no tile source. The credit opens the OpenStreetMap copyright page.
     */
    public static void bindAttribution(ImageView mapView, android.widget.TextView attributionView) {
        boolean available = MapTileConfig.isAvailable();
        if (mapView != null) {
            mapView.setVisibility(available ? View.VISIBLE : View.GONE);
        }
        if (attributionView == null) {
            return;
        }
        if (!available) {
            attributionView.setVisibility(View.GONE);
            return;
        }
        attributionView.setVisibility(View.VISIBLE);
        attributionView.setText(MapTileConfig.attribution());
        attributionView.setOnClickListener(v -> {
            try {
                v.getContext().startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(MapTileConfig.OSM_COPYRIGHT_URL)));
            } catch (android.content.ActivityNotFoundException e) {
                Log.w(TAG, "No browser to open the OpenStreetMap copyright page");
            }
        });
    }

    /**
     * Add a red location marker pin to the center of the tile
     */
    private static Bitmap addLocationMarker(Bitmap original) {
        Bitmap result = original.copy(original.getConfig(), true);
        Canvas canvas = new Canvas(result);

        int centerX = result.getWidth() / 2;
        int centerY = result.getHeight() / 2;

        // Draw red circle marker
        Paint paint = new Paint();
        paint.setAntiAlias(true);

        // Outer circle (white border)
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(centerX, centerY, 12, paint);

        // Inner circle (red)
        paint.setColor(Color.RED);
        canvas.drawCircle(centerX, centerY, 10, paint);

        // Center dot (white)
        paint.setColor(Color.WHITE);
        canvas.drawCircle(centerX, centerY, 4, paint);

        return result;
    }
}
