package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidDecoder;
import com.obddroid.link.decode.PidTable;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** obd-mk5z: the freeze frame dialog names the code the frame was stored for, when it is not the tapped one. */
public class FreezeFrameOwnersTest {

    @Test
    public void theFrameOfTheTappedCodeNeedsNoNote() {
        assertNull(FaultCodeUiHelper.freezeFrameOwners("P0300", storedBy(0x03, 0x00, 0x7E8)));
    }

    @Test
    public void theFrameOfAnotherCodeIsNamed() {
        assertEquals("P0300", FaultCodeUiHelper.freezeFrameOwners("P0420", storedBy(0x03, 0x00, 0x7E8)));
    }

    @Test
    public void aFrameWithoutACodeNeedsNoNote() {
        assertNull(FaultCodeUiHelper.freezeFrameOwners("P0420", storedBy(0x00, 0x00, 0x7E8)));
        assertNull(FaultCodeUiHelper.freezeFrameOwners("P0420", Collections.emptyList()));
    }

    @Test
    public void theFramesOfTwoControlUnitsAreBothNamed() {
        List<DecodedValue> values = new ArrayList<>(storedBy(0x03, 0x00, 0x7E8));
        values.addAll(storedBy(0x04, 0x20, 0x7E9));

        assertEquals("P0300, P0420", FaultCodeUiHelper.freezeFrameOwners("P0420", values));
    }

    /** What a control unit answers to "which code stored frame 0" (02 02 00). */
    private static List<DecodedValue> storedBy(int high, int low, int ecu) {
        return new PidDecoder(PidTable.standard()).decodePid(0x02, 0x02, 0, new int[] {high, low}, ecu);
    }
}
