package com.obddroid.ui.activities;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.obddroid.R;
import com.obddroid.ui.picker.AdapterPickerController;
import com.obddroid.ui.picker.AdapterSettingsDialog;
import com.obddroid.ui.picker.AndroidDeviceSource;
import com.obddroid.ui.picker.AndroidUsbAccess;
import com.obddroid.ui.picker.PickerRequest;
import com.obddroid.ui.picker.PickerResult;
import com.obddroid.ui.picker.PickerRow;
import com.obddroid.ui.picker.PickerRowAdapter;
import com.obddroid.ui.picker.PickerSettings;
import com.obddroid.ui.picker.PickerTab;
import com.obddroid.utils.PermissionManager;
import com.obddroid.utils.SnackbarHelper;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Chooses the adapter to connect to (ui-spec 3.7): paired Bluetooth adapters, attached USB
 * serial adapters, a Wi-Fi adapter by address and port, or the demo source. The logic lives
 * in {@link AdapterPickerController}; this class draws it and talks to Android.
 *
 * <p>Started for a result by the main screen, with the extras of a {@link PickerRequest} when
 * it should start on another tab than Bluetooth or choose a plugged-in USB adapter. The result
 * carries the extras named in {@link PickerResult}; a USB result also leaves the driver port in
 * {@link #selectedUsbPort}.
 */
public class UnifiedAdapterSelectionActivity extends AppCompatActivity implements AdapterPickerController.Host {

    public static final String EXTRA_ADAPTER_TYPE = PickerResult.EXTRA_ADAPTER_TYPE;
    public static final String EXTRA_DEVICE_ADDRESS = PickerResult.EXTRA_DEVICE_ADDRESS;
    public static final String EXTRA_NETWORK_IP = PickerResult.EXTRA_NETWORK_IP;
    public static final String EXTRA_NETWORK_PORT = PickerResult.EXTRA_NETWORK_PORT;
    public static final String EXTRA_USB_PORT = PickerResult.EXTRA_USB_PORT;

    /** The USB port chosen last; the main screen opens it after a USB result. */
    public static UsbSerialPort selectedUsbPort;

    /** How often the USB list is read again while its tab is on screen. */
    private static final long USB_RESCAN_MS = 4000L;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService usbScanner = Executors.newSingleThreadExecutor();

    private PickerSettings settings;
    private AndroidDeviceSource devices;
    private AndroidUsbAccess usbAccess;
    private AdapterPickerController picker;
    private PickerRowAdapter rows;

    private View listPanel;
    private View networkPanel;
    private View usbBar;
    private TextView usbSummary;
    private View emptyPanel;
    private TextView emptyText;
    private Button emptyAction;
    private EditText hostField;
    private EditText portField;

    private boolean resumed;
    private final Runnable usbRescan = new Runnable() {
        @Override
        public void run() {
            if (resumed && picker.tab() == PickerTab.USB) {
                picker.refreshUsb();
                ui.postDelayed(this, USB_RESCAN_MS);
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        setTheme(R.style.ObdDroidPickerTheme);
        super.onCreate(state);
        settings = PickerSettings.over(PreferenceManager.getDefaultSharedPreferences(this));
        applyImmersive(settings.immersive());
        setContentView(R.layout.obddroid_adapter_picker);
        // the result stays RESULT_CANCELED (the default) until deliver() runs

        devices = new AndroidDeviceSource(this);
        usbAccess = new AndroidUsbAccess(this);
        picker = new AdapterPickerController(this, devices, usbAccess, settings, usbScanner, ui::post);

        Intent asked = getIntent();
        PickerRequest request = PickerRequest.fromExtras(
                asked != null ? asked.getStringExtra(PickerRequest.EXTRA_START_TAB) : null,
                asked != null ? asked.getStringExtra(PickerRequest.EXTRA_CHOOSE_USB) : null,
                state != null);
        PickerTab start = request.tab();

        bindViews();
        TabLayout tabs = findViewById(R.id.picker_tabs);
        tabs.addTab(tabs.newTab().setText(R.string.picker_tab_bluetooth).setTag(PickerTab.BLUETOOTH),
                start == PickerTab.BLUETOOTH);
        tabs.addTab(tabs.newTab().setText(R.string.picker_tab_usb).setTag(PickerTab.USB),
                start == PickerTab.USB);
        tabs.addTab(tabs.newTab().setText(R.string.picker_tab_network).setTag(PickerTab.NETWORK),
                start == PickerTab.NETWORK);
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab t) {
                openTab((PickerTab) t.getTag());
            }

            @Override
            public void onTabUnselected(TabLayout.Tab t) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab t) {
                openTab((PickerTab) t.getTag());
            }
        });
        // The tab strip already shows the starting tab; the listener above was not there to hear it.
        drawTab(start);
        picker.open(request);
    }

    /** Hides the system bars when the immersive setting is on; a swipe shows them briefly. */
    private void applyImmersive(boolean on) {
        if (!on) {
            return;
        }
        WindowInsetsControllerCompat bars = new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsetsCompat.Type.systemBars());
    }

    private void bindViews() {
        listPanel = findViewById(R.id.picker_list_panel);
        networkPanel = findViewById(R.id.picker_network_panel);
        usbBar = findViewById(R.id.picker_usb_bar);
        usbSummary = findViewById(R.id.picker_usb_summary);
        emptyPanel = findViewById(R.id.picker_empty);
        emptyText = findViewById(R.id.picker_empty_text);
        emptyAction = findViewById(R.id.picker_empty_action);
        hostField = findViewById(R.id.picker_network_host);
        portField = findViewById(R.id.picker_network_port);

        rows = new PickerRowAdapter(this::onRowTapped);
        RecyclerView list = findViewById(R.id.picker_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(rows);

        ImageButton demo = findViewById(R.id.picker_demo);
        demo.setOnClickListener(v -> picker.chooseDemo());
        ImageButton adapterSettings = findViewById(R.id.picker_settings);
        adapterSettings.setOnClickListener(v -> AdapterSettingsDialog.show(this, picker.tab(), settings,
                () -> SnackbarHelper.showSuccess(this, getString(R.string.picker_settings_saved), SnackbarHelper.Duration.SHORT)));
        ImageButton refresh = findViewById(R.id.picker_usb_refresh);
        refresh.setOnClickListener(v -> picker.refreshUsb());
        Button connect = findViewById(R.id.picker_network_connect);
        connect.setOnClickListener(v -> picker.connectNetwork(hostField.getText().toString(), portField.getText().toString()));
    }

    /** Shows the panels of a tab, with its list still empty. */
    private void drawTab(PickerTab tab) {
        boolean network = tab == PickerTab.NETWORK;
        listPanel.setVisibility(network ? View.GONE : View.VISIBLE);
        networkPanel.setVisibility(network ? View.VISIBLE : View.GONE);
        usbBar.setVisibility(tab == PickerTab.USB ? View.VISIBLE : View.GONE);
        emptyPanel.setVisibility(View.GONE);
        rows.submit(Collections.<PickerRow>emptyList());
    }

    private void openTab(PickerTab tab) {
        drawTab(tab);
        ui.removeCallbacks(usbRescan);
        picker.show(tab);
        if (tab == PickerTab.USB && resumed) {
            ui.postDelayed(usbRescan, USB_RESCAN_MS);
        }
    }

    private void onRowTapped(PickerRow row) {
        if (row.tab() == PickerTab.USB) {
            picker.chooseUsb(row.key());
        } else {
            showBluetoothDetails(row);
        }
    }

    /** The paired adapter's details, its nickname, and Connect. */
    private void showBluetoothDetails(final PickerRow row) {
        View sheet = getLayoutInflater().inflate(R.layout.obddroid_picker_details, null);
        TextView name = sheet.findViewById(R.id.picker_details_name);
        TextView reported = sheet.findViewById(R.id.picker_details_reported);
        TextView kind = sheet.findViewById(R.id.picker_details_kind);
        TextView address = sheet.findViewById(R.id.picker_details_address);
        TextView status = sheet.findViewById(R.id.picker_details_status);
        final EditText nickname = sheet.findViewById(R.id.picker_details_nickname);

        name.setText(row.title() != null ? row.title() : getString(R.string.picker_unknown_device));
        reported.setVisibility(row.hasNickname() ? View.VISIBLE : View.GONE);
        reported.setText(getString(R.string.picker_details_reported_name, row.reportedName()));
        kind.setText(row.likelyObd() ? R.string.picker_kind_obd : R.string.picker_kind_bluetooth);
        address.setText(getString(R.string.picker_details_address, row.key()));
        status.setText(row.recent() ? R.string.picker_badge_recent : R.string.picker_details_ready);
        nickname.setText(row.hasNickname() ? row.title() : "");

        AlertDialog.Builder details = new AlertDialog.Builder(this);
        details.setView(sheet)
                .setPositiveButton(R.string.picker_details_connect, (d, w) -> {
                    keepNickname(row, nickname.getText().toString());
                    devices.stopDiscovery();
                    picker.chooseBluetooth(row.key());
                })
                .setNeutralButton(R.string.picker_details_save_name,
                        (d, w) -> picker.rename(row.key(), nickname.getText().toString()))
                .setNegativeButton(android.R.string.cancel, (d, w) -> d.dismiss())
                .show();
    }

    private void keepNickname(PickerRow row, String typed) {
        String before = row.hasNickname() ? row.title() : "";
        if (!typed.trim().equals(before)) {
            settings.setNickname(row.key(), typed);
        }
    }

    // ---- AdapterPickerController.Host ------------------------------------------------------

    @Override
    public boolean hasBluetoothPermission() {
        return PermissionManager.hasBluetoothPermissions(this);
    }

    @Override
    public void requestBluetoothPermission() {
        PermissionManager.requestBluetoothPermissions(UnifiedAdapterSelectionActivity.this);
    }

    @Override
    public void showRows(PickerTab tab, List<PickerRow> list) {
        if (tab == picker.tab()) {
            rows.submit(list);
        }
    }

    @Override
    public void showEmpty(PickerTab tab, AdapterPickerController.Empty reason) {
        if (tab != picker.tab()) {
            return;
        }
        if (reason == null) {
            emptyPanel.setVisibility(View.GONE);
            return;
        }
        emptyPanel.setVisibility(View.VISIBLE);
        emptyAction.setVisibility(View.VISIBLE);
        switch (reason) {
            case NO_PERMISSION:
                emptyText.setText(R.string.picker_empty_no_permission);
                emptyAction.setText(R.string.picker_action_grant);
                emptyAction.setOnClickListener(v -> grantAgain());
                break;
            case BLUETOOTH_OFF:
                emptyText.setText(R.string.picker_empty_bluetooth_off);
                emptyAction.setText(R.string.picker_action_bluetooth_settings);
                emptyAction.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
                break;
            case NONE_PAIRED:
                emptyText.setText(R.string.picker_empty_none_paired);
                emptyAction.setText(R.string.picker_action_bluetooth_settings);
                emptyAction.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
                break;
            case NO_USB:
                emptyText.setText(R.string.picker_empty_no_usb);
                emptyAction.setText(R.string.picker_action_refresh);
                emptyAction.setOnClickListener(v -> picker.refreshUsb());
                break;
        }
    }

    /** Asks again, or sends the user to the app's system settings once Android stops asking. */
    private void grantAgain() {
        if (PermissionManager.isBluetoothPermissionPermanentlyDenied(this)) {
            PermissionManager.showSettingsDialog(this, getString(R.string.picker_permission_settings_message));
        } else {
            picker.askBluetoothPermission();
        }
    }

    @Override
    public void showUsbSummary(int attached, int usable) {
        usbSummary.setText(getResources().getQuantityString(
                R.plurals.picker_usb_summary, attached, attached, usable));
    }

    @Override
    public void showNetwork(String host, int port) {
        hostField.setText(host);
        portField.setText(String.valueOf(port));
    }

    @Override
    public void showNotice(AdapterPickerController.Notice notice) {
        int text;
        switch (notice) {
            case BLUETOOTH_PERMISSION_REFUSED:
                text = R.string.picker_notice_bluetooth_refused;
                break;
            case USB_PERMISSION_REFUSED:
                text = R.string.picker_notice_usb_refused;
                break;
            case USB_NOT_SERIAL:
                text = R.string.picker_notice_usb_not_serial;
                break;
            case USB_GONE:
                text = R.string.picker_notice_usb_gone;
                break;
            case HOST_MISSING:
                text = R.string.picker_notice_host_missing;
                break;
            default:
                text = R.string.picker_notice_port_invalid;
                break;
        }
        SnackbarHelper.showWarning(this, getString(text), SnackbarHelper.Duration.LONG);
    }

    @Override
    public void deliver(PickerResult result) {
        Intent data = new Intent();
        for (Map.Entry<String, Object> e : result.extras().entrySet()) {
            Object v = e.getValue();
            if (v instanceof Integer) {
                data.putExtra(e.getKey(), (int) (Integer) v);
            } else {
                data.putExtra(e.getKey(), String.valueOf(v));
            }
        }
        if (result.usbPort() instanceof UsbSerialPort) {
            selectedUsbPort = (UsbSerialPort) result.usbPort();
        }
        setResult(RESULT_OK, data);
        finish();
    }

    // ---- Lifecycle -------------------------------------------------------------------------

    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] asked, @NonNull int[] results) {
        super.onRequestPermissionsResult(code, asked, results);
        boolean bluetoothAnswer = code == PermissionManager.PERMISSION_REQUEST_BLUETOOTH;
        if (bluetoothAnswer) {
            picker.onBluetoothPermission(PermissionManager.handlePermissionResult(code, asked, results));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // Bluetooth may have been switched on, an adapter paired or plugged in, or the
        // permission granted while the picker was in the background
        picker.resume();
        ui.removeCallbacks(usbRescan);
        if (picker.tab() == PickerTab.USB) {
            ui.postDelayed(usbRescan, USB_RESCAN_MS);
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        ui.removeCallbacks(usbRescan);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        usbAccess.close();
        usbScanner.shutdownNow();
        super.onDestroy();
    }
}
