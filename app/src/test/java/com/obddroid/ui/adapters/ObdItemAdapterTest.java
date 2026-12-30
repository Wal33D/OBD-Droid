package com.obddroid.ui.adapters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.obddroid.R;
import com.obddroid.common.ProcessVariables.TypedPvList;
import com.obddroid.ecu.EcuDataPv;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** obd-uvuj: with no data items chosen the list shows what is stored under a string key, and only that. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ObdItemAdapterTest {

    @Test
    public void anItemUnderANumberIsLeftOut() {
        EcuDataPv speed = new EcuDataPv();
        speed.put(EcuDataPv.FID_DESCRIPT, "Vehicle Speed");
        TypedPvList<String, EcuDataPv> pvs = new TypedPvList<>();
        pvs.put(0, new EcuDataPv());
        pvs.put("0D.0", speed);

        ObdItemAdapter adapter = new ObdItemAdapter(RuntimeEnvironment.getApplication(), R.layout.obd_item, pvs);

        assertEquals(1, adapter.getCount());
        assertSame(speed, adapter.getItem(0));
    }
}
