package com.obddroid.ui.valueviews;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;

import com.obddroid.R;

/**
 * The views the gauge dashboard, the head-up display and the chart share, built in code:
 * the dark toolbar and the empty state of docs/ui-spec.md 2.3.
 */
final class ScreenViews {

    /** Height of the toolbar. */
    static final int TOOLBAR_DP = 56;

    private ScreenViews() {
    }

    static int dp(Context c, float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }

    static float sp(Context c, float sp) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics());
    }

    static int colour(Context c, int res) {
        return ContextCompat.getColor(c, res);
    }

    /** A single-line text in the given size (sp) and colour. */
    static TextView label(Context c, float textSp, int argb, boolean bold) {
        return style(new TextView(c), textSp, argb, bold);
    }

    /** Gives a text view the look of {@link #label}: one line in the given size (sp) and colour. */
    static <T extends TextView> T style(T t, float textSp, int argb, boolean bold) {
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        t.setTextColor(argb);
        t.setMaxLines(1);
        if (bold) {
            t.setTypeface(t.getTypeface(), Typeface.BOLD);
        }
        return t;
    }

    /** Back arrow, title and an overflow menu, light on a dark translucent bar. */
    static Toolbar toolbar(Context c, int titleRes, Runnable onBack) {
        Toolbar bar = new Toolbar(new ContextThemeWrapper(c, androidx.appcompat.R.style.ThemeOverlay_AppCompat_Dark_ActionBar));
        bar.setPopupTheme(androidx.appcompat.R.style.ThemeOverlay_AppCompat_Dark);
        bar.setBackgroundColor(colour(c, R.color.vs_controls_background));
        bar.setTitle(titleRes);
        bar.setTitleTextColor(colour(c, R.color.vs_text));
        bar.setNavigationIcon(R.drawable.ic_arrow_back_24);
        bar.setNavigationContentDescription(R.string.vs_action_back);
        bar.setNavigationOnClickListener(v -> onBack.run());
        bar.setElevation(dp(c, 4));
        return bar;
    }

    /** "Nothing to show", why, and a way back. */
    static View emptyState(Context c, Runnable onBack) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = dp(c, 32);
        box.setPadding(pad, pad, pad, pad);

        TextView title = label(c, 20, colour(c, R.color.vs_text), true);
        title.setText(R.string.vs_empty_title);
        box.addView(title);

        TextView why = label(c, 15, colour(c, R.color.vs_text_dim), false);
        why.setMaxLines(6);
        why.setGravity(Gravity.CENTER);
        why.setMaxWidth(dp(c, 420));
        why.setText(R.string.vs_empty_message);
        LinearLayout.LayoutParams whyAt = new LinearLayout.LayoutParams(-2, -2);
        whyAt.topMargin = dp(c, 12);
        box.addView(why, whyAt);

        Button back = new Button(c);
        back.setText(R.string.vs_action_back);
        back.setOnClickListener(v -> onBack.run());
        LinearLayout.LayoutParams backAt = new LinearLayout.LayoutParams(-2, -2);
        backAt.topMargin = dp(c, 24);
        box.addView(back, backAt);
        return box;
    }
}
