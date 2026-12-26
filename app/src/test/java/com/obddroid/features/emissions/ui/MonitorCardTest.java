package com.obddroid.features.emissions.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.R;
import com.obddroid.features.emissions.data.EmissionsDataManager;
import com.obddroid.features.emissions.data.MonitorData;
import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import org.junit.Test;

import java.io.File;
import java.util.Collections;

import javax.xml.parsers.DocumentBuilderFactory;

/** PID 01 decides the state on a monitor's card; the counters only add the performance line. */
public class MonitorCardTest {

    private static final String DRIVE = "drive cycle";

    /** Catalyst, EVAP and oxygen sensor heater supported; only EVAP is incomplete. */
    private static final int[] EVAP_INCOMPLETE = {0x00, 0x07, 0x45, 0x04};

    /** Invented counters: OBDCOND, IGNCNTR, catalyst bank 1; every other pair is 0. */
    private static int[] counters(int completions, int conditions) {
        int[] counters = new int[16];
        counters[0] = 900;
        counters[1] = 1200;
        counters[2] = completions;
        counters[3] = conditions;
        return counters;
    }

    private static EmissionsDataManager car(int[] pid01, int[] counters) {
        EmissionsDataManager data = new EmissionsDataManager();
        if (pid01 != null) {
            data.setReadiness(Collections.singletonList(MonitorStatus.decode(pid01, false)));
        }
        if (counters != null) {
            data.setIumprCounters(VehicleInfo.IPT_SPARK, counters);
        }
        return data;
    }

    private static MonitorData monitor(EmissionsDataManager data, String key) {
        return data.getMonitorDataMap().get(key);
    }

    @Test
    public void completeMonitorWithoutCountsIsReady() {
        MonitorData heater = monitor(car(EVAP_INCOMPLETE, counters(300, 600)), "O2HEATER");

        assertEquals(0, heater.conditions);
        assertEquals(R.string.emissions_monitor_card_ready, MonitorCard.statusText(heater));
        assertEquals(MonitorCard.COLOR_READY, MonitorCard.statusColor(heater));
        assertNull(MonitorCard.performanceLine(heater, DRIVE));
        assertFalse(MonitorCard.hasBar(heater));
    }

    @Test
    public void incompleteMonitorWithoutCountsIsNotReady() {
        MonitorData evap = monitor(car(EVAP_INCOMPLETE, counters(300, 600)), "EVAP");

        assertEquals(0, evap.conditions);
        assertEquals(R.string.emissions_not_ready, MonitorCard.statusText(evap));
        assertEquals(DRIVE, MonitorCard.performanceLine(evap, DRIVE));
        assertFalse(MonitorCard.hasBar(evap));
    }

    @Test
    public void countersDoNotChangeTheState() {
        EmissionsDataManager without = car(EVAP_INCOMPLETE, null);
        EmissionsDataManager with = car(EVAP_INCOMPLETE, counters(300, 600));
        for (String key : new String[]{"CATALYST", "EVAP", "O2HEATER"}) {
            assertEquals(key, MonitorCard.statusText(monitor(without, key)),
                MonitorCard.statusText(monitor(with, key)));
        }
    }

    @Test
    public void countsFillThePerformanceLine() {
        MonitorData ready = monitor(car(EVAP_INCOMPLETE, counters(300, 600)), "CATALYST");
        assertEquals("50% (300 / 600)\n🟢 Excellent", MonitorCard.performanceLine(ready, DRIVE));
        assertTrue(MonitorCard.hasBar(ready));
        assertEquals(0.5f, MonitorCard.barWeight(ready), 0.001f);

        int[] catalystIncomplete = {0x00, 0x07, 0x01, 0x01};
        MonitorData notReady = monitor(car(catalystIncomplete, counters(600, 600)), "CATALYST");
        assertEquals("100% • 600 completions / 600 conditions (needs more driving)",
            MonitorCard.performanceLine(notReady, DRIVE));
        assertEquals(0.8f, MonitorCard.barWeight(notReady), 0.001f);
    }

    /** The filled part's share of the bar is its weight only when the two weights add up to 1. */
    @Test
    public void barIsAsLongAsThePercentage() {
        int[] catalystIncomplete = {0x00, 0x07, 0x01, 0x01};
        int[][] counts = {{0, 600}, {60, 600}, {300, 600}, {600, 600}, {900, 600}};
        float[] ready = {0f, 0.1f, 0.5f, 1f, 1f};
        float[] notReady = {0f, 0.1f, 0.5f, 0.8f, 0.8f};
        for (int i = 0; i < counts.length; i++) {
            int[] counters = counters(counts[i][0], counts[i][1]);
            assertBar(ready[i], monitor(car(EVAP_INCOMPLETE, counters), "CATALYST"));
            assertBar(notReady[i], monitor(car(catalystIncomplete, counters), "CATALYST"));
        }
    }

    private static void assertBar(float share, MonitorData monitor) {
        String counts = monitor.completions + " / " + monitor.conditions;
        float filled = MonitorCard.barWeight(monitor);
        float empty = MonitorCard.emptyBarWeight(monitor);
        assertTrue(counts, MonitorCard.hasBar(monitor));
        assertEquals(counts, share, filled, 0.001f);
        assertEquals(counts, 1f, filled + empty, 0.001f);
    }

    @Test
    public void countsAloneSayNothingAboutReadiness() {
        MonitorData catalyst = monitor(car(null, counters(300, 600)), "CATALYST");
        assertEquals(R.string.emissions_readiness_unknown, MonitorCard.statusText(catalyst));
        assertEquals("50% (300 / 600)", MonitorCard.performanceLine(catalyst, DRIVE));
        assertFalse(MonitorCard.hasBar(catalyst));
    }

    @Test
    public void onlyReadyIsGreen() {
        EmissionsDataManager data = car(EVAP_INCOMPLETE, counters(300, 600));
        MonitorData notEquipped = monitor(data, "AIR");
        assertEquals(R.string.emissions_not_equipped, MonitorCard.statusText(notEquipped));
        assertNull(MonitorCard.performanceLine(notEquipped, DRIVE));

        assertEquals(MonitorCard.COLOR_READY, MonitorCard.statusColor(monitor(data, "CATALYST")));
        assertEquals(MonitorCard.COLOR_NOT_READY, MonitorCard.statusColor(monitor(data, "EVAP")));
        assertEquals(MonitorCard.COLOR_UNKNOWN, MonitorCard.statusColor(notEquipped));
        assertEquals(MonitorCard.COLOR_UNKNOWN,
            MonitorCard.statusColor(monitor(car(null, counters(300, 600)), "CATALYST")));
        assertNotEquals(MonitorCard.COLOR_READY, MonitorCard.COLOR_NOT_READY);
        assertNotEquals(MonitorCard.COLOR_READY, MonitorCard.COLOR_UNKNOWN);
    }

    /** The card has its own background, the same in every theme. */
    @Test
    public void statusColorsAreReadableOnTheCard() throws Exception {
        String background = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(new File("src/main/res/layout/emissions_monitor_card.xml"))
            .getDocumentElement().getAttribute("app:cardBackgroundColor");
        assertNotNull(background);
        assertTrue(background, background.matches("#[0-9A-Fa-f]{6}"));
        int card = Integer.parseInt(background.substring(1), 16);

        for (int color : new int[]{MonitorCard.COLOR_READY, MonitorCard.COLOR_NOT_READY,
                MonitorCard.COLOR_UNKNOWN}) {
            double contrast = (luminance(color) + 0.05) / (luminance(card) + 0.05);
            assertTrue(Integer.toHexString(color) + " " + contrast, contrast >= 4.5);
        }
    }

    /** WCAG relative luminance. */
    private static double luminance(int color) {
        return 0.2126 * linear(color >> 16) + 0.7152 * linear(color >> 8) + 0.0722 * linear(color);
    }

    private static double linear(int channel) {
        double value = (channel & 0xFF) / 255.0;
        return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
