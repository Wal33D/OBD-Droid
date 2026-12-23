package com.obddroid.ui.settings;

import java.util.Arrays;

/** {@link SettingsTexts} that spells out the resource id and arguments: {@code #123[a, b]}. */
final class FakeTexts implements SettingsTexts {

    static String text(int resId, Object... args) {
        return args.length == 0 ? "#" + resId : "#" + resId + Arrays.toString(args);
    }

    @Override
    public String get(int resId, Object... args) {
        return text(resId, args);
    }

    @Override
    public String plural(int resId, int count, Object... args) {
        return text(resId, args);
    }

    @Override
    public String time(long epochMillis) {
        return "t" + epochMillis;
    }
}
