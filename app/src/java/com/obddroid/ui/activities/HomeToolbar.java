package com.obddroid.ui.activities;

import android.view.Menu;
import android.view.MenuItem;

import com.obddroid.R;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The main screen's toolbar (docs/ui-spec.md 3.1), made in code. The ids are the ones
 * {@link MainMenuController} handles (ui-spec 4): connect and its connected twin sit on the bar,
 * help and settings in the overflow.
 */
final class HomeToolbar {

    /** One toolbar entry. */
    static final class Entry {
        final int id;
        final int iconRes;
        final int titleRes;
        /** On the bar itself rather than in the overflow. */
        final boolean onBar;
        /** Shown before the connection state is known. */
        final boolean shownFirst;

        Entry(int id, int iconRes, int titleRes, boolean onBar, boolean shownFirst) {
            this.id = id;
            this.iconRes = iconRes;
            this.titleRes = titleRes;
            this.onBar = onBar;
            this.shownFirst = shownFirst;
        }
    }

    /** The entries in toolbar order. Connect and disconnect swap as the link comes and goes. */
    static final List<Entry> ENTRIES = Collections.unmodifiableList(Arrays.asList(
            new Entry(R.id.secure_connect_scan, R.drawable.ic_device_connect,
                    R.string.home_action_connect, true, true),
            new Entry(R.id.disconnect, R.drawable.ic_device_connected,
                    R.string.home_action_disconnect, true, false),
            new Entry(R.id.action_info, R.drawable.ic_info_24,
                    R.string.home_action_help, false, true),
            new Entry(R.id.settings, R.drawable.ic_settings_24,
                    R.string.home_action_settings, false, true)));

    private HomeToolbar() {
    }

    /** Puts every entry into a freshly created options menu. */
    static void fill(Menu toolbarMenu) {
        for (int order = 0; order < ENTRIES.size(); order++) {
            Entry entry = ENTRIES.get(order);
            MenuItem added = toolbarMenu.add(Menu.NONE, entry.id, order, entry.titleRes);
            added.setIcon(entry.iconRes);
            added.setShowAsAction(entry.onBar
                    ? MenuItem.SHOW_AS_ACTION_ALWAYS : MenuItem.SHOW_AS_ACTION_NEVER);
            added.setVisible(entry.shownFirst);
        }
    }
}
