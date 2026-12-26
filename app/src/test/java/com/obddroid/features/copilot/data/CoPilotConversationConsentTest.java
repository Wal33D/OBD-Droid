package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.services.VehicleManager;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.Collections;

/**
 * obd-nxuk: a connect sends nothing to OpenAI, and no message does before CoPilot is on and its
 * privacy notice is accepted. The conversation is made with the first message. All cars are invented.
 */
public class CoPilotConversationConsentTest {

    private static final String CAR_A = "1ZZTEST00A0000001";
    private static final String CAR_B = "1ZZTEST00B0000002";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private CoPilotBench bench;

    @Before
    public void setUp() {
        assumeTrue(CoPilotFeature.isBuilt());
        VehicleManager.getInstance().clearVehicle();
        bench = new CoPilotBench(folder.getRoot());
    }

    @After
    public void tearDown() {
        VehicleManager.getInstance().clearVehicle();
    }

    @Test
    public void withoutTheNoticeAcceptedNothingIsSent() throws Exception {
        bench.switchedOn(true);
        VehicleManager.getInstance().setVIN(CAR_A);

        bench.controller.startSession("Invented adapter");
        String end = bench.send("hello");

        assertTrue(end, end.startsWith("error: "));
        assertEquals(Collections.emptyList(), bench.client.calls);
    }

    @Test
    public void withCoPilotSwitchedOffNothingIsSentFromAnOpenedConversation() throws Exception {
        bench.switchedOn(false).noticeAccepted();

        bench.controller.startSession(CAR_A, new JSONObject());
        String end = bench.send("hello");

        assertTrue(end, end.startsWith("error: "));
        assertEquals(Collections.emptyList(), bench.client.calls);
    }

    @Test
    public void aConnectMakesNoCallAndTheFirstMessageCreatesOneConversation() throws Exception {
        bench.switchedOn(true).noticeAccepted();

        bench.controller.startSession("Invented adapter");
        // An earlier task on the worker thread would have run before this message's error
        bench.controller.endSession();
        assertTrue(bench.send("too late").startsWith("error: "));
        assertEquals("a connect made a call", Collections.emptyList(), bench.client.calls);

        bench.controller.startSession("Invented adapter");
        assertEquals("ok", bench.send("first"));
        assertEquals("ok", bench.send("second"));

        assertEquals(Arrays.asList("create conv_1", "respond in conv_1", "respond in conv_1"),
            bench.client.calls);
        assertEquals("Invented adapter", bench.client.createdWith.get(0).getString("adapter"));
    }

    @Test
    public void theVinReadAfterTheConnectNamesTheConversation() throws Exception {
        bench.switchedOn(true).noticeAccepted();
        bench.controller.startSession("Invented adapter");
        VehicleManager.getInstance().setVIN(CAR_A);

        bench.send("about car A");
        bench.controller.startSession("Invented adapter");
        VehicleManager.getInstance().setVIN(CAR_B);
        bench.send("about car B");
        bench.controller.startSession("Invented adapter");
        VehicleManager.getInstance().setVIN(CAR_A);
        bench.send("about car A again");

        assertEquals(Arrays.asList("create conv_1", "respond in conv_1", "create conv_2",
            "respond in conv_2", "retrieve conv_1", "respond in conv_1"), bench.client.calls);
    }

    @Test
    public void sendingNeedsTheBuildTheSwitchAndTheNotice() {
        assertTrue(CoPilotConsent.allowsSending(true, true, true));
        assertFalse(CoPilotConsent.allowsSending(false, true, true));
        assertFalse(CoPilotConsent.allowsSending(true, false, true));
        assertFalse(CoPilotConsent.allowsSending(true, true, false));
    }
}
