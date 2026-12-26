package com.obddroid.utils;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shows the map around a GPS position in an ImageView, with a pin on the position (Track Mode, the GPS
 * Telemetry tile). The picture is one tile's worth of map centred on the position, stitched from the
 * up to four tiles it overlaps.
 * <p>
 * The tile source, credit and User-Agent come from {@link MapTileConfig} (review P-9). Callers ask
 * every UI tick (Track Mode: ten times a second), so a tile is downloaded only when the view needs a
 * tile it has not got: tiles are kept in a small memory cache, a view that already shows (or is
 * fetching) a window is left alone, a view has one fetch in flight at a time, and a tile that failed
 * is not asked for again for a while.
 * <p>
 * A picture is never left up as the current position once its successor cannot be drawn: it is taken off
 * when a tile of the new window failed, or when the position leaves the picture while tiles are fetched.
 */
public class MapTileHelper {
    private static final String TAG = "MapTileHelper";
    private static final int DEFAULT_ZOOM = 15; // Street-level zoom
    private static final int CACHE_TILES = 16; // a window needs up to four tiles
    private static final int BLANK_MAP = 0xFFE0E0E0;
    private static final long RETRY_AFTER_FAILURE_MS = 30_000L;
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> cache = new LruCache<>(CACHE_TILES);
    static final Map<String, Long> failedAt = new ConcurrentHashMap<>();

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
        DebugLog.d(TAG, String.format(Locale.ROOT, "loadMapTile called with lat=%f, lon=%f, zoom=%d", latitude, longitude, zoom));

        if (imageView == null || !MapTileConfig.isAvailable()) {
            return; // no tile source in this build: never ask tile.openstreetmap.org
        }

        // The map square centred on the position, stitched from up to four tiles, so the marker at
        // its centre is on the position itself (and stays in view when the ImageView crops the square).
        MapTileWindow window = MapTileWindow.centredOn(latitude, longitude, zoom);
        ViewState state = stateOf(imageView);
        if (window.equals(state.wanted)) {
            return; // the view already shows this window, or is fetching its tiles
        }
        state.wanted = window;
        show(imageView, state);
    }

    /**
     * Takes the map off the view: there is no position to show now, or no map of it. A fetch in flight for
     * the view then draws nothing. Main thread.
     */
    public static void clearMap(ImageView imageView) {
        if (imageView == null) {
            return;
        }
        ViewState state = stateOf(imageView);
        state.wanted = null;
        takePictureOff(imageView, state);
    }

    private static void takePictureOff(ImageView imageView, ViewState state) {
        state.shown = null;
        if (imageView.getDrawable() != null) {
            imageView.setImageDrawable(null);
        }
    }

    static ViewState stateOf(ImageView imageView) {
        Object tag = imageView.getTag(R.id.map_tile_state);
        if (tag instanceof ViewState) {
            return (ViewState) tag;
        }
        ViewState state = new ViewState();
        imageView.setTag(R.id.map_tile_state, state);
        return state;
    }

    /**
     * Draws the window the view wants if every tile it needs is cached; otherwise fetches the missing
     * tiles (one fetch per view at a time) and comes back here when they are in. Main thread.
     */
    static void show(ImageView imageView, ViewState state) {
        MapTileWindow window = state.wanted;
        if (window == null) {
            return;
        }
        List<MapTileWindow.Tile> tiles = window.tiles();
        List<Bitmap> bitmaps = new ArrayList<>(tiles.size());
        List<String> missing = new ArrayList<>();
        for (MapTileWindow.Tile tile : tiles) {
            String url = MapTileConfig.tileUrl(window.zoom, tile.x, tile.y);
            Bitmap bitmap = cache.get(url);
            if (bitmap == null) {
                if (failedRecently(url)) {
                    clearMap(imageView); // retry once RETRY_AFTER_FAILURE_MS has passed
                    return;
                }
                missing.add(url);
            }
            bitmaps.add(bitmap);
        }
        if (missing.isEmpty()) {
            imageView.setImageBitmap(compose(tiles, bitmaps));
            state.shown = window;
            return;
        }
        if (state.shown != null && !state.shown.containsCentreOf(window)) {
            takePictureOff(imageView, state); // a slow fetch can take many seconds to fail
        }
        if (state.fetching) {
            return; // the fetch in flight calls show() again when it is done
        }
        state.fetching = true;
        executor.execute(() -> {
            for (String url : missing) {
                if (cache.get(url) == null && !failedRecently(url)) {
                    download(url);
                }
            }
            mainHandler.post(() -> {
                state.fetching = false;
                show(imageView, state); // the view may want another window by now: show that one
            });
        });
    }

    private static boolean failedRecently(String tileUrl) {
        Long failed = failedAt.get(tileUrl);
        return failed != null && System.currentTimeMillis() - failed < RETRY_AFTER_FAILURE_MS;
    }

    /** Stitches the window from its tiles (in {@link MapTileWindow#tiles()} order) and pins the position at its centre. */
    private static Bitmap compose(List<MapTileWindow.Tile> tiles, List<Bitmap> bitmaps) {
        int size = MapTileWindow.SIZE;
        Bitmap result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.drawColor(BLANK_MAP); // beyond the top or bottom of the world there are no tiles
        Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        for (int i = 0; i < tiles.size(); i++) {
            MapTileWindow.Tile tile = tiles.get(i);
            // Scaled to SIZE so a provider's high-resolution (512px) tiles fit the same grid.
            canvas.drawBitmap(bitmaps.get(i), null,
                    new RectF(tile.offsetX, tile.offsetY, tile.offsetX + size, tile.offsetY + size), tilePaint);
        }
        drawLocationMarker(canvas, size / 2f, size / 2f);
        return result;
    }

    /** Downloads one tile into the cache; on failure notes the time instead. Executor thread. */
    private static void download(String tileUrl) {
        DebugLog.d(TAG, "Downloading map tile");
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
                return;
            }
            Bitmap tileBitmap;
            try (InputStream input = connection.getInputStream()) {
                tileBitmap = BitmapFactory.decodeStream(input);
            }
            if (tileBitmap == null) {
                Log.e(TAG, "Failed to decode map tile");
                failedAt.put(tileUrl, System.currentTimeMillis());
                return;
            }
            cache.put(tileUrl, tileBitmap);
            failedAt.remove(tileUrl);
        } catch (Exception e) {
            // The URL can carry a provider key: log the failure, not the URL.
            Log.e(TAG, "Failed to load map tile: " + e.getClass().getSimpleName());
            failedAt.put(tileUrl, System.currentTimeMillis());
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

    /** A red location pin with a white rim and centre dot. */
    private static void drawLocationMarker(Canvas canvas, float x, float y) {
        Paint paint = new Paint();
        paint.setAntiAlias(true);
        paint.setStyle(Paint.Style.FILL);

        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, 12, paint);
        paint.setColor(Color.RED);
        canvas.drawCircle(x, y, 10, paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, 4, paint);
    }

    /** What an ImageView wants from this helper; kept in its {@code R.id.map_tile_state} tag. Main thread. */
    static final class ViewState {
        MapTileWindow wanted;
        /** The window of the picture in the view; null without one. */
        MapTileWindow shown;
        boolean fetching;
    }
}
