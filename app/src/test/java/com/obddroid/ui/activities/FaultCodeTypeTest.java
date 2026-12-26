package com.obddroid.ui.activities;

import static com.obddroid.services.FakeDtcLink.NONE;
import static com.obddroid.services.FakeDtcLink.PENDING;
import static com.obddroid.services.FakeDtcLink.PERMANENT;
import static com.obddroid.services.FakeDtcLink.STORED;
import static org.junit.Assert.assertEquals;

import com.obddroid.R;
import com.obddroid.link.ObdResult;
import com.obddroid.services.FakeDtcLink;
import com.obddroid.services.FaultCodeService.CodeType;

import org.junit.Test;

import java.util.concurrent.TimeUnit;

/** obd-n32z: a permanent code is not called confirmed, on its own page or in the heading. */
public class FaultCodeTypeTest {

    @Test
    public void theDetailsPageNamesEachType() {
        assertEquals(R.string.fault_codes_type_confirmed, FaultCodeDetailsActivity.typeText(CodeType.CONFIRMED));
        assertEquals(R.string.fault_codes_type_pending, FaultCodeDetailsActivity.typeText(CodeType.PENDING));
        assertEquals(R.string.fault_codes_type_permanent, FaultCodeDetailsActivity.typeText(CodeType.PERMANENT));
    }

    @Test
    public void theTypeSurvivesTheIntent() {
        for (CodeType type : CodeType.values()) {
            assertEquals(type, FaultCodeDetailsActivity.typeOf(type.name()));
        }
        assertEquals(CodeType.CONFIRMED, FaultCodeDetailsActivity.typeOf(null));
    }

    @Test
    public void theHeadingCountsEachTypeByItself() throws Exception {
        assertEquals("0 confirmed, 0 pending, 1 permanent", summary(NONE, NONE, PERMANENT));
        assertEquals("1 confirmed, 0 pending, 1 permanent", summary(STORED, NONE, PERMANENT));
        assertEquals("0 confirmed, 1 pending, 0 permanent", summary(NONE, PENDING, NONE));
    }

    private static String summary(ObdResult<?> stored, ObdResult<?> pending, ObdResult<?> permanent) throws Exception {
        return FaultCodesActivity.summary(new FakeDtcLink().lists(stored, pending, permanent)
            .service().scanAllCodes().get(10, TimeUnit.SECONDS));
    }
}
