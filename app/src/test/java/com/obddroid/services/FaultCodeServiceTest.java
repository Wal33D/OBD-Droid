package com.obddroid.services;

import static com.obddroid.services.FakeDtcLink.NONE;
import static com.obddroid.services.FakeDtcLink.PENDING;
import static com.obddroid.services.FakeDtcLink.PERMANENT;
import static com.obddroid.services.FakeDtcLink.STORED;
import static com.obddroid.services.FakeDtcLink.error;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.services.FaultCodeService.CodeType;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * obd-qu5: a fault code list that could not be read is not an empty list. The stored codes decide
 * whether the scan succeeds; a missing pending or permanent list is named.
 */
public class FaultCodeServiceTest {

    /** The vehicle has nothing for the request. Every other error means reading failed. */
    private static final Set<ObdError> DECLINES =
        EnumSet.of(ObdError.NO_DATA, ObdError.NEGATIVE_RESPONSE, ObdError.NOT_SUPPORTED);
    /** The next request would fail too, so it is not sent. */
    private static final Set<ObdError> CONNECTION_GONE = EnumSet.of(ObdError.LINK_LOST, ObdError.TIMEOUT,
        ObdError.CANCELLED, ObdError.ADAPTER_NOT_RESPONDING);

    private final FakeDtcLink link = new FakeDtcLink();

    @Test
    public void allListsAnswered() throws Exception {
        FaultCodeScan scan = scan(link.lists(STORED, PENDING, PERMANENT));

        assertEquals(Arrays.asList("P0420", "P0301", "P0171"), codes(scan));
        assertEquals("1 confirmed, 1 pending, 1 permanent", scan.countsText());
        assertEquals(Collections.emptyList(), scan.notRead());
        assertFalse(scan.confirmsNoCodes());
    }

    @Test
    public void noCodesIsSaidWhenStoredAndPendingWereAnswered() throws Exception {
        assertTrue(scan(link.lists(NONE, NONE, NONE)).confirmsNoCodes());
    }

    @Test
    public void aFailedStoredListFailsTheScanForEveryError() throws Exception {
        for (ObdError error : EnumSet.complementOf(EnumSet.copyOf(DECLINES))) {
            try {
                scan(new FakeDtcLink().lists(error(error), PENDING, PERMANENT));
                fail(error + " was taken for an empty list");
            } catch (ExecutionException e) {
                assertTrue(e.toString(), e.getCause().getMessage().contains(error.name()));
            }
        }
    }

    @Test
    public void aStoredListTheVehicleDeclinesIsNamedAndDoesNotMeanNoCodes() throws Exception {
        for (ObdError error : DECLINES) {
            FaultCodeScan scan = scan(new FakeDtcLink().lists(error(error), NONE, NONE));

            assertEquals(Collections.singletonList(CodeType.CONFIRMED), scan.notRead());
            assertFalse(error.name(), scan.confirmsNoCodes());
        }
    }

    @Test
    public void aMissingPendingListKeepsTheStoredCodesAndIsNamedForEveryError() throws Exception {
        for (ObdError error : ObdError.values()) {
            FakeDtcLink fake = new FakeDtcLink().lists(STORED, error(error), NONE);
            FaultCodeScan scan = scan(fake);

            assertEquals(Collections.singletonList("P0301"), codes(scan));
            assertEquals(error, scan.error(CodeType.PENDING));
            assertTrue(scan.countsText(),
                scan.countsText().startsWith("1 confirmed, pending not read (" + error + "), "));
            assertEquals(error.name(), !CONNECTION_GONE.contains(error), fake.sent.contains("0A"));
            assertEquals(error.name(), CONNECTION_GONE.contains(error),
                scan.notRead().contains(CodeType.PERMANENT));

            assertFalse(error.name(),
                scan(new FakeDtcLink().lists(NONE, error(error), NONE)).confirmsNoCodes());
        }
    }

    @Test
    public void aMissingPermanentListIsNamedUnlessTheVehicleHasNone() throws Exception {
        for (ObdError error : ObdError.values()) {
            FaultCodeScan scan = scan(new FakeDtcLink().lists(NONE, NONE, error(error)));

            assertTrue(scan.confirmsNoCodes());
            assertEquals(DECLINES.contains(error) ? "" : "permanent not read (" + error + ")", scan.notReadText());
        }
    }

    @Test
    public void aRequestThatMetAnAdapterResetIsSentOnceMore() throws Exception {
        link.lists(NONE, NONE, NONE).on("03", error(ObdError.ADAPTER_RESET), STORED);

        assertEquals(Collections.singletonList("P0301"), codes(scan(link)));
        assertEquals(Arrays.asList("03", "03", "07", "0A"), link.sent);
    }

    @Test
    public void aSecondResetInARowIsNotRetried() throws Exception {
        link.lists(STORED, error(ObdError.ADAPTER_RESET), NONE);

        assertEquals("pending not read (ADAPTER_RESET)", scan(link).notReadText());
        assertEquals(Arrays.asList("03", "07", "07", "0A"), link.sent);
    }

    /** obd-ms6t: which unit reports a code is part of the finding. */
    @Test
    public void aCodeFromTwoControlUnitsIsKeptForBoth() throws Exception {
        FaultCodeScan scan = scan(link.lists(
            ScriptedVehicle.dtcs(Dtc.Kind.STORED, "7E9 04 43 01 C1 00", "7E8 04 43 01 C1 00"), NONE, NONE));

        assertEquals(Arrays.asList("U0100 7E8", "U0100 7E9"), codesAndUnits(scan));
        assertEquals("2 confirmed, 0 pending, 0 permanent", scan.countsText());
    }

    @Test
    public void aCodeTwiceFromOneControlUnitCountsOnce() throws Exception {
        assertEquals(Collections.singletonList("U0100 7E8"), codesAndUnits(scan(link.lists(
            ScriptedVehicle.dtcs(Dtc.Kind.STORED, "7E8 06 43 02 C1 00 C1 00"), NONE, NONE))));

        Dtc unknownUnit = new Dtc("U0100", EcuMessage.UNKNOWN_ECU, Dtc.Kind.STORED);
        assertEquals(Collections.singletonList("U0100 "), codesAndUnits(scan(link.lists(
            ObdResult.ok(Arrays.asList(unknownUnit, unknownUnit)), NONE, NONE))));
    }

    private static List<String> codesAndUnits(FaultCodeScan scan) {
        return scan.codes().stream().map(c -> c.code + " " + c.ecuText()).collect(Collectors.toList());
    }

    private static FaultCodeScan scan(FakeDtcLink link) throws Exception {
        return link.service().scanAllCodes().get(10, TimeUnit.SECONDS);
    }

    private static List<String> codes(FaultCodeScan scan) {
        return scan.codes().stream().map(c -> c.code).collect(Collectors.toList());
    }
}
