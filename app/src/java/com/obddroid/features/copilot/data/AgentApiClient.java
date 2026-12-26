package com.obddroid.features.copilot.data;

import android.content.Context;
import android.util.Log;

import com.obddroid.utils.SecurePreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * HTTP client for the OpenAI Responses API, with Conversations for history.
 *
 * Replaces the Assistants API (/assistants, /threads, runs), which OpenAI shut down on
 * 2026-08-26. A conversation holds the history for one vehicle; each turn is one
 * POST /v1/responses with {@code conversation} set, which appends the input and output
 * items to it. Uploaded scan files are passed as {@code input_file} parts, not through a
 * vector store.
 *
 * API reference: https://developers.openai.com/api/reference/resources/responses
 */
public class AgentApiClient {

    private static final String TAG = "AgentApiClient";

    /** Model for CoPilot. gpt-4o shuts down on 2027-01-14; OpenAI names gpt-6-luna as its replacement. */
    public static final String MODEL = "gpt-6-luna";

    // API Endpoints
    private static final String BASE_URL = "https://api.openai.com/v1";
    private static final String RESPONSES_ENDPOINT = BASE_URL + "/responses";
    private static final String CONVERSATIONS_ENDPOINT = BASE_URL + "/conversations";
    private static final String FILES_ENDPOINT = BASE_URL + "/files";

    /** Upload purpose for files passed to the model as input_file. */
    public static final String FILE_PURPOSE_USER_DATA = "user_data";

    private static final int CONNECT_TIMEOUT_MS = 30000;
    /** A response is created synchronously, so a long answer can take a while. */
    private static final int READ_TIMEOUT_MS = 120000;

    private final SecurePreferences securePreferences;

    public AgentApiClient(Context context) {
        this(new SecurePreferences(context));
    }

    AgentApiClient(SecurePreferences securePreferences) {
        this.securePreferences = securePreferences;
    }

    // ========== CONVERSATIONS ==========

    /**
     * Create a new conversation.
     */
    public Conversation createConversation(JSONObject metadata) throws Exception {
        JSONObject requestBody = new JSONObject();
        if (metadata != null) {
            requestBody.put("metadata", conversationMetadata(metadata));
        }
        JSONObject response = post(CONVERSATIONS_ENDPOINT, getApiKey(), requestBody);
        return Conversation.fromJson(response);
    }

    /**
     * Retrieve an existing conversation by ID.
     */
    public Conversation retrieveConversation(String conversationId) throws Exception {
        JSONObject response = get(CONVERSATIONS_ENDPOINT + "/" + conversationId, getApiKey());
        return Conversation.fromJson(response);
    }

    /**
     * Delete a conversation and its items. A conversation that is already gone counts as deleted.
     */
    public void deleteConversation(String conversationId) throws Exception {
        deleteIfPresent(CONVERSATIONS_ENDPOINT + "/" + conversationId, getApiKey());
    }

    /**
     * List the messages of a conversation, newest first. Tool calls, tool outputs and other
     * non-message items are skipped, so fewer than {@code limit} messages may come back.
     */
    public List<Message> listMessages(String conversationId, int limit) throws Exception {
        int pageSize = Math.max(1, Math.min(100, limit));
        String url = CONVERSATIONS_ENDPOINT + "/" + conversationId + "/items?limit=" + pageSize + "&order=desc";
        JSONObject response = get(url, getApiKey());
        return Message.listFromItems(response.optJSONArray("data"));
    }

    // ========== RESPONSES ==========

    /**
     * Create a model response in a conversation. Blocks until the response is finished.
     *
     * @param conversationId conversation the input and output items are appended to
     * @param instructions system instructions (not carried over between responses)
     * @param tools tool definitions (not carried over between responses)
     * @param input input items: user messages or function_call_output items
     */
    public Response createResponse(String conversationId, String instructions, List<Tool> tools,
                                   JSONArray input) throws Exception {
        JSONObject requestBody = buildResponseRequest(conversationId, instructions, tools, input);
        JSONObject response = post(RESPONSES_ENDPOINT, getApiKey(), requestBody);
        return Response.fromJson(response);
    }

    static JSONObject buildResponseRequest(String conversationId, String instructions, List<Tool> tools,
                                           JSONArray input) throws JSONException {
        JSONObject requestBody = new JSONObject();
        requestBody.put("model", MODEL);
        requestBody.put("conversation", conversationId);
        if (instructions != null) {
            requestBody.put("instructions", instructions);
        }
        if (tools != null && !tools.isEmpty()) {
            JSONArray toolsArray = new JSONArray();
            for (Tool tool : tools) {
                toolsArray.put(tool.toJson());
            }
            requestBody.put("tools", toolsArray);
        }
        requestBody.put("input", input);
        return requestBody;
    }

    /**
     * A user message input item: the text, plus the uploaded file when there is one.
     */
    public static JSONObject userMessage(String text, String fileId) throws JSONException {
        JSONArray content = new JSONArray();
        if (fileId != null && !fileId.isEmpty()) {
            content.put(new JSONObject().put("type", "input_file").put("file_id", fileId));
        }
        content.put(new JSONObject().put("type", "input_text").put("text", text));
        return new JSONObject()
            .put("type", "message")
            .put("role", "user")
            .put("content", content);
    }

    /**
     * Conversation metadata takes at most 16 string values of up to 512 characters each.
     */
    static JSONObject conversationMetadata(JSONObject metadata) throws JSONException {
        JSONObject out = new JSONObject();
        JSONArray names = metadata.names();
        if (names == null) {
            return out;
        }
        for (int i = 0; i < names.length() && out.length() < 16; i++) {
            String key = names.getString(i);
            Object value = metadata.opt(key);
            if (key.length() > 64 || value == null || value == JSONObject.NULL) {
                continue;
            }
            String text = String.valueOf(value);
            out.put(key, text.length() > 512 ? text.substring(0, 512) : text);
        }
        return out;
    }

    // ========== FILES ==========

    /**
     * Upload a file to OpenAI so it can be passed to the model as an input_file.
     * @param file File to upload
     * @param purpose Purpose of the file ({@link #FILE_PURPOSE_USER_DATA})
     * @return File ID
     */
    public String uploadFile(java.io.File file, String purpose) throws Exception {
        String apiKey = getApiKey();
        String boundary = "----ObdDroidBoundary" + System.currentTimeMillis();

        HttpURLConnection connection = null;
        try {
            URL url = new URL(FILES_ENDPOINT);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setDoOutput(true);

            try (OutputStream os = connection.getOutputStream()) {
                os.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                os.write(("Content-Disposition: form-data; name=\"purpose\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                os.write((purpose + "\r\n").getBytes(StandardCharsets.UTF_8));

                os.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                os.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + file.getName() + "\"\r\n").getBytes(StandardCharsets.UTF_8));
                os.write(("Content-Type: application/json\r\n\r\n").getBytes(StandardCharsets.UTF_8));

                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = fis.read(buffer)) != -1) {
                        os.write(buffer, 0, bytesRead);
                    }
                }

                os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
            }

            return readResponse(connection).getString("id");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Delete an uploaded file from the user's OpenAI account. A file that is already gone counts
     * as deleted.
     */
    public void deleteFile(String fileId) throws Exception {
        deleteIfPresent(FILES_ENDPOINT + "/" + fileId, getApiKey());
    }

    // ========== HTTP HELPERS ==========

    private JSONObject get(String endpoint, String apiKey) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = open(endpoint, "GET", apiKey);
            return readResponse(connection);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private JSONObject post(String endpoint, String apiKey, JSONObject body) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = open(endpoint, "POST", apiKey);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);

            try (OutputStream os = connection.getOutputStream()) {
                byte[] input = body.toString().getBytes(StandardCharsets.UTF_8);
                os.write(input, 0, input.length);
            }

            return readResponse(connection);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void deleteIfPresent(String endpoint, String apiKey) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = open(endpoint, "DELETE", apiKey);
            readResponse(connection);
        } catch (ApiException e) {
            if (!e.isNotFound()) {
                throw e;
            }
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private HttpURLConnection open(String endpoint, String method, String apiKey) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setRequestMethod(method);
        connection.setRequestProperty("Authorization", "Bearer " + apiKey);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        return connection;
    }

    private JSONObject readResponse(HttpURLConnection connection) throws Exception {
        int responseCode = connection.getResponseCode();

        if (responseCode >= 400) {
            String error = readStream(connection.getErrorStream());
            Log.e(TAG, "API error (" + responseCode + "): " + error);
            throw new ApiException(responseCode, error);
        }

        String response = readStream(connection.getInputStream());
        return response.trim().isEmpty() ? new JSONObject() : new JSONObject(response);
    }

    private String readStream(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private String getApiKey() throws Exception {
        String apiKey = securePreferences.getOpenAiApiKey();
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new Exception("OpenAI API key not configured");
        }
        return apiKey;
    }

    /** An HTTP error from the OpenAI API. */
    public static class ApiException extends Exception {
        public final int status;

        public ApiException(int status, String body) {
            super("API error (HTTP " + status + "): " + body);
            this.status = status;
        }

        public boolean isNotFound() {
            return status == HttpURLConnection.HTTP_NOT_FOUND;
        }
    }

    // ========== DATA MODELS ==========

    public static class Conversation {
        /** IDs from the retired Assistants API start with "thread_"; conversations start with "conv_". */
        private static final String ID_PREFIX = "conv_";

        public final String id;
        public final long createdAt;
        public final JSONObject metadata;

        public Conversation(String id, long createdAt, JSONObject metadata) {
            this.id = id;
            this.createdAt = createdAt;
            this.metadata = metadata;
        }

        /** True for an ID this API can serve; false for an Assistants thread ID saved before the port. */
        public static boolean isConversationId(String id) {
            return id != null && id.startsWith(ID_PREFIX);
        }

        static Conversation fromJson(JSONObject json) throws JSONException {
            return new Conversation(
                json.getString("id"),
                json.optLong("created_at", 0),
                json.optJSONObject("metadata")
            );
        }
    }

    public static class Message {
        public final String id;
        public final String role;
        public final String content;
        /** Conversation items carry no timestamp, so this is always 0. */
        public final long createdAt;

        public Message(String id, String role, String content, long createdAt) {
            this.id = id;
            this.role = role;
            this.content = content;
            this.createdAt = createdAt;
        }

        /** The message items among conversation items, in the order given. */
        static List<Message> listFromItems(JSONArray items) {
            List<Message> messages = new ArrayList<>();
            if (items == null) {
                return messages;
            }
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null || !"message".equals(item.optString("type"))) {
                    continue;
                }
                messages.add(new Message(
                    item.optString("id"),
                    item.optString("role"),
                    textOf(item.optJSONArray("content")),
                    0
                ));
            }
            return messages;
        }
    }

    /**
     * Text of a message's content parts: input_text and output_text joined, refusals included.
     */
    static String textOf(JSONArray content) {
        StringBuilder sb = new StringBuilder();
        if (content == null) {
            return "";
        }
        for (int i = 0; i < content.length(); i++) {
            JSONObject part = content.optJSONObject(i);
            if (part == null) {
                continue;
            }
            String type = part.optString("type");
            String text = null;
            if ("output_text".equals(type) || "input_text".equals(type) || "text".equals(type)) {
                text = part.optString("text", null);
            } else if ("refusal".equals(type)) {
                text = part.optString("refusal", null);
            }
            if (text != null && !text.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append("\n\n");
                }
                sb.append(text);
            }
        }
        return sb.toString();
    }

    public static class Response {
        public final String id;
        public final String status;
        public final JSONArray output;
        public final String errorMessage;
        public final String incompleteReason;

        public Response(String id, String status, JSONArray output, String errorMessage, String incompleteReason) {
            this.id = id;
            this.status = status;
            this.output = output != null ? output : new JSONArray();
            this.errorMessage = errorMessage;
            this.incompleteReason = incompleteReason;
        }

        public boolean isCompleted() {
            return "completed".equals(status);
        }

        /** The function_call items the model asked for, in order. */
        public List<FunctionCall> functionCalls() {
            List<FunctionCall> calls = new ArrayList<>();
            for (int i = 0; i < output.length(); i++) {
                JSONObject item = output.optJSONObject(i);
                if (item != null && "function_call".equals(item.optString("type"))) {
                    calls.add(new FunctionCall(
                        item.optString("call_id"),
                        item.optString("name"),
                        item.optString("arguments", "{}")
                    ));
                }
            }
            return calls;
        }

        /** The assistant's text: every assistant message in the output, joined. */
        public String outputText() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < output.length(); i++) {
                JSONObject item = output.optJSONObject(i);
                if (item == null || !"message".equals(item.optString("type"))
                        || !"assistant".equals(item.optString("role", "assistant"))) {
                    continue;
                }
                String text = textOf(item.optJSONArray("content"));
                if (!text.isEmpty()) {
                    if (sb.length() > 0) {
                        sb.append("\n\n");
                    }
                    sb.append(text);
                }
            }
            return sb.toString();
        }

        /** Why the response did not complete, for the user; null when it completed. */
        public String failureDescription() {
            if (isCompleted()) {
                return null;
            }
            if (errorMessage != null && !errorMessage.isEmpty()) {
                return "Response " + status + ": " + errorMessage;
            }
            if (incompleteReason != null && !incompleteReason.isEmpty()) {
                return "Response incomplete: " + incompleteReason;
            }
            return "Response ended with status: " + status;
        }

        static Response fromJson(JSONObject json) {
            JSONObject error = json.optJSONObject("error");
            JSONObject incomplete = json.optJSONObject("incomplete_details");
            return new Response(
                json.optString("id"),
                json.optString("status"),
                json.optJSONArray("output"),
                error != null ? error.optString("message", null) : null,
                incomplete != null ? incomplete.optString("reason", null) : null
            );
        }
    }

    /** A function_call output item: the tool the model wants run. */
    public static class FunctionCall {
        public final String callId;
        public final String name;
        public final String arguments;

        public FunctionCall(String callId, String name, String arguments) {
            this.callId = callId;
            this.name = name;
            this.arguments = arguments;
        }
    }

    /**
     * A function tool definition. The Responses API takes it flat:
     * {"type":"function","name":...,"description":...,"parameters":...}.
     */
    public static class Tool {
        public final String type;
        public final JSONObject function;

        public Tool(String type, JSONObject function) {
            this.type = type;
            this.function = function;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("type", type);
            if (function != null) {
                JSONArray names = function.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String key = names.getString(i);
                        obj.put(key, function.get(key));
                    }
                }
            }
            return obj;
        }
    }

    /** A function_call_output input item: a tool's result, sent back by call_id. */
    public static class ToolOutput {
        public final String toolCallId;
        public final String output;

        public ToolOutput(String toolCallId, String output) {
            this.toolCallId = toolCallId;
            this.output = output;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("type", "function_call_output");
            obj.put("call_id", toolCallId);
            obj.put("output", output);
            return obj;
        }
    }
}
