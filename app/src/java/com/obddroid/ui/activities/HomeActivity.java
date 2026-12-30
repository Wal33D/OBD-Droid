package com.obddroid.ui.activities;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.IntentCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.obddroid.R;
import com.obddroid.connection.ConnectionEnd;
import com.obddroid.connection.ConnectionMedium;
import com.obddroid.connection.ConnectionState;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.connection.VehicleStatus;
import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.features.vehiclehistory.data.VehicleHistoryConfig;
import com.obddroid.link.ObdError;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.adapters.RowUpdates;
import com.obddroid.ui.components.VehicleInfoFooter;
import com.obddroid.ui.helpers.SafetyNotices;
import com.obddroid.ui.helpers.StateCleanupDialog;
import com.obddroid.ui.model.OperatingMode;
import com.obddroid.ui.model.UiPreferences;
import com.obddroid.ui.picker.PickerRequest;
import com.obddroid.utils.HelpDialogUtils;
import com.obddroid.utils.SnackbarHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The main screen (docs/ui-spec.md 3.1): connection control in the toolbar, the grid of feature
 * cards, the vehicle footer, the connection overlay, and the Test Control view.
 * <p>
 * The activity only wires views to its controllers: {@link HomeConnector} (connect, disconnect,
 * reconnect), {@link HomeStatus} (the subtitle), {@link HomeTestControl}, {@link HomeResponses},
 * {@link HomeCards}, and the reused {@link MainMenuController}, {@link ConnectionOverlayController}
 * and {@link AutoReconnectCountdown}. The connection lives in {@link LinkService} and the screen's
 * knowledge of it in {@link HomeSession}, so a recreated screen keeps both.
 */
public class HomeActivity extends AppCompatActivity {

    private static final Logger log = Logger.getLogger("obddroid.home");

    /** The settings screen, started by name (ui-spec 3.2). */
    static final String SETTINGS_CLASS = "com.obddroid.ui.activities.SettingsActivity";

    private final HomeSession session = HomeSession.get();
    private SharedPreferences prefs;
    /** The app-wide link holder, taken once in onCreate. */
    private LinkService links;
    private HomeConnector connector;
    private MainMenuController menuController;
    private ConnectionOverlayController overlay;
    private AutoReconnectCountdown countdown;
    private HomeTestControl testControl;
    private VehicleInfoFooter footer;
    private TestRowAdapter testRows;
    private View cardsView;
    private RecyclerView testListView;
    private TextView testEmptyView;
    private ActivityResultLauncher<Intent> picker;
    private CharSequence statusText;

    private final OnBackPressedCallback leaveTestControl = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            testControl.leave();
        }
    };

    private final ObdLink.Listener linkListener = new ObdLink.Listener() {
        @Override
        public void onConnectionState(ConnectionState state) {
            onAdapterState(state);
        }

        @Override
        public void onDeviceName(String name) {
            connector.onDeviceName(name);
        }

        @Override
        public void onMessage(String text) {
            if (text != null && !text.isEmpty()) {
                SnackbarHelper.showInfo(HomeActivity.this, text);
            }
        }

        @Override
        public void onStatus(String status) {
            onVehicleStatus(VehicleStatus.of(status));
        }
    };

    private final HomeResponses.Screen responseScreen = new HomeResponses.Screen() {
        @Override
        public void vinUnavailable() {
            VehicleManager vm = VehicleManager.getInstance();
            if (vm != null) {
                vm.handleVINTimeout();
            }
        }

        @Override
        public void testControlUnsupported() {
            SnackbarHelper.showWarning(HomeActivity.this, getString(R.string.home_test_control_unsupported));
        }

        @Override
        public void showRefusal(int nrc) {
            SnackbarHelper.showWarning(HomeActivity.this,
                    getString(R.string.home_request_refused, String.format(Locale.ROOT, "%02X", nrc)));
        }

        @Override
        public void showError(ObdError error) {
            SnackbarHelper.showWarning(HomeActivity.this,
                    getString(R.string.home_request_failed, error != null ? error.name() : "?"));
        }
    };

    private final HomeTestControl.Screen testScreen = new HomeTestControl.Screen() {
        @Override
        public void showGrid() {
            leaveTestControl.setEnabled(false);
            testListView.setVisibility(View.GONE);
            testEmptyView.setVisibility(View.GONE);
            cardsView.setVisibility(View.VISIBLE);
            setTitles(getString(R.string.home_title), true);
        }

        @Override
        public void showTestList() {
            leaveTestControl.setEnabled(true);
            testRows.submit(new ArrayList<>());
            cardsView.setVisibility(View.GONE);
            testEmptyView.setText(R.string.home_test_control_loading);
            testEmptyView.setVisibility(View.VISIBLE);
            testListView.setVisibility(View.VISIBLE);
            setTitles(DashboardCards.TEST_CONTROL_TITLE, false);
        }

        @Override
        public void showRows(List<HomeTestControl.Row> rows) {
            testEmptyView.setVisibility(View.GONE);
            testRows.submit(rows);
        }

        @Override
        public void showNoTests() {
            testRows.submit(new ArrayList<>());
            testEmptyView.setText(R.string.home_test_control_empty);
            testEmptyView.setVisibility(View.VISIBLE);
        }

        @Override
        public void warnEcuNotReady() {
            SnackbarHelper.showWarning(HomeActivity.this, getString(R.string.home_ecu_not_ready));
        }

        @Override
        public void runCleanup(Runnable done) {
            StateCleanupDialog.show(HomeActivity.this, HomeResponses.SERVICE_TEST_CONTROL, ok -> done.run());
        }
    };

    private final MainMenuController.Host menuHost = new MainMenuController.Host() {
        @Override
        public void goHome() {
            testControl.leave();
        }

        @Override
        public void selectAdapter() {
            boolean wasUp = connector.isLinkUp() || session.mode() != OperatingMode.OFFLINE;
            connector.dropConnection();
            if (wasUp) {
                forgetVehicle();
            }
            overlay.setState(ConnectionOverlayController.State.OFFLINE);
            refreshStatus();
            openPicker();
        }

        @Override
        public void confirmDisconnect() {
            askDisconnect();
        }

        @Override
        public void openSettings() {
            startActivity(new Intent().setClassName(HomeActivity.this, SETTINGS_CLASS));
        }

        @Override
        public void showHelp() {
            HelpDialogUtils.showHelpDialog(HomeActivity.this, R.string.home_help_title,
                    R.string.home_help_message, R.string.home_close);
        }

        @Override
        public void startService(int requested, CharSequence ignoredTitle) {
            // Only Test Control has a view of its own here; any other service shows the grid.
            if (requested == HomeResponses.SERVICE_TEST_CONTROL) {
                openTestControl();
            } else {
                testControl.leave();
            }
        }

        @Override
        public void warnEcuNotReady() {
            testScreen.warnEcuNotReady();
        }
    };

    private final HomeCards.Host cardHost = new HomeCards.Host() {
        @Override
        public void openActivity(Class<? extends Activity> target) {
            startActivity(new Intent(HomeActivity.this, target));
        }

        @Override
        public void openTestControl() {
            HomeActivity.this.openTestControl();
        }

        @Override
        public void explain(String title, String text) {
            dialogBuilder().setTitle(title).setMessage(text)
                    .setPositiveButton(R.string.home_close, null)
                    .show();
        }

        @Override
        public String text(int res) {
            return getString(res);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = UiPreferences.store(this);
        links = LinkService.get();
        applyLogLevel();
        getWindow().setBackgroundDrawableResource(R.color.background_primary);
        setContentView(R.layout.activity_home);
        lendSharedIds();

        connector = new HomeConnector(session, new ServiceLink(this), new PreferenceSettings(prefs));
        menuController = new MainMenuController(menuHost, session.connection);
        testControl = new HomeTestControl(testScreen,
                callback -> LinkService.get().link().supportedControlTests(callback), responseScreen);

        cardsView = findViewById(R.id.home_cards);
        testListView = findViewById(R.id.home_test_list);
        testEmptyView = findViewById(R.id.home_test_empty);
        testRows = new TestRowAdapter();
        testListView.setLayoutManager(new LinearLayoutManager(this));
        testListView.setAdapter(testRows);
        buildCards(findViewById(R.id.home_card_grid));

        footer = findViewById(R.id.vehicle_footer);
        overlay = new ConnectionOverlayController(this, session.connection,
                () -> footer != null && footer.hasVehicleData(), log);
        // How the wait for the vehicle ends is kept for the screen that replaces this one.
        overlay.setStateListener(session::noteOverlay);
        if (footer != null) {
            footer.setOverlayView(findViewById(R.id.footer_overlay));
            footer.setVehicleInfoReadyListener(() -> overlay.onFooterVehicleInfoReady());
        }
        getOnBackPressedDispatcher().addCallback(this, leaveTestControl);
        if (footer != null) {
            // Added last, so an open footer closes before Back leaves Test Control.
            footer.attachBackHandler(this);
        }
        overlay.bindViews();
        View overlayView = findViewById(R.id.connection_loading_overlay);
        if (overlayView != null) {
            overlayView.setOnClickListener(v -> onOverlayTapped());
        }

        countdown = new AutoReconnectCountdown(this, log, connector::lastAdapterName,
                () -> {
                    // The user may have connected by hand while the countdown ran.
                    if (session.mode() == OperatingMode.OFFLINE && !connector.isLinkUp()) {
                        applyReconnect(connector.reconnect(false, System.currentTimeMillis()));
                    }
                });
        countdown.bind();

        picker = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                this::onPicked);

        testScreen.showGrid();
        syncOverlay();
        // A recreated screen gets the intent of the one before it again: that is not a new request.
        Intent first = getIntent();
        handleIntent(first, HomeIntents.isSeenBefore(savedInstanceState != null,
                first != null ? first.getFlags() : 0));
        // Here and not in onResume, or every return to the screen would add another one. Last, so it
        // lies over the USB question.
        SafetyNotices.showDiagnosticsNoticeIfNeeded(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A notification brings the screen back: the connection stays as it is.
        setIntent(intent);
        handleIntent(intent, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        links.addListener(linkListener);
        // Again on every return: the settings screen is opened from here and may have changed both.
        applyLogLevel();
        applyImmersive();
        catchUp();
        refreshStatus();

        MainConnectionState.AutoReconnect decision =
                connector.checkAutoReconnect(UiPreferences.autoReconnect(prefs));
        log.fine("auto-reconnect: " + decision);
        if (decision == MainConnectionState.AutoReconnect.COUNTDOWN) {
            countdown.show();
        }
    }

    @Override
    protected void onPause() {
        links.removeListener(linkListener);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        // Left running, the countdown would reconnect, or open the picker, from a destroyed screen.
        if (countdown != null) {
            countdown.stop();
        }
        overlay.release();
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        HomeToolbar.fill(menu);
        menuController.attach(menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        menuController.showConnected(session.mode().showsConnected());
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        return menuController.onItemSelected(item.getItemId(), item.getTitle())
                || super.onOptionsItemSelected(item);
    }

    // ---- connection --------------------------------------------------------------------------

    private void openPicker() {
        openPicker(PickerRequest.usual());
    }

    private void openPicker(PickerRequest request) {
        // The picker takes over: a countdown still running must not connect behind it or open
        // a second one.
        countdown.stop();
        Intent start = new Intent(this, UnifiedAdapterSelectionActivity.class);
        for (Map.Entry<String, String> extra : request.extras().entrySet()) {
            start.putExtra(extra.getKey(), extra.getValue());
        }
        picker.launch(start);
    }

    private void onPicked(ActivityResult result) {
        Intent data = result.getData();
        if (result.getResultCode() != RESULT_OK || data == null) {
            return;
        }
        HomeConnector.Picked picked = connector.onPickerResult(
                data.getStringExtra(UnifiedAdapterSelectionActivity.EXTRA_ADAPTER_TYPE),
                data.getStringExtra(UnifiedAdapterSelectionActivity.EXTRA_DEVICE_ADDRESS),
                data.getStringExtra(UnifiedAdapterSelectionActivity.EXTRA_NETWORK_IP),
                data.getIntExtra(UnifiedAdapterSelectionActivity.EXTRA_NETWORK_PORT, 0));
        log.info("picker result: " + picked);
        if (picked == HomeConnector.Picked.CONNECTING) {
            overlay.setState(ConnectionOverlayController.State.CONNECTING);
        } else if (picked == HomeConnector.Picked.DEMO) {
            overlay.setState(ConnectionOverlayController.State.READY);
            requestVehicleInfo();
        } else {
            SnackbarHelper.showWarning(this, getString(R.string.home_picker_nothing));
        }
        refreshStatus();
    }

    private void askDisconnect() {
        dialogBuilder().setTitle(R.string.home_disconnect_title)
                .setMessage(R.string.home_disconnect_message)
                .setPositiveButton(R.string.home_disconnect_yes, (d, w) -> {
                    if (connector.disconnect()) {
                        forgetVehicle();
                        overlay.setState(ConnectionOverlayController.State.OFFLINE);
                        refreshStatus();
                    }
                })
                .setNegativeButton(R.string.home_disconnect_no, null)
                .show();
    }

    /** The footer goes back to "no vehicle". */
    private void forgetVehicle() {
        VehicleManager vm = VehicleManager.getInstance();
        if (vm != null) {
            vm.setECUConnectionState(VehicleStatus.DISCONNECTED);
            vm.clearVehicle();
        }
    }

    /** The overlay was tapped: reconnect when offline, dismiss a failure. */
    private void onOverlayTapped() {
        ConnectionOverlayController.State state = overlay.getState();
        if (state == ConnectionOverlayController.State.FAILED) {
            overlay.setState(ConnectionOverlayController.State.READY);
        } else if (state == ConnectionOverlayController.State.OFFLINE) {
            // The user reconnects by hand, so the countdown has nothing left to do.
            countdown.stop();
            applyReconnect(connector.reconnect(true, System.currentTimeMillis()));
        }
    }

    private void applyReconnect(HomeConnector.Reconnect reconnect) {
        HomeConnector.Reconnect.Kind kind = reconnect.kind;
        if (kind == HomeConnector.Reconnect.Kind.CONNECTING) {
            overlay.setState(ConnectionOverlayController.State.CONNECTING);
        } else if (kind == HomeConnector.Reconnect.Kind.COOLDOWN) {
            int seconds = (int) reconnect.secondsLeft;
            SnackbarHelper.showInfo(this, getResources().getQuantityString(
                    R.plurals.home_reconnect_wait, seconds, seconds));
        } else {
            if (kind == HomeConnector.Reconnect.Kind.MISSING_ADDRESS) {
                SnackbarHelper.showWarning(this, getString(R.string.home_reconnect_no_address));
            } else if (kind == HomeConnector.Reconnect.Kind.NOT_STARTED) {
                SnackbarHelper.showWarning(this, getString(R.string.home_reconnect_not_started));
            }
            openPicker();
        }
        refreshStatus();
    }

    private void onAdapterState(ConnectionState state) {
        if (connector.claimAdapterStart(state)) {
            LinkService.get().link().initialize();
        }
        if (connector.onConnectionState(state)) {
            VehicleManager vm = VehicleManager.getInstance();
            if (vm != null) {
                vm.setECUConnectionState(VehicleStatus.DISCONNECTED);
            }
            overlay.setState(ConnectionOverlayController.State.OFFLINE);
        }
        refreshStatus();
    }

    private void onVehicleStatus(VehicleStatus status) {
        connector.onVehicleStatus(status);
        VehicleManager vm = VehicleManager.getInstance();
        if (vm != null) {
            vm.setECUConnectionState(status);
        }
        ConnectionOverlayController.State shown = overlay.getState();
        if (status.isVehicleConnected()) {
            requestVehicleInfo();
            if (shown == ConnectionOverlayController.State.CONNECTING) {
                overlay.setState(footer != null && footer.hasVehicleData()
                        ? ConnectionOverlayController.State.READY
                        : ConnectionOverlayController.State.DECODING);
            }
        } else if (status == VehicleStatus.NO_DATA
                && shown == ConnectionOverlayController.State.CONNECTING) {
            overlay.setState(ConnectionOverlayController.State.FAILED);
        }
        refreshStatus();
    }

    /** The VIN and Service 09 data, once per connection. */
    private void requestVehicleInfo() {
        if (session.claimVehicleInfoRequest()) {
            VinDataHelper.triggerVinRetrieval();
        }
    }

    /**
     * The link's events do not reach a paused screen and are not repeated: what happened meanwhile
     * (connected, vehicle found, link lost) is handled here like the events themselves.
     */
    private void catchUp() {
        HomeConnector.Missed missed = connector.catchUp(links.vehicleStatus());
        if (missed.adopted) {
            syncOverlay();
        }
        if (missed.state != null) {
            onAdapterState(missed.state);
        }
        if (missed.status != null) {
            onVehicleStatus(missed.status);
        }
    }

    /** Shows the overlay this connection is at: on a new screen, and for a link found running. */
    private void syncOverlay() {
        overlay.setState(session.startingOverlay(footer != null && footer.hasVehicleData()));
    }

    /**
     * @param seenBefore true when a screen before this one was already given this intent
     */
    private void handleIntent(Intent intent, boolean seenBefore) {
        String action = intent != null ? intent.getAction() : null;
        if (HomeIntents.actionFor(action, seenBefore, connector.isLinkUp())
                == HomeIntents.Action.OFFER_USB_CONNECT) {
            // Accepting connects to the adapter that was plugged in: the picker opens on its USB
            // tab and chooses that device (ui-spec 3.1).
            final PickerRequest request = PickerRequest.attachedUsb(attachedUsbName(intent));
            dialogBuilder().setTitle(R.string.home_usb_attached_title)
                    .setMessage(R.string.home_usb_attached_message)
                    .setPositiveButton(R.string.home_usb_attached_connect,
                            (d, w) -> openPicker(request))
                    .setNegativeButton(R.string.home_disconnect_no, null)
                    .show();
        }
    }

    /** The system's name of the USB device an attach intent is about, or null when it names none. */
    private static String attachedUsbName(Intent intent) {
        UsbDevice device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE,
                UsbDevice.class);
        return device != null ? device.getDeviceName() : null;
    }

    /**
     * The shared countdown bar and connection overlay controllers find their views by app-wide
     * ids. This layout names its views itself, so they take those ids here, before the
     * controllers bind.
     */
    private void lendSharedIds() {
        int[][] lent = {
                {R.id.home_reconnect_bar, R.id.auto_reconnect_countdown_bar},
                {R.id.home_link_overlay, R.id.connection_loading_overlay},
                {R.id.home_link_overlay_title, R.id.connection_loading_text},
                {R.id.home_link_overlay_detail, R.id.connection_loading_subtext},
        };
        for (int[] pair : lent) {
            View own = findViewById(pair[0]);
            if (own != null) {
                own.setId(pair[1]);
            }
        }
    }

    /** Every dialog of this screen starts here, so they share one look. */
    private AlertDialog.Builder dialogBuilder() {
        return new AlertDialog.Builder(HomeActivity.this);
    }

    // ---- views -------------------------------------------------------------------------------

    private void openTestControl() {
        ObdLink link = LinkService.get().current();
        testControl.open(LinkService.get().vehicleStatus(), link != null && link.isDemoRunning());
    }

    private void refreshStatus() {
        HomeStatus.Line line = HomeStatus.line(session.mode(), LinkService.get().state(),
                session.vehicleStatus(), session.connection.isEcuUserSelected(), session.isLinkLost(),
                session.drop());
        if (line != null) {
            statusText = getString(line.textRes);
        }
        if (testControl.isOpen()) {
            ActionBar bar = getSupportActionBar();
            if (bar != null) {
                bar.setSubtitle(statusText);
            }
        } else {
            setTitles(getString(R.string.home_title), true);
        }
        menuController.showConnected(session.mode().showsConnected());
    }

    private void setTitles(CharSequence title, boolean home) {
        ActionBar bar = getSupportActionBar();
        if (bar == null) {
            return;
        }
        bar.setTitle(title);
        bar.setSubtitle(statusText);
        bar.setDisplayHomeAsUpEnabled(!home);
        bar.setDisplayShowHomeEnabled(home);
        bar.setDisplayUseLogoEnabled(home);
        bar.setLogo(home ? R.drawable.ic_logo_navbar : 0);
    }

    private void buildCards(GridLayout grid) {
        if (grid == null) {
            return;
        }
        boolean copilot = CoPilotFeature.isBuilt();
        boolean history = VehicleHistoryConfig.isAvailable();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (DashboardCards.Card card : DashboardCards.ALL) {
            HomeCards.Look look = HomeCards.lookFor(card.viewId);
            if (look == null || !DashboardCards.shown(card, copilot, history)) {
                continue;
            }
            View view = inflater.inflate(R.layout.home_card, grid, false);
            view.setId(card.viewId);
            ((TextView) view.findViewById(R.id.home_card_label)).setText(look.labelRes);
            ImageView icon = view.findViewById(R.id.home_card_icon);
            icon.setImageResource(look.iconRes);
            view.findViewById(R.id.home_card_circle).setBackgroundResource(look.circleRes);
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            params.width = 0;
            int margin = getResources().getDimensionPixelSize(R.dimen.home_card_margin);
            params.setMargins(margin, margin, margin, margin);
            view.setLayoutParams(params);
            view.setOnClickListener(v -> HomeCards.onTap(card, cardHost));
            view.setOnLongClickListener(v -> {
                HomeCards.onLongPress(card, cardHost);
                return true;
            });
            grid.addView(view);
        }
    }

    private void applyImmersive() {
        WindowInsetsControllerCompat bars =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (UiPreferences.immersive(prefs)) {
            bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void applyLogLevel() {
        Level chosen = UiPreferences.storedLogLevel(prefs);
        if (chosen != null) {
            Logger.getLogger("").setLevel(chosen);
        }
    }

    // ---- adapters to Android -----------------------------------------------------------------

    /** {@link HomeConnector.Link} over LinkService. */
    private static final class ServiceLink implements HomeConnector.Link {
        private final Context context;

        ServiceLink(Context context) {
            this.context = context.getApplicationContext();
        }

        @Override
        public void setMedium(ConnectionMedium medium) {
            LinkService.get().setMedium(medium);
        }

        @Override
        public boolean connectBluetooth(String address, boolean secure) {
            BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager != null ? manager.getAdapter() : null;
            if (adapter == null) {
                log.warning("no Bluetooth adapter on this phone");
                return false;
            }
            try {
                BluetoothDevice device = adapter.getRemoteDevice(address);
                LinkService.get().link().connectBluetooth(device, secure);
                return true;
            } catch (IllegalArgumentException e) {
                log.warning("not a Bluetooth address: " + address);
                return false;
            }
        }

        @Override
        public boolean connectUsb() {
            UsbSerialPort port = UnifiedAdapterSelectionActivity.selectedUsbPort;
            if (port == null) {
                return false;
            }
            LinkService.get().link().connectUsb(port);
            return true;
        }

        @Override
        public void connectNetwork(String host, int port) {
            LinkService.get().link().connectNetwork(host, port);
        }

        @Override
        public void startDemo() {
            LinkService.get().link().startDemo();
        }

        @Override
        public void stopDemo() {
            LinkService.get().link().stopDemo();
        }

        @Override
        public void disconnect() {
            LinkService.get().link().disconnect();
        }

        @Override
        public ConnectionState state() {
            return LinkService.get().state();
        }

        @Override
        public ConnectionEnd connectionEnd() {
            return LinkService.get().connectionEnd();
        }

        @Override
        public boolean isDemoRunning() {
            ObdLink link = LinkService.get().current();
            return link != null && link.isDemoRunning();
        }
    }

    /** {@link HomeConnector.Settings} over the default preferences. */
    private static final class PreferenceSettings implements HomeConnector.Settings {
        private final SharedPreferences prefs;

        PreferenceSettings(SharedPreferences prefs) {
            this.prefs = prefs;
        }

        @Override
        public String getString(String key) {
            return prefs.getString(key, null);
        }

        @Override
        public int getInt(String key, int fallback) {
            return prefs.getInt(key, fallback);
        }

        @Override
        public boolean getBoolean(String key, boolean fallback) {
            return prefs.getBoolean(key, fallback);
        }

        @Override
        public void putString(String key, String value) {
            prefs.edit().putString(key, value).apply();
        }

        @Override
        public void putInt(String key, int value) {
            prefs.edit().putInt(key, value).apply();
        }
    }

    /** The Test Control list. */
    private final class TestRowAdapter extends RecyclerView.Adapter<TestRowAdapter.Holder> {
        private List<HomeTestControl.Row> rows = new ArrayList<>();

        void submit(List<HomeTestControl.Row> newRows) {
            int oldCount = rows.size();
            rows = newRows;
            RowUpdates.replaced(this, oldCount);
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.home_test_row, parent, false));
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            HomeTestControl.Row row = rows.get(position);
            holder.description.setText(row.description);
            if (row.hasEcu()) {
                holder.ecu.setText(getString(R.string.home_test_ecu,
                        String.format(Locale.ROOT, "%X", row.ecu)));
                holder.ecu.setVisibility(View.VISIBLE);
            } else {
                holder.ecu.setVisibility(View.GONE);
            }
            holder.run.setVisibility(row.runVisible ? View.VISIBLE : View.GONE);
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView description;
            final TextView ecu;
            final ImageView run;

            Holder(View view) {
                super(view);
                description = view.findViewById(R.id.home_test_description);
                ecu = view.findViewById(R.id.home_test_ecu);
                run = view.findViewById(R.id.home_test_run);
            }
        }
    }
}
