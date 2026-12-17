package com.obddroid.ui.picker;

import android.app.Activity;
import android.content.Intent;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.obddroid.R;
import com.obddroid.link.elm.ElmProtocol;

import java.util.ArrayList;
import java.util.List;

/**
 * The picker's per-tab settings: the preferred vehicle protocol for every tab, plus the
 * secure-first Bluetooth switch or the USB serial speed, and a shortcut to the system's
 * Bluetooth or Wi-Fi settings. Values go to {@link PickerSettings}.
 */
public final class AdapterSettingsDialog {

    private AdapterSettingsDialog() {
    }

    /** Protocol choices in protocol-number order: position n is {@code ATSP n} (0 = automatic). */
    static List<String> protocolLabels() {
        List<String> labels = new ArrayList<>();
        for (ElmProtocol p : ElmProtocol.values()) {
            labels.add(p.displayName());
        }
        return labels;
    }

    /** The speeds offered, with a saved speed that is not among them kept as the first entry. */
    static List<Integer> baudChoices(int saved) {
        List<Integer> out = new ArrayList<>();
        boolean known = false;
        for (int b : PickerSettings.BAUD_CHOICES) {
            known |= b == saved;
        }
        if (!known) {
            out.add(saved);
        }
        for (int b : PickerSettings.BAUD_CHOICES) {
            out.add(b);
        }
        return out;
    }

    /** Opens the dialog for a tab; {@code onSaved} runs after Save. */
    public static void show(final Activity activity, final PickerTab tab, final PickerSettings settings,
            final Runnable onSaved) {
        View form = activity.getLayoutInflater().inflate(R.layout.obddroid_picker_settings, null);

        final Spinner protocol = form.findViewById(R.id.picker_settings_protocol);
        List<String> protocols = protocolLabels();
        ArrayAdapter<String> protocolItems = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, protocols);
        protocolItems.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        protocol.setAdapter(protocolItems);
        protocol.setSelection(Math.min(settings.protocolNumber(), protocols.size() - 1));

        final CheckBox secure = form.findViewById(R.id.picker_settings_secure);
        secure.setVisibility(tab == PickerTab.BLUETOOTH ? View.VISIBLE : View.GONE);
        secure.setChecked(settings.secureBluetooth());

        final List<Integer> speeds = baudChoices(settings.baudRate());
        View baudGroup = form.findViewById(R.id.picker_settings_baud_group);
        final Spinner baud = form.findViewById(R.id.picker_settings_baud);
        baudGroup.setVisibility(tab == PickerTab.USB ? View.VISIBLE : View.GONE);
        ArrayAdapter<Integer> speedItems = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, speeds);
        speedItems.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        baud.setAdapter(speedItems);
        baud.setSelection(Math.max(0, speeds.indexOf(settings.baudRate())));

        TextView note = form.findViewById(R.id.picker_settings_note);
        Button system = form.findViewById(R.id.picker_settings_system);
        switch (tab) {
            case BLUETOOTH:
                note.setVisibility(View.GONE);
                system.setText(R.string.picker_settings_open_bluetooth);
                system.setOnClickListener(v -> activity.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
                break;
            case USB:
                note.setText(R.string.picker_settings_usb_note);
                system.setVisibility(View.GONE);
                break;
            case NETWORK:
                note.setText(R.string.picker_settings_network_note);
                system.setText(R.string.picker_settings_open_wifi);
                system.setOnClickListener(v -> activity.startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)));
                break;
        }

        int title = tab == PickerTab.BLUETOOTH ? R.string.picker_settings_title_bluetooth
                : tab == PickerTab.USB ? R.string.picker_settings_title_usb : R.string.picker_settings_title_network;
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(form)
                .setPositiveButton(R.string.picker_settings_save, (d, which) -> {
                    settings.setProtocolNumber(protocol.getSelectedItemPosition());
                    if (tab == PickerTab.BLUETOOTH) {
                        settings.setSecureBluetooth(secure.isChecked());
                    }
                    if (tab == PickerTab.USB) {
                        settings.setBaudRate(speeds.get(baud.getSelectedItemPosition()));
                    }
                    if (onSaved != null) {
                        onSaved.run();
                    }
                })
                .setNegativeButton(android.R.string.cancel, (d, which) -> d.dismiss())
                .show();
    }
}
