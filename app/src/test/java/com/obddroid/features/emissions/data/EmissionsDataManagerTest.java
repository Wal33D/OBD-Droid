package com.obddroid.features.emissions.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** The manager combines PID 01 readiness and IUMPR counters; PID 01 decides readiness. */
public class EmissionsDataManagerTest
{
	@Test
	public void readinessOverridesIumprAvailability()
	{
		EmissionsDataManager manager = new EmissionsDataManager();
		manager.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());
		// IUMPR alone: catalyst has completions, but its readiness is unknown
		assertFalse(manager.getMonitor("CATALYST").isReady);
		assertEquals(MonitorData.State.UNKNOWN, manager.getMonitor("CATALYST").getState());

		// PID 01: catalyst supported but incomplete, EVAP not supported
		manager.setReadiness(Collections.singletonList(
			MonitorStatus.decode(new int[]{0x00, 0x07, 0x01, 0x01}, false)));

		MonitorData catalyst = manager.getMonitor("CATALYST");
		assertTrue(catalyst.isAvailable);
		assertFalse(catalyst.isReady);
		assertEquals(15, catalyst.completions);
		assertEquals(100, catalyst.conditions);
		assertFalse(manager.getMonitor("EVAP").isAvailable);
		assertTrue(manager.getMonitor("MISFIRE").isReady);
		assertTrue(manager.hasReadiness());
		assertTrue(manager.hasIumpr());
	}

	@Test
	public void milAndDtcCountComeFromEveryEcu()
	{
		EmissionsDataManager manager = new EmissionsDataManager();
		manager.setReadiness(Arrays.asList(
			MonitorStatus.decode(new int[]{0x82, 0x00, 0x00, 0x00}, false),
			MonitorStatus.decode(new int[]{0x01, 0x00, 0x00, 0x00}, false)));

		assertTrue(manager.isMilOn());
		assertEquals(3, manager.getDtcCount());
		assertFalse(manager.isCompressionIgnition());
	}

	@Test
	public void resetForgetsEverything()
	{
		EmissionsDataManager manager = new EmissionsDataManager();
		manager.setIumprCounters(VehicleInfo.IPT_SPARK, EmissionsDataParserTest.sparkCounters());
		manager.setReadiness(Collections.singletonList(
			MonitorStatus.decode(new int[]{0x00, 0x07, 0x00, 0x00}, false)));
		assertTrue(manager.hasData());

		manager.reset();

		assertFalse(manager.hasData());
		assertFalse(manager.hasReadiness());
		assertFalse(manager.hasIumpr());
	}

	@Test
	public void summaryCountsAvailableMonitors()
	{
		EmissionsDataManager manager = new EmissionsDataManager();
		// misfire, fuel, components supported, fuel incomplete; catalyst supported, complete
		manager.setReadiness(Collections.singletonList(
			MonitorStatus.decode(new int[]{0x00, 0x27, 0x01, 0x00}, false)));

		EmissionsDataManager.Summary summary = manager.getSummary();
		assertEquals(4, summary.availableCount);
		assertEquals(3, summary.readyCount);
		assertEquals(1, summary.notReadyCount);
	}
}
