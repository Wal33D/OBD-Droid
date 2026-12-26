package com.obddroid.features.fueleconomy.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.value.ValueStore;

import org.junit.Before;
import org.junit.Test;

/** The fuel economy screen's live values come from the value store (obd-7ba.5). */
public class FuelObdReaderTest {

    private ValueStore store;
    private FuelObdReader reader;

    @Before
    public void setUp() {
        store = new ValueStore(PidTable.standard(), new VirtualClock(0));
        reader = new FuelObdReader(store);
    }

    private void put(int pid, double value) {
        store.put(DecodedValue.computed(0x01, pid, "value", "PID " + pid, "", 0, value, null));
    }

    @Test
    public void fallbacksWithoutData() {
        assertTrue(Float.isNaN(reader.speedMph()));
        assertEquals(-1L, reader.speedAtMillis());
        assertTrue(Float.isNaN(reader.rpm()));
        assertEquals(20f, reader.engineLoad(), 0f);
        assertTrue(Float.isNaN(reader.throttle()));
        assertEquals(101.3f, reader.manifoldPressureKpa(), 0f);
        assertEquals(25f, reader.intakeAirTempC(), 0f);
        assertFalse(reader.hasMapAndIat());
        assertNull(reader.fuelLevelPercent());
    }

    @Test
    public void readsStoredValues() {
        put(0x0D, 100);
        put(0x0C, 2500);
        put(0x04, 35);
        put(0x11, 12);
        put(0x0B, 60);
        put(0x0F, 30);
        put(0x2F, 75);
        assertEquals(62.1371f, reader.speedMph(), 0.001f);
        assertEquals(2500f, reader.rpm(), 0f);
        assertEquals(35f, reader.engineLoad(), 0f);
        assertEquals(12f, reader.throttle(), 0f);
        assertEquals(60f, reader.manifoldPressureKpa(), 0f);
        assertEquals(30f, reader.intakeAirTempC(), 0f);
        assertTrue(reader.hasMapAndIat());
        assertEquals(75f, reader.fuelLevelPercent(), 0f);
    }

    /** obd-boy9 */
    @Test
    public void aRealZeroIsAReading() {
        put(0x0D, 0);
        put(0x11, 0);
        assertEquals(0f, reader.speedMph(), 0f);
        assertEquals(0f, reader.throttle(), 0f);
    }

    /** obd-427w: the last reading of a PID that stopped answering is not live. */
    @Test
    public void aPidThatStoppedAnsweringHasNoReading() {
        for (int pid : FuelObdReader.PIDS) {
            put(pid, 50);
            store.markUnavailable(0x01, pid);
        }
        assertTrue(Float.isNaN(reader.speedMph()));
        assertEquals(-1L, reader.speedAtMillis());
        assertTrue(Float.isNaN(reader.rpm()));
        assertTrue(Float.isNaN(reader.throttle()));
        assertFalse(reader.hasMapAndIat());
        assertNull(reader.fuelLevelPercent());

        for (int pid : FuelObdReader.PIDS) {
            put(pid, 60);
        }
        assertEquals(37.2823f, reader.speedMph(), 0.001f);
        assertEquals(0L, reader.speedAtMillis());
        assertEquals(60f, reader.rpm(), 0f);
        assertEquals(60f, reader.throttle(), 0f);
        assertTrue(reader.hasMapAndIat());
        assertEquals(60f, reader.fuelLevelPercent(), 0f);
    }

    @Test
    public void outOfRangeMapAndIatFallBack() {
        put(0x0B, 5);
        put(0x0F, 200);
        assertEquals(101.3f, reader.manifoldPressureKpa(), 0f);
        assertEquals(25f, reader.intakeAirTempC(), 0f);
    }

    /**
     * obd-4c4: the screen asks the link for {@link FuelObdReader#PIDS}. With a value for each of
     * them and nothing else, no reading is a fallback.
     */
    @Test
    public void thePidsTheScreenAsksForAreAllItReads() {
        assertEquals(7, FuelObdReader.PIDS.size());
        for (int pid : FuelObdReader.PIDS) {
            put(pid, 50);
        }
        assertEquals(31.0686f, reader.speedMph(), 0.001f);
        assertEquals(50f, reader.rpm(), 0f);
        assertEquals(50f, reader.engineLoad(), 0f);
        assertEquals(50f, reader.throttle(), 0f);
        assertEquals(50f, reader.manifoldPressureKpa(), 0f);
        assertEquals(50f, reader.intakeAirTempC(), 0f);
        assertTrue(reader.hasMapAndIat());
        assertEquals(50f, reader.fuelLevelPercent(), 0f);
    }
}
