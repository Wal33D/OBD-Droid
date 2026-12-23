package com.obddroid.ui.settings;

/** The texts the settings logic needs: string resources in the app, fakes in tests. */
public interface SettingsTexts {

    /** The string resource, formatted with {@code args}. */
    String get(int resId, Object... args);

    /** The plural resource for {@code count}, formatted with {@code args}. */
    String plural(int resId, int count, Object... args);

    /** A short local date and time. */
    String time(long epochMillis);
}
