package com.obddroid.services.telemetry;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.preference.PreferenceManager;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.MqttClientBuilder;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import com.hivemq.client.mqtt.mqtt3.message.connect.Mqtt3ConnectBuilder;
import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;
import com.obddroid.utils.SecurePreferences;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Publishes selected PID updates to a configured Remote Telemetry server at a periodic interval.
 */
public class RemoteTelemetryManager {

    private static final String TAG = "RemoteTelemetry";

    public static final String PREF_ENABLED_STATE = "remote_telemetry_enabled_state";
    public static final String PREF_HOST = "remote_telemetry_host";
    public static final String PREF_PORT = "remote_telemetry_port";
    /** MQTT over TLS (IANA port 8883). Remote Telemetry only connects over TLS. */
    public static final String DEFAULT_TLS_PORT = "8883";
    public static final String PREF_PREFIX = "remote_telemetry_prefix";
    public static final String PREF_USERNAME = "remote_telemetry_username";
    public static final String PREF_PASSWORD = "remote_telemetry_password";
    public static final String PREF_CLIENT_ID = "remote_telemetry_client_id";
    public static final String PREF_QOS = "remote_telemetry_qos";
    public static final String PREF_RETAIN = "remote_telemetry_retain";
    public static final String PREF_UPDATE_PERIOD = "remote_telemetry_update_period";
    public static final String PREF_SELECTED_ITEMS = "remote_telemetry_selected_items";
    public static final String PREF_STATUS = "remote_telemetry_status";
    public static final String PREF_LAST_STATUS_CODE = "remote_telemetry_last_status_code";
    public static final String PREF_LAST_STATUS_MESSAGE = "remote_telemetry_last_status_message";
    public static final String PREF_LAST_STATUS_TIME = "remote_telemetry_last_status_time";

    public static final String STATUS_IDLE = "idle";
    public static final String STATUS_SUCCESS = "success";
    public static final String STATUS_FAILURE = "failure";
    public static final String STATUS_STOPPED = "stopped";

    private final Context appContext;
    private final SharedPreferences preferences;
    private final SecurePreferences securePreferences;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ScheduledExecutorService executor;
    private ScheduledFuture<?> publishTask;
    private boolean active = false;
    private final Object runLock = new Object();
    /** The topics of the run that is on, or null; tells the publisher thread its run was stopped. */
    private RemoteTelemetryTopics currentRun;

    private String host;
    private int port;
    private String topicPrefix;
    private String username;
    private String password;
    private String clientId;
    private int qos = 0;
    private boolean retainMessages = true;
    private int publishPeriodSeconds = 30;
    private Set<String> selectedMnemonics = Collections.emptySet();

    public RemoteTelemetryManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.preferences = PreferenceManager.getDefaultSharedPreferences(appContext);
        this.securePreferences = new SecurePreferences(appContext);
    }

    public boolean isActive() {
        return active;
    }

    public void setStatusListener(StatusListener listener) {
        this.statusListener = listener;
        if (listener != null) {
            final String lastCode = preferences.getString(PREF_LAST_STATUS_CODE, STATUS_IDLE);
            final String lastMessage = preferences.getString(PREF_LAST_STATUS_MESSAGE, "");
            mainHandler.post(() -> {
                StatusListener current = this.statusListener;
                if (current == listener) {
                    current.onStatusChanged(
                        lastCode != null ? lastCode : STATUS_IDLE,
                        lastMessage != null ? lastMessage : ""
                    );
                }
            });
        }
    }

    public boolean start() {
        if (active) {
            return true;
        }

        if (!loadConfiguration()) {
            recordStatus(STATUS_FAILURE, appContext.getString(R.string.remote_telemetry_status_error_configuration));
            return false;
        }

        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "live-data-sharing-publisher");
            thread.setDaemon(true);
            return thread;
        });

        RemoteTelemetryTopics topics =
                new RemoteTelemetryTopics(LinkService.get().values(), topicPrefix, selectedMnemonics);
        synchronized (runLock) {
            currentRun = topics;
        }
        publishTask = executor.scheduleWithFixedDelay(
            () -> publishSnapshotSafely(topics),
            publishPeriodSeconds,
            publishPeriodSeconds,
            TimeUnit.SECONDS
        );

        recordStatus(STATUS_IDLE, appContext.getString(startedMessage(selectedMnemonics)));
        active = true;
        // Phone sensors that are on in Live Data are shared after that screen closes too
        GpsTelemetryManager.get(appContext).keepOn(this);
        SensorTelemetryManager.get(appContext).keepOn(this);
        return true;
    }

    /** What the status, which the settings screen shows, says when sharing starts. */
    static int startedMessage(Set<String> selected) {
        return RemoteTelemetrySelection.mustChooseAgain(selected)
                ? R.string.remote_telemetry_status_choose_again
                : R.string.remote_telemetry_status_waiting_for_data;
    }

    public void stop() {
        if (!active) {
            return;
        }

        // First, so that the publication interrupted here does not record that as a failure
        synchronized (runLock) {
            currentRun = null;
        }
        if (publishTask != null) {
            publishTask.cancel(true);
            publishTask = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }

        recordStatus(STATUS_STOPPED, appContext.getString(R.string.remote_telemetry_status_stopped));
        active = false;
        GpsTelemetryManager.get(appContext).release(this);
        SensorTelemetryManager.get(appContext).release(this);
    }

    private boolean loadConfiguration() {
        host = preferences.getString(PREF_HOST, "");
        if (host == null || host.trim().isEmpty()) {
            Log.w(TAG, "Remote Telemetry host not configured");
            return false;
        }
        host = host.trim();

        String portString = preferences.getString(PREF_PORT, DEFAULT_TLS_PORT);
        try {
            port = Integer.parseInt(portString);
        } catch (NumberFormatException ex) {
            port = Integer.parseInt(DEFAULT_TLS_PORT);
        }

        topicPrefix = preferences.getString(PREF_PREFIX, "obddroid/");
        if (topicPrefix == null || topicPrefix.isEmpty()) {
            topicPrefix = "obddroid/";
        }
        if (!topicPrefix.endsWith("/")) {
            topicPrefix = topicPrefix + "/";
        }

        username = preferences.getString(PREF_USERNAME, "");
        password = securePreferences.getRemoteTelemetryPassword();
        clientId = preferences.getString(PREF_CLIENT_ID, "");
        if (clientId == null || clientId.trim().isEmpty()) {
            clientId = "obddroid-" + UUID.randomUUID();
            preferences.edit().putString(PREF_CLIENT_ID, clientId).apply();
        }

        String qosString = preferences.getString(PREF_QOS, "0");
        try {
            qos = Math.max(0, Math.min(2, Integer.parseInt(qosString)));
        } catch (NumberFormatException ex) {
            qos = 0;
        }

        retainMessages = preferences.getBoolean(PREF_RETAIN, true);

        String periodString = preferences.getString(PREF_UPDATE_PERIOD, "30");
        try {
            publishPeriodSeconds = Math.max(1, Integer.parseInt(periodString));
        } catch (NumberFormatException ex) {
            publishPeriodSeconds = 30;
        }

        selectedMnemonics = new HashSet<>(
                RemoteTelemetrySelection.load(preferences, LinkService.get().values()));

        return true;
    }

    private void publishSnapshotSafely(RemoteTelemetryTopics topics) {
        if (!isCurrent(topics)) {
            return;
        }
        try {
            Map<String, String> readings = topics.readings();
            Set<String> gone = topics.toClear(readings);
            if (readings.isEmpty() && gone.isEmpty()) {
                return;
            }

            boolean success = publishSnapshot(topics, readings, gone);
            if (success) {
                recordRunStatus(topics, STATUS_SUCCESS, appContext.getString(R.string.remote_telemetry_status_publish_success));
            }
        } catch (Exception ex) {
            Log.e(TAG, "Remote Telemetry publish failed", ex);
            recordRunStatus(topics, STATUS_FAILURE, summarizeException(ex));
        }
    }

    /** Sends the readings, and an empty retained message to each topic whose value went away. */
    private boolean publishSnapshot(RemoteTelemetryTopics topics, Map<String, String> readings, Set<String> gone) {
        Mqtt3BlockingClient client = buildClient(topics);
        if (client == null) {
            recordRunStatus(topics, STATUS_FAILURE, appContext.getString(R.string.remote_telemetry_status_error_client));
            return false;
        }

        boolean connected = false;
        final boolean[] hadFailure = {false};
        try {
            Mqtt3ConnectBuilder.Send<?> connectBuilder = client.connectWith()
                .cleanSession(true);
            if (!isEmpty(username) || !isEmpty(password)) {
                connectBuilder.simpleAuth()
                    .username(username != null ? username : "")
                    .password(password != null ? password.getBytes(StandardCharsets.UTF_8) : new byte[0])
                    .applySimpleAuth();
            }
            connectBuilder.send();
            connected = true;

            MqttQos mqttQos = MqttQos.fromCode(qos);
            readings.forEach((topic, value) -> {
                if (retainMessages) {
                    topics.retaining(topic);
                }
                if (!send(topics, client, topic, value.getBytes(StandardCharsets.UTF_8), mqttQos, retainMessages)) {
                    hadFailure[0] = true;
                }
            });
            for (String topic : gone) {
                if (send(topics, client, topic, new byte[0], mqttQos, true)) {
                    topics.cleared(topic);
                } else {
                    hadFailure[0] = true;
                }
            }
        } catch (Exception ex) {
            Log.e(TAG, "Remote Telemetry publish failed", ex);
            recordRunStatus(topics, STATUS_FAILURE, summarizeException(ex));
            hadFailure[0] = true;
        } finally {
            if (connected) {
                try {
                    client.disconnect();
                } catch (Exception disconnectException) {
                    Log.w(TAG, "Failed to disconnect Remote Telemetry client", disconnectException);
                }
            }
        }

        if (hadFailure[0]) {
            return false;
        }
        return true;
    }

    /** Publishes one message; a failure is recorded as the status and returned as false. */
    private boolean send(RemoteTelemetryTopics topics, Mqtt3BlockingClient client, String topic, byte[] payload,
            MqttQos mqttQos, boolean retain) {
        try {
            client.publishWith()
                .topic(topic)
                .payload(payload)
                .qos(mqttQos)
                .retain(retain)
                .send();
            return true;
        } catch (Exception publishException) {
            Log.e(TAG, "Failed to publish Remote Telemetry topic", publishException);
            recordRunStatus(topics, STATUS_FAILURE, summarizeException(publishException));
            return false;
        }
    }

    private Mqtt3BlockingClient buildClient(RemoteTelemetryTopics topics) {
        try {
            MqttClientBuilder baseBuilder = MqttClient.builder()
                .identifier(clientId)
                .serverHost(host)
                .serverPort(port)
                // TLS only: telemetry can carry GPS position, so it never goes out in plaintext.
                .sslWithDefaultConfig();
            return baseBuilder.useMqttVersion3().buildBlocking();
        } catch (Exception ex) {
            Log.e(TAG, "Unable to create Remote Telemetry client", ex);
            recordRunStatus(topics, STATUS_FAILURE, summarizeException(ex));
            return null;
        }
    }

    private boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }

    private boolean isCurrent(RemoteTelemetryTopics run) {
        synchronized (runLock) {
            return run == currentRun;
        }
    }

    /** Records how a publication went, unless its run was stopped meanwhile. */
    private void recordRunStatus(RemoteTelemetryTopics run, String statusCode, String detail) {
        synchronized (runLock) {
            if (run == currentRun) {
                recordStatus(statusCode, detail);
            }
        }
    }

    private void recordStatus(String statusCode, String detail) {
        String safeStatus = statusCode != null ? statusCode : STATUS_IDLE;
        String safeDetail = detail != null ? detail : "";
        preferences.edit()
            .putString(PREF_LAST_STATUS_CODE, safeStatus)
            .putString(PREF_LAST_STATUS_MESSAGE, safeDetail)
            .putLong(PREF_LAST_STATUS_TIME, System.currentTimeMillis())
            .apply();
        dispatchStatus(safeStatus, safeDetail);
    }

    private String summarizeException(Exception ex) {
        if (ex == null) {
            return appContext.getString(R.string.remote_telemetry_status_error_unknown);
        }
        String message = ex.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return ex.getClass().getSimpleName();
        }
        return message;
    }

    private void dispatchStatus(String statusCode, String detail) {
        StatusListener listener = statusListener;
        if (listener == null) {
            return;
        }
        String safeDetail = detail != null ? detail : "";
        mainHandler.post(() -> {
            StatusListener current = statusListener;
            if (current != null) {
                current.onStatusChanged(statusCode, safeDetail);
            }
        });
    }

    public interface StatusListener {
        void onStatusChanged(String statusCode, String detail);
    }

    private volatile StatusListener statusListener;
}
