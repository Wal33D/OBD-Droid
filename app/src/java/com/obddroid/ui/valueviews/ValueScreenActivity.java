package com.obddroid.ui.valueviews;

import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ValuePalette;
import com.obddroid.ui.widgets.ControlsAutoHide;

import java.util.concurrent.Executor;

/**
 * What the gauge dashboard, the head-up display and the chart share (docs/ui-spec.md 2.3, 2.7,
 * 2.8): the hand-off read against the value store, the empty state, the toolbar with Help, the
 * unit setting, immersive mode and, where asked for, auto-hiding controls. Views are built in
 * code.
 */
abstract class ValueScreenActivity extends AppCompatActivity implements UnitSetting.Listener {

    /** Menu item ids; screens number theirs from {@link #FIRST_SCREEN_ITEM}. */
    static final int ITEM_HELP = Menu.FIRST;
    static final int FIRST_SCREEN_ITEM = Menu.FIRST + 1;

    /**
     * Stands for the screen among those that need the live data polling (obd-a08z). It is the same
     * one after a rotation, so the polling does not stop between the old screen and the new one,
     * and it is cleared when the screen is gone for good, however it was closed.
     */
    public static final class PollingUse extends ViewModel {

        void begin() {
            LinkService.get().liveDataUsers().begin(this);
        }

        void end() {
            LinkService.get().liveDataUsers().end(this);
        }

        @Override
        protected void onCleared() {
            end();
        }
    }

    protected ValueBoard board;
    protected UnitSetting units;
    protected Toolbar toolbar;
    private ControlsAutoHide autoHide;
    private RevealTap revealTap;

    /** The toolbar title. */
    @StringRes
    protected abstract int title();

    /** The Help text. */
    @StringRes
    protected abstract int help();

    /** Builds the screen's own views; called only when there are values to show. */
    protected abstract View buildContent();

    /** Adds the screen's own menu entries (Help is added after them). */
    protected void addMenuItems(Menu menu) {
    }

    /** Handles one of the screen's own menu entries. */
    protected boolean onMenuItem(MenuItem item) {
        return false;
    }

    /**
     * Whether the toolbar floats over the content and hides itself after a few seconds without
     * touch (3.10); otherwise it sits above the content and stays.
     */
    protected boolean floatingControls() {
        return false;
    }

    /** Whether the system bars are always hidden, whatever the immersive setting says. */
    protected boolean alwaysImmersive() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        units = new UnitSetting(this, this);
        board = ValueBoard.open(ValueSelection.keyTexts(getIntent()), store(),
                DisplayPreferencesStore.shared(this), ValuePalette.shared(this));
        toolbar = ScreenViews.toolbar(this, title(), this::finish);
        setTitle(title());

        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(ScreenViews.colour(this, R.color.vs_background));
        stage.addView(board.isEmpty() ? ScreenViews.emptyState(this, this::finish) : buildContent(),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        int barHeight = ScreenViews.dp(this, ScreenViews.TOOLBAR_DP);
        if (floatingControls()) {
            stage.addView(toolbar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight, Gravity.TOP));
            setContentView(stage);
        } else {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.addView(toolbar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight));
            column.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            setContentView(column);
        }

        Menu menu = toolbar.getMenu();
        if (!board.isEmpty()) {
            addMenuItems(menu);
        }
        menu.add(Menu.NONE, ITEM_HELP, 100, R.string.vs_action_help);
        toolbar.setOnMenuItemClickListener(this::onToolbarItem);

        if (!board.skipped().isEmpty()) {
            int n = board.skipped().size();
            notice(getResources().getQuantityString(R.plurals.vs_skipped_values, n, n));
        }
        if (floatingControls() && !board.isEmpty()) {
            autoHide = new ControlsAutoHide(ControlsAutoHide.handlerScheduler(null),
                    ControlsAutoHide.DEFAULT_DELAY_MILLIS, ControlsAutoHide.views(toolbar));
            revealTap = new RevealTap(autoHide);
        }
    }

    private boolean onToolbarItem(MenuItem item) {
        if (item.getItemId() == ITEM_HELP) {
            showHelp();
            return true;
        }
        return onMenuItem(item);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!board.isEmpty()) {
            // Live Data started the polling. Android may destroy that screen below this one, and
            // these values have to go on without it. Not started here: a plain start would drop
            // the PIDs another screen asked for.
            pollingUse().begin();
        }
        applySystemBars();
        units.start();
        if (autoHide != null) {
            autoHide.start();
        }
    }

    @Override
    protected void onPause() {
        if (autoHide != null) {
            autoHide.stop();
        }
        units.stop();
        if (isFinishing()) {
            pollingUse().end();
        }
        super.onPause();
    }

    private PollingUse pollingUse() {
        return new ViewModelProvider(this).get(PollingUse.class);
    }

    /** Package-private for tests, which have no window. */
    void applySystemBars() {
        ScreenWindow.systemBars(this, alwaysImmersive() || ScreenWindow.immersiveChosen(this));
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // bars come back after a dialog or a swipe; hide them again
            applySystemBars();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (revealTap != null && revealTap.swallows(ev.getActionMasked())) {
            // the tap that brought the controls back does nothing else (3.10): the toolbar is
            // visible by now, and passing the tap on would press Back under the finger
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Shows the screen's Help. */
    protected void showHelp() {
        new AlertDialog.Builder(this).setTitle(title()).setMessage(help())
                .setPositiveButton(R.string.vs_action_close, null).show();
    }

    /** A short message at the bottom of the screen. */
    protected void notice(CharSequence message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    /** The app's value store. */
    protected static ValueStore store() {
        return LinkService.get().values();
    }

    /** Runs store events on the main thread. */
    protected Executor mainThread() {
        return ContextCompat.getMainExecutor(this);
    }
}
