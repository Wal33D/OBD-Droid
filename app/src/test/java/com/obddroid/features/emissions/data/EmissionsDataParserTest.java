package com.obddroid.features.emissions.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

/**
 * How the screen reads the link's decoded readiness ({@link MonitorStatus}) and IUMPR counters.
 * Statuses are built with {@link MonitorStatus#decode} from PID 01 bytes A–D.
 */
public class EmissionsDataParserTest
{
	@Test
	public void linkMonitorNamesMapToScreenKeys()
	{
		assertEquals("MISFIRE", EmissionsDataParser.monitorKeyFor("misfire"));
		assertEquals("FUEL", EmissionsDataParser.monitorKeyFor("fuel system"));
		assertEquals("CCM", EmissionsDataParser.monitorKeyFor("components"));
		assertEquals("CATALYST", EmissionsDataParser.monitorKeyFor("catalyst"));
		assertEquals("EVAP", EmissionsDataParser.monitorKeyFor("EVAP system"));
		assertEquals("O2SENSOR", EmissionsDataParser.monitorKeyFor("O2 sensor"));
		assertEquals("O2HEATER", EmissionsDataParser.monitorKeyFor("O2 sensor heater"));
		assertEquals("EGR", EmissionsDataParser.monitorKeyFor("EGR/VVT system"));
		assertEquals("AIR", EmissionsDataParser.monitorKeyFor("secondary air system"));
		// compression ignition
		assertEquals("CATALYST", EmissionsDataParser.monitorKeyFor("NMHC catalyst"));
		assertEquals("O2SENSOR", EmissionsDataParser.monitorKeyFor("exhaust gas sensor"));
	}

	@Test
	public void monitorsWithoutAScreenEntryAreIgnored()
	{
		assertNull(EmissionsDataParser.monitorKeyFor("heated catalyst"));
		assertNull(EmissionsDataParser.monitorKeyFor("PM filter"));
		assertNull(EmissionsDataParser.monitorKeyFor(null));
	}

	@Test
	public void continuousMonitorKeys()
	{
		assertTrue(EmissionsDataParser.isContinuousMonitor("MISFIRE"));
		assertTrue(EmissionsDataParser.isContinuousMonitor("FUEL"));
		assertTrue(EmissionsDataParser.isContinuousMonitor("CCM"));
		assertFalse(EmissionsDataParser.isContinuousMonitor("CATALYST"));
	}

	@Test
	public void readinessFollowsSupportedAndComplete()
	{
		// B: misfire, fuel, components supported; fuel incomplete.
		// C: catalyst, EVAP, O2 sensor supported; D: EVAP incomplete.
		MonitorStatus status = MonitorStatus.decode(new int[]{0x00, 0x27, 0x25, 0x04}, false);
		Map<String, MonitorData> map = new EmissionsDataManager().getMonitorDataMap();

		EmissionsDataParser.applyReadiness(Collections.singletonList(status), map);

		assertReady(map, "MISFIRE");
		assertNotReady(map, "FUEL");
		assertReady(map, "CCM");
		assertReady(map, "CATALYST");
		assertNotReady(map, "EVAP");
		assertReady(map, "O2SENSOR");
		assertNotEquipped(map, "EGR");
		assertNotEquipped(map, "AIR");
		assertNotEquipped(map, "O2HEATER");
	}

	@Test
	public void incompleteOnAnyEcuMeansNotReady()
	{
		// Engine: catalyst supported and complete. Second ECU: catalyst incomplete, EGR complete.
		MonitorStatus engine = MonitorStatus.decode(new int[]{0x00, 0x00, 0x01, 0x00}, false);
		MonitorStatus other = MonitorStatus.decode(new int[]{0x00, 0x00, 0x81, 0x01}, false);
		Map<String, MonitorData> map = new EmissionsDataManager().getMonitorDataMap();

		EmissionsDataParser.applyReadiness(Arrays.asList(engine, other), map);

		assertNotReady(map, "CATALYST");
		assertReady(map, "EGR");
	}

	@Test
	public void compressionIgnitionMonitors()
	{
		// B bit 3 = compression; C: NMHC catalyst, exhaust gas sensor, EGR; D: EGR incomplete.
		MonitorStatus status = MonitorStatus.decode(new int[]{0x00, 0x0F, 0xA1, 0x80}, false);
		Map<String, MonitorData> map = new EmissionsDataManager().getMonitorDataMap();

		EmissionsDataParser.applyReadiness(Collections.singletonList(status), map);

		assertReady(map, "CATALYST");
		assertReady(map, "O2SENSOR");
		assertNotReady(map, "EGR");
		assertNotEquipped(map, "EVAP");
	}

	@Test
	public void sparkIumprCountersAddBanksAndFillContinuousMonitors()
	{
		Map<String, MonitorData> map = new EmissionsDataManager().getMonitorDataMap();

		assertTrue(EmissionsDataParser.applyIumpr(VehicleInfo.IPT_SPARK, sparkCounters(), map, true));

		assertEquals(100, map.get("MISFIRE").conditions);
		assertEquals(100, map.get("MISFIRE").completions);
		assertEquals(15, map.get("CATALYST").completions);
		assertEquals(100, map.get("CATALYST").conditions);
		assertEquals(20, map.get("O2SENSOR").completions);
		assertEquals(40, map.get("O2SENSOR").conditions);
		assertEquals(3, map.get("EVAP").completions);
		assertEquals(30, map.get("EVAP").conditions);
		assertEquals(0, map.get("EGR").conditions);
		assertFalse(map.get("EGR").isAvailable);
		// readiness known: IUMPR does not decide readiness
		assertFalse(map.get("CATALYST").isReady);
	}

	@Test
	public void withoutReadinessACompletionDoesNotDecideReadiness()
	{
		Map<String, MonitorData> map = new EmissionsDataManager().getMonitorDataMap();
		int[] counters = sparkCounters();
		counters[14] = 0; // EVAP completions

		EmissionsDataParser.applyIumpr(VehicleInfo.IPT_SPARK, counters, map, false);

		for (Map.Entry<String, MonitorData> entry : map.entrySet())
		{
			assertFalse(entry.getKey(), entry.getValue().isReady);
			assertEquals(entry.getKey(), MonitorData.State.UNKNOWN, entry.getValue().getState());
		}
		assertEquals(15, map.get("CATALYST").completions);
	}

	@Test
	public void compressionIumprCounters()
	{
		// OBDCOND, IGNCNTR, NMHC, NOx cat, NOx adsorber, PM, exhaust gas sensor, EGR
		int[] counters = {50, 80, 4, 10, 0, 0, 0, 0, 0, 0, 6, 12, 2, 20};
		Map<String, MonitorData> map = new EmissionsDataManager().getMonitorDataMap();

		EmissionsDataParser.applyIumpr(VehicleInfo.IPT_COMPRESSION, counters, map, true);

		assertEquals(10, map.get("CATALYST").conditions);
		assertEquals(12, map.get("O2SENSOR").conditions);
		assertEquals(2, map.get("EGR").completions);
		assertEquals(20, map.get("EGR").conditions);
		assertEquals(50, map.get("FUEL").conditions);
	}

	@Test
	public void tooFewCountersAreIgnored()
	{
		Map<String, MonitorData> map = new EmissionsDataManager().getMonitorDataMap();
		assertFalse(EmissionsDataParser.applyIumpr(VehicleInfo.IPT_SPARK, new int[]{5}, map, true));
		assertFalse(EmissionsDataParser.applyIumpr(VehicleInfo.IPT_SPARK, null, map, true));
		assertEquals(0, map.get("MISFIRE").conditions);
	}

	/** INFOTYPE 08 counters: OBDCOND 100, two catalyst banks, one O2 bank, EVAP. */
	static int[] sparkCounters()
	{
		return new int[]{
			100, 200,    // OBDCOND, IGNCNTR
			10, 50,      // catalyst bank 1
			5, 50,       // catalyst bank 2
			20, 40,      // O2 sensor bank 1
			0, 0,        // O2 sensor bank 2
			0, 0,        // EGR
			0, 0,        // secondary air
			3, 30,       // EVAP
		};
	}

	static void assertReady(Map<String, MonitorData> map, String key)
	{
		assertTrue(key + " available", map.get(key).isAvailable);
		assertTrue(key + " ready", map.get(key).isReady);
	}

	static void assertNotReady(Map<String, MonitorData> map, String key)
	{
		assertTrue(key + " available", map.get(key).isAvailable);
		assertFalse(key + " ready", map.get(key).isReady);
	}

	static void assertNotEquipped(Map<String, MonitorData> map, String key)
	{
		assertFalse(key + " available", map.get(key).isAvailable);
		assertFalse(key + " ready", map.get(key).isReady);
	}
}
