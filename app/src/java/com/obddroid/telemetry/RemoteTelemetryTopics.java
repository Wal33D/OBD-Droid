package com.obddroid.services.telemetry;

import com.obddroid.connection.LiveValues;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What Remote Telemetry sends in one period, for one run of sharing: a reading for every shared
 * value the {@link ValueStore} has now, and the retained topics to clear because their value went
 * away (docs/telemetry-and-history.md, "Remote Telemetry topics"). Sends nothing itself.
 *
 * <p>Not thread-safe; the publisher thread owns it.
 */
final class RemoteTelemetryTopics {

    private final ValueStore store;
    private final String prefix;
    private final Set<String> selected;
    /** Topics that may hold a retained reading this run sent. */
    private final Set<String> retained = new LinkedHashSet<>();

    /**
     * @param prefix   what every topic starts with
     * @param selected the values to share, as {@link RemoteTelemetrySelection#isShared} reads them
     */
    RemoteTelemetryTopics(ValueStore store, String prefix, Set<String> selected) {
        this.store = store;
        this.prefix = prefix;
        this.selected = selected;
    }

    /**
     * The payload of each topic to publish now. A value that is unavailable, was dropped or went
     * with its vehicle is not in it. Of several readings with one topic, such as one PID from two
     * ECUs, the newest counts.
     */
    Map<String, String> readings() {
        Map<String, String> payloads = new LinkedHashMap<>();
        Map<String, Long> times = new HashMap<>();
        for (DecodedValue value : LiveValues.shown(store)) {
            if (!value.hasNumber() && value.text() == null) {
                continue;
            }
            if (store.isUnavailable(value.service(), value.pid())) {
                continue;
            }
            ValueKey key = ValueKey.of(value);
            String mnemonic = mnemonic(key);
            if (!RemoteTelemetrySelection.isShared(selected, mnemonic, key)) {
                continue;
            }
            String topic = prefix + sanitize(mnemonic);
            long at = store.timestamp(key);
            Long other = times.get(topic);
            if (other == null || at >= other) {
                payloads.put(topic, value.hasNumber() ? String.valueOf(value.value()) : value.text());
                times.put(topic, at);
            }
        }
        return payloads;
    }

    /** The topics that may still hold a retained reading but have none in {@code readings}. */
    Set<String> toClear(Map<String, String> readings) {
        Set<String> gone = new LinkedHashSet<>(retained);
        gone.removeAll(readings.keySet());
        return gone;
    }

    /** A retained reading is about to be sent. Call before sending: a failed send may have arrived. */
    void retaining(String topic) {
        retained.add(topic);
    }

    /** The topic's retained reading was cleared. Not called after a failure, so it is tried again. */
    void cleared(String topic) {
        retained.remove(topic);
    }

    /** The value definition's mnemonic, else the field name. */
    private String mnemonic(ValueKey key) {
        ValueDefinition definition = store.definition(key.service(), key.pid(), key.field());
        String mnemonic = definition != null ? definition.mnemonic() : null;
        return mnemonic == null || mnemonic.isEmpty() ? key.field() : mnemonic;
    }

    private static String sanitize(String mnemonic) {
        String sanitized = mnemonic.replaceAll("[\\s]+", "_")
            .replaceAll("[^A-Za-z0-9_\\-]", "").toLowerCase(Locale.US);
        if (sanitized.isEmpty()) {
            sanitized = mnemonic.replace(' ', '_');
        }
        return sanitized;
    }
}
