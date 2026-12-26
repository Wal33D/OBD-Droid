package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertEquals;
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

/** obd-nd3h: a car without a VIN never continues the conversation of another one. Invented data only. */
public class CoPilotSessionKeyTest {

    private static final long NOON = 1_700_000_000_000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private CoPilotBench bench;

    @Before
    public void setUp() {
        assumeTrue(CoPilotFeature.isBuilt());
        VehicleManager.getInstance().clearVehicle();
        bench = new CoPilotBench(folder.getRoot()).switchedOn(true).noticeAccepted();
        bench.controller.clock = () -> NOON;
    }

    @After
    public void tearDown() {
        VehicleManager.getInstance().clearVehicle();
    }

    private String lastCall() {
        return bench.client.calls.get(bench.client.calls.size() - 1);
    }

    @Test
    public void twoSessionsWithoutAVinBegunInTheSameMillisecondHaveTheirOwnConversations() throws Exception {
        bench.controller.startSession("Invented adapter");
        assertEquals("ok", bench.send("about the first car"));
        assertEquals("respond in conv_1", lastCall());

        bench.controller.startSession("Invented adapter");
        assertEquals("ok", bench.send("about the second car"));

        assertEquals("respond in conv_2", lastCall());
        assertEquals(2, new AgentThreadManager(bench.context, bench.client).getAllThreadMappings().size());
    }

    @Test
    public void messagesOfOneSessionWithoutAVinStayInOneConversation() throws Exception {
        bench.controller.startSession("Invented adapter");
        assertEquals("ok", bench.send("first"));
        assertEquals("ok", bench.send("second"));

        assertEquals("respond in conv_1", lastCall());
        assertEquals(1, bench.client.createdWith.size());
    }

    /** Earlier versions stored the time alone as the key. */
    @Test
    public void aConversationStoredByAnEarlierVersionStillOpens() throws Exception {
        String earlierKey = "session_" + NOON;
        bench.context.getSharedPreferences("agent_threads", 0).edit()
            .putString("thread_" + earlierKey, "conv_earlier").apply();
        AgentThreadManager stored = new AgentThreadManager(bench.context, bench.client);
        assertTrue(stored.getAllThreadMappings().containsKey(earlierKey));

        bench.controller.startSession(earlierKey, new JSONObject());
        assertEquals("ok", bench.send("where were we"));

        assertEquals("respond in conv_earlier", lastCall());
        assertEquals(0, bench.client.createdWith.size());
    }
}
