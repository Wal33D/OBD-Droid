package com.obddroid.services;

import static com.obddroid.services.FakeDtcLink.NONE;
import static com.obddroid.services.FakeDtcLink.STORED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.connection.LinkRequests;
import com.obddroid.link.EcuFailure;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.services.FaultCodeService.CodeType;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * obd-2dwj: a fault code list that one control unit answered and another did not give in full is
 * partly read. The replies go through the real engine.
 */
public class PartlyReadListTest {

    /** A first frame that announces 10 bytes, without the frame that should follow. */
    private static final String CUT_OFF = "7E9 10 0A 43 04 01 33 03 00";
    private static final String UNIT = "control unit 7E9: MALFORMED_RESPONSE";

    @Test
    public void anEmptyListBesideAnUnreadableReplyIsNotNoFaultCodes() throws Exception {
        FaultCodeScan scan = scan(stored("7E8 02 43 00", CUT_OFF), NONE, NONE);

        assertFalse(scan.confirmsNoCodes());
        assertFalse(scan.isComplete());
        assertEquals(Collections.emptyList(), scan.notRead());
        assertEquals(UNIT, scan.unreadPart(CodeType.CONFIRMED));
        assertEquals("confirmed partly read (" + UNIT + ")", scan.missingText());
    }

    @Test
    public void theCodesOfTheOtherUnitAreKept() throws Exception {
        FaultCodeScan scan = scan(stored("7E8 04 43 01 03 01", CUT_OFF), NONE, NONE);

        assertEquals(Collections.singletonList("P0301"),
            scan.codes().stream().map(c -> c.code).collect(Collectors.toList()));
        assertEquals("1 confirmed (partly read, " + UNIT + "), 0 pending, 0 permanent", scan.countsText());
    }

    @Test
    public void aPendingListReadInPartDoesNotConfirmNoCodesEither() throws Exception {
        ObdResult<?> pending = ScriptedVehicle.dtcs(Dtc.Kind.PENDING, "7E8 02 47 00", "7E9 10 0A 47 04 01 33 03 00");

        assertFalse(scan(NONE, pending, NONE).confirmsNoCodes());
    }

    @Test
    public void aPermanentListReadInPartIsNamedBesideNoCodes() throws Exception {
        // One unit has no permanent codes at all, and the reply of the other could not be read
        ObdResult<?> permanent = ScriptedVehicle.dtcs(Dtc.Kind.PERMANENT, "7E8 03 7F 0A 11", "7E9 10 0A 4A 04 01 33");
        assertEquals(ObdError.NEGATIVE_RESPONSE, permanent.error());
        FaultCodeScan scan = scan(NONE, NONE, permanent);

        assertTrue(scan.confirmsNoCodes());
        assertFalse(scan.isComplete());
        assertEquals("permanent partly read (" + UNIT + ")", scan.missingText());
    }

    @Test
    public void aUnitThatDeclinesIsNotMissing() throws Exception {
        assertComplete(stored("7E8 02 43 00", "7E9 03 7F 03 11"));
    }

    /** What healthy vehicles send: the frame filled up, or the fill counted as part of the reply. */
    @Test
    public void fillAtTheEndOfAReplyIsNotMissing() throws Exception {
        assertComplete(stored("7E8 02 43 00 00 00 00 00 00"));
        assertComplete(stored("7E8 02 43 00 AA AA AA AA AA", "7E9 02 43 00 55 55 55 55 55"));

        ObdResult<List<Dtc>> leftover = stored("7E8 07 43 00 00 00 00 00 00", "7E9 02 43 00");
        assertEquals("the engine reports the odd byte", 1, leftover.ecuFailures().size());
        assertComplete(leftover);
    }

    @Test
    public void halfACodeAfterAWholeOneKeepsTheCodeAndTheListIsRead() throws Exception {
        FaultCodeScan scan = scan(stored("7E8 05 43 01 03 01 00"), NONE, NONE);

        assertEquals("1 confirmed, 0 pending, 0 permanent", scan.countsText());
        assertTrue(scan.isComplete());
        assertNull(scan.unreadPart(CodeType.CONFIRMED));
    }

    @Test
    public void anOddByteDoesNotHideAnotherUnitsUnreadableReply() throws Exception {
        assertEquals(UNIT, LinkRequests.unreadParts(stored("7E8 07 43 00 00 00 00 00 00", CUT_OFF)));
    }

    @Test
    public void aReplyWithoutAnAddressIsStillNamed() throws Exception {
        assertEquals("unidentified control unit: MALFORMED_RESPONSE",
            LinkRequests.unreadParts(stored("7E8 02 43 00", "7E")));
        assertEquals("", LinkRequests.unreadParts(STORED));
    }

    /** obd-v1he: a range the vehicle announced is missing; one MID without results is not. */
    @Test
    public void aSilentRangeIsMissingAndASilentMidIsNot() throws Exception {
        // MIDs 01, 02 and 20: a result, nothing to report, and an announced range without a reply
        ObdResult<?> tests = new ScriptedVehicle().on("0600", "46 00 C0 00 00 01")
            .on("0601", "7E8 10 0A 46 01 05 10 00 64", "7E8 21 00 00 00 96")
            .on("0602", "NO DATA").on("0620", "NO DATA")
            .client().readAllMonitorTests(true);

        assertEquals("the engine reports both", 2, tests.ecuFailures().size());
        assertEquals("06 20: NO_DATA", LinkRequests.unreadParts(tests));
    }

    @Test
    public void onlyTheNumbersOfLaterRangesCountAsRanges() {
        for (int number = 0; number <= 0xFF; number++) {
            String detail = String.format("06 %02X: NO_DATA", number);
            ObdResult<?> tests = ObdResult.ok(new ArrayList<>(), Collections.singletonList(
                new EcuFailure(EcuMessage.UNKNOWN_ECU, ObdError.NO_DATA, 0x06, -1, detail)));
            boolean range = number != 0 && number % 0x20 == 0;
            assertEquals(range ? detail : "", LinkRequests.unreadParts(tests));
        }
    }

    private static void assertComplete(ObdResult<List<Dtc>> stored) throws Exception {
        FaultCodeScan scan = scan(stored, NONE, NONE);
        assertTrue(stored.toString(), scan.confirmsNoCodes());
        assertTrue(stored.toString(), scan.isComplete());
    }

    private static ObdResult<List<Dtc>> stored(String... lines) throws Exception {
        return ScriptedVehicle.dtcs(Dtc.Kind.STORED, lines);
    }

    private static FaultCodeScan scan(ObdResult<?> stored, ObdResult<?> pending, ObdResult<?> permanent)
            throws Exception {
        return new FakeDtcLink().lists(stored, pending, permanent).service().scanAllCodes().get(10, TimeUnit.SECONDS);
    }
}
