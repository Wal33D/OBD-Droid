package com.obddroid.features.fueleconomy.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.Units;

import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.TimeZone;

/** obd-gneu: Fuel Economy follows the Units setting on screen and in its reports; what it stores stays in US units. */
public class FuelUnitsTest {

    private static final FuelUnits METRIC = FuelUnits.of(Units.UnitSystem.METRIC);
    private static final FuelUnits IMPERIAL = FuelUnits.of(Units.UnitSystem.IMPERIAL);

    @Test
    public void economyIsMpgOrLitersPer100Km() {
        assertEquals(30f, IMPERIAL.economy(30f), 0f);
        assertEquals("MPG", IMPERIAL.economyUnit());
        assertEquals(7.84f, METRIC.economy(30f), 0.005f);
        assertEquals("L/100 km", METRIC.economyUnit());
        assertTrue("no readings", Float.isNaN(METRIC.economy(0f)));
        assertTrue(Float.isNaN(METRIC.economy(Float.NaN)));
    }

    @Test
    public void amountsConvertAndComeBack() {
        assertEquals(160.93f, METRIC.distance(100f), 0.01f);
        assertEquals(100f, METRIC.toMiles(METRIC.distance(100f)), 0.001f);
        assertEquals(37.85f, METRIC.volume(10f), 0.01f);
        assertEquals(10f, METRIC.toGallons(METRIC.volume(10f)), 0.001f);
        assertEquals(100f, IMPERIAL.distance(100f), 0f);
        assertEquals(100f, IMPERIAL.toMiles(100f), 0f);
        assertEquals(10f, IMPERIAL.volume(10f), 0f);
        assertEquals(10f, IMPERIAL.toGallons(10f), 0f);
    }

    @Test
    public void csvReportIsInMetricUnitsAndNamesThem() {
        String csv = FuelEconomyReportExporter.csvText(snapshot(), METRIC, "2026-01-02 03:04:05");
        assertRow(csv, "Tank Capacity (L),60.6");
        assertRow(csv, "Instant L/100 km,7.84");
        assertRow(csv, "Average L/100 km,9.41");
        assertRow(csv, "Estimated Range (km),321.87");
        assertRow(csv, "Fuel Flow (L/h),7.57");
        assertRow(csv, "Vehicle Speed (km/h),96.56");
        assertRow(csv, "Recent L/100 km (0-5 min),7.84");
        assertRow(csv, "Long Term L/100 km (0-3 hr),N/A");
        assertFalse(csv.contains("MPG"));
        assertFalse(csv.contains("gal"));
    }

    @Test
    public void csvReportIsInImperialUnitsAndNamesThem() {
        String csv = FuelEconomyReportExporter.csvText(snapshot(), IMPERIAL, "2026-01-02 03:04:05");
        assertRow(csv, "Tank Capacity (gal),16.0");
        assertRow(csv, "Instant MPG,30.00");
        assertRow(csv, "Average MPG,25.00");
        assertRow(csv, "Estimated Range (mi),200.00");
        assertRow(csv, "Fuel Flow (gal/h),2.00");
        assertRow(csv, "Vehicle Speed (mph),60.00");
        assertRow(csv, "Recent MPG (0-5 min),30.00");
    }

    @Test
    public void jsonReportNamesTheUnitInEachKey() throws Exception {
        JSONObject metric = FuelEconomyReportExporter.json(snapshot(), METRIC, new Date());
        assertEquals(60.57, metric.getDouble("tankCapacityLiters"), 0.001);
        assertEquals(7.84, metric.getJSONObject("metrics").getDouble("instantLitersPer100Km"), 0.001);
        assertEquals(321.87, metric.getJSONObject("metrics").getDouble("estimatedRangeKm"), 0.001);
        assertEquals(7.57, metric.getJSONObject("metrics").getDouble("fuelFlowLitersPerHour"), 0.001);
        assertEquals(96.56, metric.getJSONObject("metrics").getDouble("vehicleSpeedKmh"), 0.001);
        assertFalse(metric.getJSONObject("metrics").has("instantMpg"));
        assertFalse("no readings", metric.getJSONObject("historicalAverages").has("longTermLitersPer100Km"));

        JSONObject imperial = FuelEconomyReportExporter.json(snapshot(), IMPERIAL, new Date());
        assertEquals(16.0, imperial.getDouble("tankCapacityGallons"), 0.001);
        assertEquals(30.0, imperial.getJSONObject("metrics").getDouble("instantMpg"), 0.001);
        assertEquals(60.0, imperial.getJSONObject("metrics").getDouble("vehicleSpeedMph"), 0.001);
        assertEquals(30.0, imperial.getJSONObject("historicalAverages").getDouble("recentMpg"), 0.001);
    }

    /** obd-boy9 */
    @Test
    public void aSpeedThatIsNotKnownIsNotSavedAsZero() throws Exception {
        FuelEconomyReportExporter.Snapshot snapshot = snapshot();
        snapshot.vehicleSpeedMph = Float.NaN;
        assertRow(FuelEconomyReportExporter.csvText(snapshot, METRIC, ""), "Vehicle Speed (km/h),N/A");
        assertFalse(FuelEconomyReportExporter.json(snapshot, METRIC, new Date())
                .getJSONObject("metrics").has("vehicleSpeedKmh"));

        snapshot.vehicleSpeedMph = 0f;
        assertRow(FuelEconomyReportExporter.csvText(snapshot, METRIC, ""), "Vehicle Speed (km/h),0.00");
        assertEquals(0.0, FuelEconomyReportExporter.json(snapshot, METRIC, new Date())
                .getJSONObject("metrics").getDouble("vehicleSpeedKmh"), 0.0);
    }

    /** obd-z8di: local time was written with a 'Z', which says UTC. */
    @Test
    public void theJsonTimeIsTheMomentOfTheExport() throws Exception {
        Instant moment = Instant.parse("2026-01-02T22:13:20Z");
        TimeZone zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-5"));
        try {
            JSONObject json = FuelEconomyReportExporter.json(snapshot(), METRIC, Date.from(moment));
            assertEquals(moment, OffsetDateTime.parse(json.getString("generatedAt")).toInstant());
        } finally {
            TimeZone.setDefault(zone);
        }
    }

    private static void assertRow(String csv, String row) {
        assertTrue(row + " in:\n" + csv, ("\n" + csv.replace("\r", "")).contains("\n" + row + "\n"));
    }

    private static FuelEconomyReportExporter.Snapshot snapshot() {
        FuelEconomyReportExporter.Snapshot s = new FuelEconomyReportExporter.Snapshot();
        s.vin = "TESTVN00000000001"; // invented
        s.vehicleName = "Test Car";
        s.statusText = "Vehicle Moving";
        s.statusDetail = "none";
        s.timeToEmpty = "2:30";
        s.instantMpg = 30f;
        s.averageMpg = 25f;
        s.fuelLevelPercent = 50f;
        s.estimatedRangeMiles = 200f;
        s.fuelFlowGalPerHour = 2f;
        s.throttlePercent = 20f;
        s.vehicleSpeedMph = 60f;
        s.tankCapacityGallons = 16f;
        s.recentAvgMpg = 30f;
        s.mediumAvgMpg = 25f;
        s.longTermAvgMpg = Float.NaN;
        return s;
    }
}
