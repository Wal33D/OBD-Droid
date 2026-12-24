package com.obddroid.ui.settings;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.MultiSelectListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.features.copilot.data.AgentThreadManager;
import com.obddroid.features.copilot.ui.ThreadManagerActivity;
import com.obddroid.ui.settings.SettingDefinition.Choice;
import com.obddroid.ui.settings.SettingDefinition.Kind;
import com.obddroid.ui.settings.SettingDefinition.Section;
import com.obddroid.utils.SecurePreferences;

import java.text.DateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The entries of the settings screen, built from {@link SettingsCatalog}. The rules live in
 * {@link SettingsController}; this class only turns them into preferences and back. A build
 * without CoPilot gets the catalog without the CoPilot and AI sections.
 */
public class AppSettingsFragment extends PreferenceFragmentCompat implements PreferenceValues.Listener {

    private static final Logger log = Logger.getLogger(AppSettingsFragment.class.getName());

    private PreferenceValues prefs;
    private SettingsController controller;
    private final SettingsController.ValueChoicesSource valueChoices =
            () -> ValueChoices.of(LinkService.get().values());

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        Context ctx = getPreferenceManager().getContext();
        Context app = ctx.getApplicationContext();
        prefs = new SharedPreferenceValues(getPreferenceManager().getSharedPreferences());
        SettingsTexts texts = new SettingsTexts() {
            @Override
            public String get(int resId, Object... args) {
                return args.length == 0 ? app.getString(resId) : app.getString(resId, args);
            }

            @Override
            public String plural(int resId, int count, Object... args) {
                return app.getResources().getQuantityString(resId, count, args);
            }

            @Override
            public String time(long epochMillis) {
                return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(epochMillis));
            }
        };
        controller = new SettingsController(SettingsCatalog.forBuild(CoPilotFeature.isBuilt()), prefs,
                new SecurePreferencesSecretStore(new SecurePreferences(app)), texts, valueChoices);

        PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(ctx);
        Section section = null;
        PreferenceCategory category = null;
        for (SettingDefinition d : controller.definitions()) {
            if (d.section() != section) {
                section = d.section();
                category = new PreferenceCategory(ctx);
                category.setKey("appset_section_" + section.name().toLowerCase(Locale.ROOT));
                category.setTitle(SettingsCatalog.sectionTitle(section));
                int note = SettingsCatalog.sectionNote(section);
                if (note != 0) {
                    category.setSummary(note);
                }
                category.setIconSpaceReserved(false);
                screen.addPreference(category);
            }
            category.addPreference(create(ctx, d));
        }
        setPreferenceScreen(screen);
        refreshAll();
    }

    @Override
    public void onResume() {
        super.onResume();
        prefs.addListener(this);
        refreshAll();
    }

    @Override
    public void onPause() {
        prefs.removeListener(this);
        super.onPause();
    }

    @Override
    public void onPreferenceChanged(String key) {
        SettingDefinition d = controller.find(key);
        if (d != null) {
            refresh(d);
        }
        for (SettingDefinition dependent : controller.dependents(key)) {
            refresh(dependent);
        }
        if (key.equals(SettingKeys.REMOTE_LAST_STATUS_CODE) || key.equals(SettingKeys.REMOTE_LAST_STATUS_MESSAGE)
                || key.equals(SettingKeys.REMOTE_LAST_STATUS_TIME)) {
            refresh(controller.find(SettingKeys.REMOTE_STATUS));
        }
        if (SettingKeys.IMMERSIVE_MODE.equals(key) && getActivity() instanceof AppSettingsActivity) {
            ((AppSettingsActivity) getActivity()).applyImmersive(prefs.getBoolean(key, false));
        }
    }

    // ---- building ------------------------------------------------------------------------

    private Preference create(Context ctx, SettingDefinition d) {
        Preference p;
        switch (d.kind()) {
            case SWITCH:
                p = new SwitchPreferenceCompat(ctx);
                p.setDefaultValue(d.defaultValue());
                break;
            case TEXT:
            case NUMBER:
            case MULTILINE_TEXT:
                p = textPreference(ctx, d);
                break;
            case SECRET:
                p = secretPreference(ctx, d);
                break;
            case SINGLE_CHOICE: {
                ListPreference list = new ListPreference(ctx);
                list.setEntries(labels(d.choices()));
                list.setEntryValues(d.choiceValues().toArray(new String[0]));
                list.setDialogTitle(d.titleRes());
                list.setDefaultValue(d.defaultValue());
                p = list;
                break;
            }
            case MULTI_CHOICE: {
                MultiSelectListPreference multi = new MultiSelectListPreference(ctx);
                multi.setEntries(labels(d.choices()));
                multi.setEntryValues(d.choiceValues().toArray(new String[0]));
                multi.setDialogTitle(d.titleRes());
                multi.setDefaultValue(d.defaultValue());
                p = multi;
                break;
            }
            case VALUE_LIST:
                p = valueListPreference(ctx, d);
                break;
            case OPEN:
                p = new Preference(ctx);
                p.setPersistent(false);
                p.setOnPreferenceClickListener(pref -> {
                    open(d.key());
                    return true;
                });
                break;
            case ACTION:
                p = new Preference(ctx);
                p.setPersistent(false);
                p.setOnPreferenceClickListener(pref -> {
                    controller.deleteAllConversations(this::confirmDeleteAll, this::deleteAllConversations);
                    return true;
                });
                break;
            case STATUS:
            case NOTE:
            default:
                p = new Preference(ctx);
                p.setPersistent(false);
                p.setSelectable(false);
                break;
        }
        p.setKey(d.key());
        p.setTitle(d.titleRes());
        p.setIconSpaceReserved(false);
        p.setSingleLineTitle(false);
        return p;
    }

    private Preference textPreference(Context ctx, SettingDefinition d) {
        EditTextPreference text = new EditTextPreference(ctx);
        text.setDialogTitle(d.titleRes());
        if (d.defaultValue() != null) {
            text.setDefaultValue(d.defaultValue());
        }
        text.setOnBindEditTextListener(edit -> {
            if (d.kind() == Kind.NUMBER) {
                edit.setInputType(InputType.TYPE_CLASS_NUMBER);
            } else if (d.kind() == Kind.MULTILINE_TEXT) {
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
                edit.setSingleLine(false);
                edit.setMinLines(3);
            } else {
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                edit.setSingleLine(true);
            }
            edit.setSelection(edit.getText().length());
        });
        if (d.kind() == Kind.NUMBER) {
            text.setOnPreferenceChangeListener((pref, value) -> {
                if (SettingsController.acceptsNumber(d, (String) value)) {
                    return true;
                }
                toast(getString(R.string.appset_number_rejected, d.minNumber(), d.maxNumber()));
                return false;
            });
        }
        return text;
    }

    private Preference secretPreference(Context ctx, SettingDefinition d) {
        EditTextPreference secret = new EditTextPreference(ctx);
        secret.setPersistent(false);
        secret.setDialogTitle(d.titleRes());
        secret.setDialogMessage(R.string.appset_secret_dialog_message);
        secret.setOnBindEditTextListener(edit -> {
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            edit.setSingleLine(true);
            edit.setText("");
        });
        secret.setOnPreferenceChangeListener((pref, value) -> {
            String typed = (String) value;
            controller.setSecret(d.key(), typed);
            toast(getString(typed == null || typed.trim().isEmpty()
                    ? R.string.appset_secret_removed : R.string.appset_secret_saved));
            refresh(d);
            return false; // never kept in the preference, so never shown back
        });
        return secret;
    }

    private Preference valueListPreference(Context ctx, SettingDefinition d) {
        MultiSelectListPreference values = new MultiSelectListPreference(ctx);
        values.setPersistent(false); // saved by the controller, which keeps "all" as no saved key
        values.setDialogTitle(d.titleRes());
        values.setOnPreferenceChangeListener((pref, chosen) -> {
            @SuppressWarnings("unchecked")
            Set<String> set = (Set<String>) chosen;
            boolean savedAsTicked = controller.saveSelectedValues(d.key(), set);
            // Sets the list and its summary from what was saved. Returning true would put the
            // user's ticks over that, and no tick is saved as every value.
            refresh(d);
            return savedAsTicked;
        });
        return values;
    }

    private CharSequence[] labels(List<Choice> choices) {
        CharSequence[] out = new CharSequence[choices.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = controller.label(choices.get(i));
        }
        return out;
    }

    // ---- refreshing ----------------------------------------------------------------------

    private void refreshAll() {
        for (SettingDefinition d : controller.definitions()) {
            refresh(d);
        }
    }

    private void refresh(SettingDefinition d) {
        if (d == null) {
            return;
        }
        Preference p = findPreference(d.key());
        if (p == null) {
            return;
        }
        if (d.kind() == Kind.VALUE_LIST) {
            ValueChoices choices = valueChoices.get();
            MultiSelectListPreference list = (MultiSelectListPreference) p;
            CharSequence[] entries = new CharSequence[choices.choices().size()];
            CharSequence[] keys = new CharSequence[entries.length];
            for (int i = 0; i < entries.length; i++) {
                entries[i] = choices.choices().get(i).label();
                keys[i] = choices.choices().get(i).key();
            }
            list.setEntries(entries);
            list.setEntryValues(keys);
            list.setValues(new HashSet<>(controller.selectedValues(d.key())));
        }
        String summary = controller.summary(d);
        // ListPreference still runs its summary through String.format, so a literal % is doubled.
        p.setSummary(p instanceof ListPreference ? summary.replace("%", "%%") : summary);
        p.setEnabled(controller.isEnabled(d));
    }

    // ---- actions -------------------------------------------------------------------------

    private void open(String key) {
        if (SettingKeys.COPILOT_HISTORY.equals(key)) {
            startActivity(new Intent(requireContext(), ThreadManagerActivity.class));
        } else if (SettingKeys.AI_API_KEY_HELP.equals(key)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.appset_ai_key_help_url))));
            } catch (ActivityNotFoundException e) {
                toast(getString(R.string.appset_ai_key_help_url));
            }
        }
    }

    private void confirmDeleteAll(Runnable onConfirm) {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.appset_copilot_delete_confirm_title)
                .setMessage(R.string.appset_copilot_delete_confirm_message)
                .setPositiveButton(R.string.appset_copilot_delete_confirm_yes, (dialog, which) -> onConfirm.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteAllConversations() {
        Context app = requireContext().getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                boolean allDeleted = new AgentThreadManager(app).deleteAllThreads();
                int message = allDeleted ? R.string.appset_copilot_deleted : R.string.appset_copilot_delete_incomplete;
                main.post(() -> Toast.makeText(app, message, Toast.LENGTH_LONG).show());
            } catch (RuntimeException e) {
                log.log(Level.WARNING, "deleting CoPilot conversations failed", e);
            }
        }, "settings-delete-conversations").start();
    }

    private void toast(String text) {
        Context ctx = getContext();
        if (ctx != null) {
            Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show();
        }
    }
}
