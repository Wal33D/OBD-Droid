package com.obddroid.ui.valueviews;

import android.app.Activity;
import android.content.Context;
import android.view.Window;
import android.view.WindowManager;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.preference.PreferenceManager;

import com.obddroid.ui.settings.SettingKeys;

/**
 * Window settings shared by the dashboard, the head-up display and the chart
 * (docs/ui-spec.md 2.8, 3.3, 3.4): screen kept on, system bars hidden in immersive mode with a
 * swipe from the edge showing them for a moment.
 */
public final class ScreenWindow {

    /** The immersive setting (ui-spec 3.2: "immersive mode: hide the system bars"), as R6c writes it. */
    public static final String PREF_IMMERSIVE = SettingKeys.IMMERSIVE_MODE;

    private ScreenWindow() {
    }

    /** True when the user turned immersive mode on. */
    public static boolean immersiveChosen(Context context) {
        try {
            return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_IMMERSIVE, false);
        } catch (ClassCastException e) {
            return false;
        }
    }

    /** Keeps the screen on while the activity is shown. */
    public static void keepScreenOn(Activity activity) {
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** Hides the system bars when {@code hide} is true; a swipe from the edge shows them briefly. */
    public static void systemBars(Activity activity, boolean hide) {
        Window window = activity.getWindow();
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        if (hide) {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    /** Full brightness while the activity is shown (the head-up display, optional in 3.4). */
    public static void fullBrightness(Activity activity) {
        WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL;
        activity.getWindow().setAttributes(lp);
    }
}
