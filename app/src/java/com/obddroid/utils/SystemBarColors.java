package com.obddroid.utils;

import android.view.Window;

import androidx.annotation.ColorInt;

/**
 * The one place that colours the system bars.
 *
 * Android 15 deprecated these setters and ignores them for an app targeting SDK 35 or higher: the bars are
 * transparent there and {@link EdgeToEdgeInsets} keeps the content clear of them. Android 14 and below still
 * draw opaque bars, and the setters are the only way to colour them at run time, so they stay until minSdk is 35.
 */
public final class SystemBarColors {

    private SystemBarColors() {
    }

    @SuppressWarnings("deprecation") // no replacement below Android 15, see the class comment
    public static void setStatusBar(Window window, @ColorInt int color) {
        window.setStatusBarColor(color);
    }

    @SuppressWarnings("deprecation") // no replacement below Android 15, see the class comment
    public static void setNavigationBar(Window window, @ColorInt int color) {
        window.setNavigationBarColor(color);
    }
}
