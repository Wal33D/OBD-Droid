package com.obddroid.features.copilot.data;

import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.obddroid.connection.MemoryPreferences;
import com.obddroid.scan.ScanResultsManager;
import com.obddroid.scan.StoredScans;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** Test help: the CoPilot controller on an OpenAI client that only records what it is asked to send. */
final class CoPilotBench {

    /** Files and preferences in memory or in the test's folder. */
    static final class AppContext extends ContextWrapper {
        private final File filesDir;
        private final Map<String, MemoryPreferences> preferences = new HashMap<>();

        AppContext(File filesDir) {
            super(null);
            this.filesDir = filesDir;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public String getPackageName() {
            return "com.obddroid.test";
        }

        @Override
        public File getFilesDir() {
            return filesDir;
        }

        @Override
        public synchronized SharedPreferences getSharedPreferences(String name, int mode) {
            return preferences.computeIfAbsent(name, n -> new MemoryPreferences());
        }
    }

    /** Makes no request; answers "ok" unless a tool call is queued. */
    static final class RecordingClient extends AgentApiClient {
        final List<String> calls = new ArrayList<>();
        final List<JSONObject> createdWith = new ArrayList<>();
        final List<String> inputs = new ArrayList<>();
        final List<File> uploads = new ArrayList<>();
        final Deque<String> toolsToCall = new ArrayDeque<>();

        RecordingClient() {
            super((com.obddroid.utils.SecurePreferences) null);
        }

        @Override
        public Conversation createConversation(JSONObject metadata) {
            createdWith.add(metadata);
            String id = "conv_" + createdWith.size();
            calls.add("create " + id);
            return conversation(id);
        }

        @Override
        public Conversation retrieveConversation(String conversationId) {
            calls.add("retrieve " + conversationId);
            return conversation(conversationId);
        }

        @Override
        public Response createResponse(String conversationId, String instructions, List<Tool> tools,
                                       JSONArray input) throws Exception {
            calls.add("respond in " + conversationId);
            inputs.add(input.toString());
            JSONObject item = toolsToCall.isEmpty()
                ? new JSONObject().put("type", "message").put("role", "assistant").put("content",
                    new JSONArray().put(new JSONObject().put("type", "output_text").put("text", "ok")))
                : new JSONObject().put("type", "function_call").put("call_id", "call_1")
                    .put("name", toolsToCall.remove()).put("arguments", "{}");
            return new Response("resp_1", "completed", new JSONArray().put(item), null, null);
        }

        @Override
        public String uploadFile(File file, String purpose) {
            uploads.add(file);
            calls.add("upload");
            return "file-" + uploads.size();
        }

        private static Conversation conversation(String id) {
            try {
                return Conversation.fromJson(new JSONObject().put("id", id));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }
    }

    final AppContext context;
    final RecordingClient client = new RecordingClient();
    final ScanResultsManager scans;
    final AgentCoPilotController controller;
    /** The open adapter connection, or null. */
    volatile String connection;

    CoPilotBench(File filesDir) {
        context = new AppContext(filesDir);
        scans = StoredScans.open(context);
        controller = new AgentCoPilotController(context, client, scans, () -> connection);
    }

    CoPilotBench switchedOn(boolean on) {
        context.getSharedPreferences(context.getPackageName() + "_preferences", 0)
            .edit().putBoolean("copilot_enabled", on).apply();
        return this;
    }

    CoPilotBench attachingScans(boolean on) {
        context.getSharedPreferences(context.getPackageName() + "_preferences", 0)
            .edit().putBoolean("ai_attach_scan_reports", on).apply();
        return this;
    }

    CoPilotBench noticeAccepted() {
        CoPilotConsent.acknowledge(context);
        return this;
    }

    /** Sends a message and waits for its end: the answer, or "error: " and the reason. */
    String send(String message) throws Exception {
        BlockingQueue<String> ended = new ArrayBlockingQueue<>(1);
        controller.sendUserMessage(message, new CoPilotCallback() {
            @Override
            public void onResponse(String response) {
                ended.add(response);
            }

            @Override
            public void onError(String errorMessage) {
                ended.add("error: " + errorMessage);
            }
        });
        String end = ended.poll(20, TimeUnit.SECONDS);
        assertNotNull("the message never ended", end);
        return end;
    }
}
