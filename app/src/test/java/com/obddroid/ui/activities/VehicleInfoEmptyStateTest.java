package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;

import com.obddroid.R;
import com.obddroid.services.VehicleManager;
import com.obddroid.services.VehicleManagerOnlineDecodingTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** obd-78m3: a connected car without details is not told to connect when the switch is the reason. */
public class VehicleInfoEmptyStateTest {

    private static final String CAR = "TESTTESTTESTTESTA"; // made up, not a real vehicle

    private final VehicleManager vm = VehicleManager.getInstance();

    @Before
    @After
    public void forgetTheVehicle() {
        vm.clearVehicle();
    }

    @Test
    public void namesTheSwitchOnlyWhileItIsOffAndTheReason() {
        assertEquals(R.string.vehicle_info_connect_to_a_vehicle_to_view, VehicleInfoActivity.emptyStateHint(vm, false));

        VehicleManagerOnlineDecodingTest.failWithTheSwitchOff(vm, CAR);
        assertEquals(R.string.vehicle_info_online_decoding_off, VehicleInfoActivity.emptyStateHint(vm, false));
        assertEquals("turned on again since", R.string.vehicle_info_connect_to_a_vehicle_to_view,
                VehicleInfoActivity.emptyStateHint(vm, true));
    }
}
