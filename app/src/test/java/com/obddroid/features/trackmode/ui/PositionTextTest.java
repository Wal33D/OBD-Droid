package com.obddroid.features.trackmode.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.location.Location;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** obd-7oyi: the map card of Track Mode shows a position only while there is one. Invented position. */
public class PositionTextTest {

    /** android.jar's Location is a stub in unit tests: this one has a position. */
    private static final class Fix extends Location {
        Fix() {
            super("test");
        }

        @Override
        public double getLatitude() {
            return 1.5;
        }

        @Override
        public double getLongitude() {
            return -2.25;
        }
    }

    @Test
    public void aFixIsWrittenAsLatitudeAndLongitude() {
        assertEquals("Lat: 1.500000, Lon: -2.250000", TrackText.position(new Fix()));
    }

    @Test
    public void noPositionNowIsTwoDashes() {
        assertEquals("--", TrackText.position(null));
    }

    /** What the card says before the first update. */
    @Test
    public void theLayoutClaimsNoPositionEither() throws Exception {
        File layout = new File("src/main/res/layout/activity_track_mode.xml");
        if (!layout.exists()) {
            layout = new File("app/src/main/res/layout/activity_track_mode.xml");
        }
        String xml = new String(Files.readAllBytes(layout.toPath()), StandardCharsets.UTF_8);
        int id = xml.indexOf("@+id/tv_track_position\"");
        assertNotEquals("tv_track_position missing", -1, id);
        String view = xml.substring(id, xml.indexOf("/>", id));
        assertTrue(view, view.contains("android:text=\"@string/value_placeholder\""));
    }
}
