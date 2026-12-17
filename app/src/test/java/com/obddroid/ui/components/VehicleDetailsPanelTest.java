package com.obddroid.ui.components;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.decode.VehicleInfoDecoder;
import com.obddroid.link.elm.EcuMessage;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class VehicleDetailsPanelTest {

    private static List<VehicleInfo> answer(int infoType, int... payload) {
        return VehicleInfoDecoder.decode(infoType,
                Collections.singletonList(EcuMessage.of(0x7E8, payload)), true);
    }

    @Test
    public void inUsePerformanceCountersGiveMonitoringConditionsAndIgnitions() {
        List<VehicleInfo> mode9 = answer(VehicleInfo.IPT_SPARK,
                0x49, 0x08, 0x03, 0x00, 0x10, 0x01, 0x2C, 0x00, 0x05);

        List<String[]> counters = VehicleDetailsPanel.systemCounters(mode9);

        assertEquals(2, counters.size());
        assertArrayEquals(new String[]{"OBD Monitoring Conditions Encountered", "16"}, counters.get(0));
        assertArrayEquals(new String[]{"Ignition Counter", "300"}, counters.get(1));
    }

    @Test
    public void otherInfoTypesGiveNoCounters() {
        List<VehicleInfo> mode9 = new ArrayList<>(answer(VehicleInfo.VIN,
                0x49, 0x02, 0x01, '1', 'H', 'G', 'B', 'H', '4', '1', 'J', 'X', 'M', 'N', '1', '0', '9', '1', '8', '6'));

        assertTrue(VehicleDetailsPanel.systemCounters(mode9).isEmpty());
        assertTrue(VehicleDetailsPanel.systemCounters(null).isEmpty());
    }
}
