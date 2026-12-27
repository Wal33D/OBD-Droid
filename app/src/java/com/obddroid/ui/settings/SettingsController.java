package com.obddroid.ui.settings;

import com.obddroid.R;
import com.obddroid.services.telemetry.RemoteTelemetryManager;
import com.obddroid.ui.settings.SettingDefinition.Choice;
import com.obddroid.ui.settings.SettingDefinition.Kind;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * The rules of the settings screen (docs/ui-spec.md 3.2), apart from the views: the summary of
 * each entry, which entries are enabled, how secrets are stored, how the value lists are read and
 * saved, and the confirmation before deleting conversations.
 */
public final class SettingsController {

    /** Asks the user before an action that cannot be undone. */
    public interface Confirmer {
        /** Shows the question; runs {@code onConfirm} only if the user agrees. */
        void confirm(Runnable onConfirm);
    }

    /** Supplies the value choices; read again each time, since registrations change. */
    public interface ValueChoicesSource {
        ValueChoices get();
    }

    private final List<SettingDefinition> definitions;
    private final PreferenceValues prefs;
    private final SecretStore secrets;
    private final SettingsTexts texts;
    private final ValueChoicesSource values;

    /**
     * @param definitions the entries of this build; where the phone has no working key store,
     *                    {@link SettingsCatalog#WEAK_SECRETS_NOTE} is shown above them
     */
    public SettingsController(List<SettingDefinition> definitions, PreferenceValues prefs, SecretStore secrets,
            SettingsTexts texts, ValueChoicesSource values) {
        this.definitions = secrets.isProtectedByKeystore() ? definitions : withWeakSecretsNote(definitions);
        this.prefs = prefs;
        this.secrets = secrets;
        this.texts = texts;
        this.values = values;
    }

    private static List<SettingDefinition> withWeakSecretsNote(List<SettingDefinition> definitions) {
        List<SettingDefinition> out = new ArrayList<>(definitions.size() + 1);
        out.add(SettingsCatalog.WEAK_SECRETS_NOTE);
        out.addAll(definitions);
        return out;
    }

    /** The entries to show, in screen order. */
    public List<SettingDefinition> definitions() {
        return definitions;
    }

    /** The entry with this key, or null. */
    public SettingDefinition find(String key) {
        for (SettingDefinition d : definitions) {
            if (d.key().equals(key)) {
                return d;
            }
        }
        return null;
    }

    // ---- summaries -----------------------------------------------------------------------

    /** The entry's summary: its current value, or "not set", and for some kinds a description. */
    public String summary(SettingDefinition d) {
        switch (d.kind()) {
            case SWITCH:
            case OPEN:
            case ACTION:
            case NOTE:
                return describe(d, null);
            case TEXT:
            case NUMBER: {
                String v = stringValue(d);
                return describe(d, v == null || v.trim().isEmpty() ? texts.get(R.string.appset_not_set) : v.trim());
            }
            case MULTILINE_TEXT:
                return describe(d, linesSummary(stringValue(d)));
            case SECRET:
                return texts.get(secretSummary(d.key()));
            case SINGLE_CHOICE: {
                String v = stringValue(d);
                Choice c = v == null ? null : d.choice(v);
                return describe(d, c != null ? label(c) : v == null || v.isEmpty() ? texts.get(R.string.appset_not_set) : v);
            }
            case MULTI_CHOICE:
                return describe(d, choicesSummary(d, setValue(d)));
            case VALUE_LIST:
                return describe(d, valuesSummary(d.key()));
            case STATUS:
                return remoteStatusSummary();
            default:
                return "";
        }
    }

    private int secretSummary(String key) {
        if (!secrets.isSet(key)) {
            return R.string.appset_secret_not_set;
        }
        return secrets.isProtectedByKeystore() ? R.string.appset_secret_set : R.string.appset_secret_set_weak;
    }

    /** The label of a choice. */
    public String label(Choice c) {
        return c.labelRes() != 0 ? texts.get(c.labelRes()) : c.literalLabel();
    }

    private String describe(SettingDefinition d, String value) {
        if (d.descriptionRes() == 0) {
            return value == null ? "" : value;
        }
        String description = texts.get(d.descriptionRes());
        return value == null ? description : texts.get(R.string.appset_described_value, value, description);
    }

    private String linesSummary(String text) {
        List<String> lines = lines(text);
        if (lines.isEmpty()) {
            return texts.get(R.string.appset_none);
        }
        return texts.plural(R.plurals.appset_lines, lines.size(), lines.size(), join(lines, "; "));
    }

    private String choicesSummary(SettingDefinition d, Set<String> chosen) {
        List<String> labels = new ArrayList<>();
        for (Choice c : d.choices()) {
            if (chosen.contains(c.value())) {
                labels.add(label(c));
            }
        }
        return labels.isEmpty() ? texts.get(R.string.appset_none) : join(labels, ", ");
    }

    private String valuesSummary(String key) {
        ValueChoices choices = values.get();
        Set<String> saved = savedSelection(key);
        if (choices.isAll(saved)) {
            return texts.get(R.string.appset_values_all);
        }
        int shown = choices.selection(saved).size();
        return texts.plural(R.plurals.appset_values_some, shown, shown, choices.allKeys().size());
    }

    private String remoteStatusSummary() {
        long at = prefs.getLong(SettingKeys.REMOTE_LAST_STATUS_TIME, 0L);
        if (at <= 0) {
            return texts.get(R.string.appset_remote_status_never);
        }
        String code = prefs.getString(SettingKeys.REMOTE_LAST_STATUS_CODE, RemoteTelemetryManager.STATUS_IDLE);
        String message = prefs.getString(SettingKeys.REMOTE_LAST_STATUS_MESSAGE, "");
        String what = texts.get(statusLabel(code));
        String when = texts.time(at);
        if (message == null || message.trim().isEmpty()) {
            return texts.get(R.string.appset_remote_status_line, what, when);
        }
        return texts.get(R.string.appset_remote_status_line_message, what, when, message.trim());
    }

    private static int statusLabel(String code) {
        if (RemoteTelemetryManager.STATUS_SUCCESS.equals(code)) {
            return R.string.appset_remote_status_success;
        }
        if (RemoteTelemetryManager.STATUS_FAILURE.equals(code)) {
            return R.string.appset_remote_status_failure;
        }
        if (RemoteTelemetryManager.STATUS_STOPPED.equals(code)) {
            return R.string.appset_remote_status_stopped;
        }
        return R.string.appset_remote_status_idle;
    }

    // ---- values --------------------------------------------------------------------------

    /** The stored string, or the default. */
    public String stringValue(SettingDefinition d) {
        Object def = d.defaultValue();
        return prefs.getString(d.key(), def instanceof String ? (String) def : null);
    }

    /** The stored switch state, or the default. */
    public boolean booleanValue(SettingDefinition d) {
        Object def = d.defaultValue();
        return prefs.getBoolean(d.key(), def instanceof Boolean && (Boolean) def);
    }

    /** The stored set of a multiple choice entry, or the default. */
    @SuppressWarnings("unchecked")
    public Set<String> setValue(SettingDefinition d) {
        Object def = d.defaultValue();
        Set<String> fallback = def instanceof Set ? (Set<String>) def : java.util.Collections.<String>emptySet();
        Set<String> v = prefs.getStringSet(d.key(), fallback);
        return v != null ? v : fallback;
    }

    /**
     * Whether a whole number typed into a {@link Kind#NUMBER} entry is accepted: digits only,
     * within the entry's range.
     */
    public static boolean acceptsNumber(SettingDefinition d, String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        if (t.isEmpty() || t.length() > 9) {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) < '0' || t.charAt(i) > '9') {
                return false;
            }
        }
        int n = Integer.parseInt(t);
        return n >= d.minNumber() && n <= d.maxNumber();
    }

    // ---- enabled -------------------------------------------------------------------------

    /** False while the switch this entry depends on is off; the entry is then shown disabled. */
    public boolean isEnabled(SettingDefinition d) {
        if (d.dependsOn() == null) {
            return true;
        }
        SettingDefinition parent = find(d.dependsOn());
        return parent != null ? booleanValue(parent) : prefs.getBoolean(d.dependsOn(), false);
    }

    /** The entries whose enabled state follows the switch with this key. */
    public List<SettingDefinition> dependents(String key) {
        List<SettingDefinition> out = new ArrayList<>();
        for (SettingDefinition d : definitions) {
            if (key.equals(d.dependsOn())) {
                out.add(d);
            }
        }
        return out;
    }

    // ---- secrets -------------------------------------------------------------------------

    /**
     * Stores a secret typed by the user in the secret store, or removes it when the text is
     * empty. Any plain copy under the same key in the default preferences is then removed. When
     * the secret could not be saved, that copy stays: it may be the only one.
     *
     * @param tell shows the user the string resource that says what happened; called once
     */
    public void setSecret(String key, String value, IntConsumer tell) {
        tell.accept(storeSecret(key, value));
    }

    private int storeSecret(String key, String value) {
        boolean remove = value == null || value.trim().isEmpty();
        if (remove) {
            secrets.clear(key);
        } else if (!secrets.set(key, SettingKeys.OPENAI_API_KEY.equals(key) ? value.trim() : value)) {
            return R.string.appset_secret_not_saved;
        }
        if (prefs.contains(key)) {
            prefs.remove(key);
        }
        if (remove) {
            return R.string.appset_secret_removed;
        }
        return secrets.isProtectedByKeystore() ? R.string.appset_secret_saved : R.string.appset_secret_saved_weak;
    }

    // ---- value lists ---------------------------------------------------------------------

    /** The saved selection of a value list, or null when none is saved. */
    public Set<String> savedSelection(String key) {
        return prefs.contains(key) ? prefs.getStringSet(key, null) : null;
    }

    /** The values chosen in a value list; all of them when nothing is saved. */
    public Set<String> selectedValues(String key) {
        return values.get().selection(savedSelection(key));
    }

    /**
     * Saves the user's choice in a value list; choosing every value, or none, removes the saved
     * key, and both mean every value.
     *
     * @return true when the values the user ticked are the selection now in force; false when
     *         they are not (no tick is saved as every value), so the list has to show
     *         {@link #selectedValues} and not the ticks the user left
     */
    public boolean saveSelectedValues(String key, Set<String> chosen) {
        Set<String> saved = values.get().toSaved(chosen, savedSelection(key));
        if (saved == null) {
            prefs.remove(key);
        } else {
            prefs.putStringSet(key, saved);
        }
        return selectedValues(key).equals(chosen);
    }

    // ---- actions -------------------------------------------------------------------------

    /** Asks first; deletes all CoPilot conversations only if the user agrees. */
    public void deleteAllConversations(Confirmer confirmer, Runnable delete) {
        confirmer.confirm(delete);
    }

    // ---- helpers -------------------------------------------------------------------------

    /** The non-empty, trimmed lines of a text. */
    static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String line : text.split("\\r?\\n|\\r")) {
            String t = line.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static String join(List<String> parts, String separator) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) {
                sb.append(separator);
            }
            sb.append(p);
        }
        return sb.toString();
    }
}
