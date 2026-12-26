package com.obddroid.features.recalls.data;

import static org.junit.Assert.assertEquals;

import com.obddroid.features.recalls.model.RecallSearchResult;

import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Date;
import java.util.TimeZone;

public class RecallExporterTest {

    /** obd-z8di: local time was written with a 'Z', which says UTC. */
    @Test
    public void theJsonTimeIsTheMomentOfTheExport() throws Exception {
        Instant moment = Instant.parse("2026-01-02T22:13:20Z");
        TimeZone zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-5"));
        try {
            JSONObject json = RecallExporter.json(
                new RecallSearchResult("TESTVN00000000001", null, Collections.emptyList()), Date.from(moment));
            assertEquals(moment, OffsetDateTime.parse(json.getString("generatedAt")).toInstant());
            assertEquals("TESTVN00000000001", json.getString("vin")); // invented
        } finally {
            TimeZone.setDefault(zone);
        }
    }
}
