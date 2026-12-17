package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.BuildConfig;

import org.junit.Test;

public class MapTileConfigTest {

    private static final String TEMPLATE = "https://tiles.example/styles/base/{z}/{x}/{y}.png?key=abc";

    @Test
    public void blankOrMissingTemplateMeansNoTiles() {
        assertEquals("", MapTileConfig.normaliseTemplate(null));
        assertEquals("", MapTileConfig.normaliseTemplate(""));
        assertEquals("", MapTileConfig.normaliseTemplate("   "));
        assertEquals("", MapTileConfig.tileUrlFor("", 15, 1, 2));
    }

    @Test
    public void cleartextOrIncompleteTemplateMeansNoTiles() {
        assertEquals("", MapTileConfig.normaliseTemplate("http://tiles.example/{z}/{x}/{y}.png"));
        assertEquals("", MapTileConfig.normaliseTemplate("https://tiles.example/{z}/{x}.png"));
        assertEquals("", MapTileConfig.normaliseTemplate("https:///{z}/{x}/{y}.png"));
    }

    @Test
    public void osmfTileServersAreNeverUsed() {
        // The OSMF tile usage policy does not allow distributed apps (review P-9).
        assertEquals("", MapTileConfig.normaliseTemplate("https://tile.openstreetmap.org/{z}/{x}/{y}.png"));
        assertEquals("", MapTileConfig.normaliseTemplate("https://a.tile.openstreetmap.org/{z}/{x}/{y}.png"));
        assertEquals("", MapTileConfig.normaliseTemplate("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"));
        assertEquals("", MapTileConfig.normaliseTemplate("HTTPS://Tile.OpenStreetMap.org:443/{z}/{x}/{y}.png"));
        assertTrue(MapTileConfig.isOsmfTileHost("tile.openstreetmap.org"));
        assertFalse(MapTileConfig.isOsmfTileHost("tile.openstreetmap.org.example"));
        assertFalse(MapTileConfig.isOsmfTileHost("tiles.example"));
    }

    @Test
    public void templateFillsInTheTile() {
        assertEquals("https://tiles.example/styles/base/16/34567/23456.png?key=abc",
                MapTileConfig.tileUrlFor("  " + TEMPLATE + " ", 16, 34567, 23456));
    }

    @Test
    public void hostIsReadFromTheTemplate() {
        assertEquals("tiles.example", MapTileConfig.hostOf(TEMPLATE));
        assertEquals("tiles.example", MapTileConfig.hostOf("https://tiles.example:8443/{z}/{x}/{y}"));
        assertEquals("tiles.example", MapTileConfig.hostOf("https://tiles.example?x={x}"));
    }

    @Test
    public void openStreetMapCreditIsAlwaysShown() {
        assertEquals("© OpenStreetMap contributors", MapTileConfig.attributionFor(null));
        assertEquals("© OpenStreetMap contributors", MapTileConfig.attributionFor("  "));
        assertEquals("© Tiles Inc © OpenStreetMap contributors", MapTileConfig.attributionFor("© Tiles Inc"));
        assertEquals("© Tiles Inc © OpenStreetMap contributors",
                MapTileConfig.attributionFor("© Tiles Inc © OpenStreetMap contributors"));
        assertTrue(MapTileConfig.attribution().contains(MapTileConfig.OSM_ATTRIBUTION));
    }

    @Test
    public void userAgentCarriesTheRealVersion() {
        assertTrue(MapTileConfig.userAgentFor("1.2.3").startsWith("OBD-Droid/1.2.3 "));
        assertTrue(MapTileConfig.userAgentFor(null).startsWith("OBD-Droid/unknown "));
        assertTrue(MapTileConfig.userAgent().startsWith("OBD-Droid/" + BuildConfig.VERSION_NAME + " "));
        assertFalse(MapTileConfig.userAgent().contains("OBD-Droid/1.0 "));
    }

    @Test
    public void buildWithoutATileSourceRequestsNoTiles() {
        assertEquals(!MapTileConfig.normaliseTemplate(BuildConfig.MAP_TILE_URL).isEmpty(),
                MapTileConfig.isAvailable());
        if (BuildConfig.MAP_TILE_URL.isEmpty()) {
            assertFalse(MapTileConfig.isAvailable());
            assertEquals("", MapTileConfig.tileUrl(15, 1, 2));
        }
    }
}
