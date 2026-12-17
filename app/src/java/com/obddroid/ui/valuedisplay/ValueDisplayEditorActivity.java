package com.obddroid.ui.valuedisplay;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.ui.model.DisplayPreferencesStore;
import com.obddroid.ui.model.ValueKeys;
import com.obddroid.ui.widgets.ColourPickerDialog;

import java.util.Locale;

/**
 * Edits how one value is shown (docs/ui-spec.md 3.6): its label, the scale minimum and maximum
 * used by gauges and the head-up display, and its colour. Save validates and stores, Reset
 * removes what is stored, Cancel (and Back) store nothing. Every screen listening to the
 * {@link DisplayPreferencesStore} picks up a change at once.
 *
 * <p>Takes one value key in {@link #EXTRA_VALUE_KEY}, in the form of {@link ValueKeys#format};
 * build the intent with {@link #intent}. Without a key, or with one the value store does not
 * know, it shows a short message and a way back (ui-spec 2.3). The rules of the form live in
 * {@link ValueDisplayEditor}; this class only lays out the views and binds them. The views are
 * built in code, like R6a's colour picker.
 *
 * <p>The manifest entry and the entry point in Live Data are the integrator's (obd-7ba.9). The
 * entry this screen expects:
 * <pre>
 * &lt;activity
 *     android:name="com.obddroid.ui.valuedisplay.ValueDisplayEditorActivity"
 *     android:label="@string/value_display_title"
 *     android:theme="@style/Theme.ObdDroid.ValueDisplayEditor"
 *     android:windowSoftInputMode="adjustResize"
 *     android:exported="false" /&gt;
 * </pre>
 */
public final class ValueDisplayEditorActivity extends AppCompatActivity {

    /** The value to edit: a {@link ValueKey} in the form of {@link ValueKeys#format}. */
    public static final String EXTRA_VALUE_KEY = "com.obddroid.extra.VALUE_KEY";

    private static final String STATE_HAS_FORM = "value_display.form";
    private static final String STATE_COLOUR = "value_display.colour";

    private final Handler uiThread = new Handler(Looper.getMainLooper());

    private ValueStore values;
    private ValueDisplayEditor editor;
    private Units.UnitSystem unitSystem;
    private ValueStore.Subscription subscription;

    private TextView nameView;
    private TextView currentView;
    private View headerStripe;
    private View colourSwatch;
    private TextView colourState;
    private View colourRow;
    private TextInputLayout minLayout;
    private TextInputLayout maxLayout;

    /** The intent that opens the editor for one value. */
    public static Intent intent(Context context, ValueKey key) {
        return new Intent(context, ValueDisplayEditorActivity.class)
                .putExtra(EXTRA_VALUE_KEY, ValueKeys.format(key));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle(R.string.value_display_title);
        ActionBar appBar = getSupportActionBar();
        if (appBar != null) {
            appBar.setDisplayHomeAsUpEnabled(true); // up = Cancel
        }

        values = LinkService.get().values();
        unitSystem = LiveValues.unitSystem(this);
        ValueKey key = ValueKeys.tryParse(getIntent().getStringExtra(EXTRA_VALUE_KEY));
        ValueDefinition definition = key == null ? null
                : values.definition(key.service(), key.pid(), key.field());
        if (key == null || (definition == null && currentValue(key) == null)) {
            setContentView(missingView());
            return;
        }

        editor = new ValueDisplayEditor(key, definition, DisplayPreferencesStore.shared(this),
                unitSystem, Locale.getDefault());
        if (savedInstanceState != null && savedInstanceState.getBoolean(STATE_HAS_FORM)) {
            editor.setColour(savedInstanceState.containsKey(STATE_COLOUR)
                    ? savedInstanceState.getInt(STATE_COLOUR) : null);
        }
        setContentView(formView());
        showName();
        showColour();
        showCurrent();
    }

    @Override
    public boolean onSupportNavigateUp() {
        close(false);
        return true;
    }

    // ---- views ---------------------------------------------------------------------------------

    private View missingView() {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(colour(R.color.value_display_background));
        int pad = dp(32);
        box.setPadding(pad, pad, pad, pad);
        TextView message = text(16, R.color.value_display_text);
        message.setGravity(Gravity.CENTER);
        message.setText(R.string.value_display_missing);
        box.addView(message, wrap());
        MaterialButton back = new MaterialButton(this);
        back.setText(R.string.value_display_back);
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams lp = wrap();
        lp.topMargin = dp(16);
        box.addView(back, lp);
        return box;
    }

    private View formView() {
        LinearLayout screen = column();
        screen.setBackgroundColor(colour(R.color.value_display_background));

        ScrollView scroller = new ScrollView(this);
        scroller.setFillViewport(true);
        LinearLayout body = column();
        int pad = dp(16);
        body.setPadding(pad, pad, pad, pad);
        scroller.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        screen.addView(scroller, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        body.addView(headerCard(), fullWidth(0, 16));

        TextInputLayout labelLayout = field(R.id.value_display_label_input, R.string.value_display_label,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_ACTION_NEXT);
        labelLayout.setHelperText(getString(R.string.value_display_default, editor.defaultLabel()));
        body.addView(labelLayout, fullWidth(0, 0));

        String unit = editor.scaleUnit();
        minLayout = scaleField(R.id.value_display_min_input, R.string.value_display_scale_min,
                editor.defaultMinText(), unit, EditorInfo.IME_ACTION_NEXT);
        maxLayout = scaleField(R.id.value_display_max_input, R.string.value_display_scale_max,
                editor.defaultMaxText(), unit, EditorInfo.IME_ACTION_DONE);
        LinearLayout scaleRow = new LinearLayout(this);
        LinearLayout.LayoutParams minLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        minLp.setMarginEnd(dp(8));
        LinearLayout.LayoutParams maxLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        maxLp.setMarginStart(dp(8));
        scaleRow.addView(minLayout, minLp);
        scaleRow.addView(maxLayout, maxLp);
        body.addView(scaleRow, fullWidth(12, 0));

        TextView note = text(12, R.color.value_display_text_muted);
        note.setText(R.string.value_display_scale_note);
        body.addView(note, fullWidth(4, 0));

        body.addView(colourRowView(), fullWidth(16, 0));

        screen.addView(buttonBar(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // Fill the fields before listening, so restoring them after a rotation is heard once.
        labelLayout.getEditText().setText(editor.labelText());
        minLayout.getEditText().setText(editor.minText());
        maxLayout.getEditText().setText(editor.maxText());
        labelLayout.getEditText().addTextChangedListener(new AfterEdit() {
            @Override
            void edited(String now) {
                editor.setLabelText(now);
                showName();
            }
        });
        minLayout.getEditText().addTextChangedListener(new AfterEdit() {
            @Override
            void edited(String now) {
                editor.setMinText(now);
                clearScaleErrors();
            }
        });
        maxLayout.getEditText().addTextChangedListener(new AfterEdit() {
            @Override
            void edited(String now) {
                editor.setMaxText(now);
                clearScaleErrors();
            }
        });
        return screen;
    }

    private View headerCard() {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(colour(R.color.value_display_surface));
        card.setRadius(dp(12));
        card.setCardElevation(0);

        LinearLayout row = new LinearLayout(this);
        int pad = dp(16);
        row.setPadding(pad, pad, pad, pad);
        headerStripe = new View(this);
        headerStripe.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams stripeLp = new LinearLayout.LayoutParams(dp(6), ViewGroup.LayoutParams.MATCH_PARENT);
        stripeLp.setMarginEnd(dp(12));
        row.addView(headerStripe, stripeLp);

        LinearLayout texts = column();
        nameView = text(20, R.color.value_display_text);
        nameView.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(nameView, fullWidth(0, 0));
        currentView = text(16, R.color.value_display_text);
        texts.addView(currentView, fullWidth(4, 0));
        TextView range = text(14, R.color.value_display_text_muted);
        range.setText(rangeText());
        texts.addView(range, fullWidth(4, 0));
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private TextInputLayout field(int inputId, int hint, int inputType, int imeAction) {
        TextInputLayout layout = new TextInputLayout(this, null,
                com.google.android.material.R.attr.textInputOutlinedStyle);
        layout.setHint(getString(hint));
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setId(inputId);
        input.setInputType(inputType);
        input.setImeOptions(imeAction);
        input.setSingleLine(true);
        input.setTextColor(colour(R.color.value_display_text));
        layout.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return layout;
    }

    private TextInputLayout scaleField(int inputId, int hint, String defaultText, String unit, int imeAction) {
        TextInputLayout layout = field(inputId, hint,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED,
                imeAction);
        layout.setHelperText(defaultText.isEmpty()
                ? getString(R.string.value_display_default_automatic)
                : getString(R.string.value_display_default, withUnit(defaultText, unit)));
        if (!unit.isEmpty()) {
            layout.setSuffixText(unit);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Offer the locale's decimal separator and minus sign, not only "." and "-".
            layout.getEditText().setKeyListener(DigitsKeyListener.getInstance(Locale.getDefault(), true, true));
        }
        return layout;
    }

    private View colourRowView() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(0, dp(8), 0, dp(8));
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);
        row.setClickable(true);
        row.setFocusable(true);

        colourSwatch = new View(this);
        colourSwatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams swatchLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        swatchLp.setMarginEnd(dp(16));
        row.addView(colourSwatch, swatchLp);

        LinearLayout texts = column();
        TextView title = text(16, R.color.value_display_text);
        title.setText(R.string.value_display_colour);
        texts.addView(title, wrap());
        colourState = text(14, R.color.value_display_text_muted);
        texts.addView(colourState, wrap());
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(v -> ColourPickerDialog.show(this, editor.colour(), chosen -> {
            editor.setColour(chosen);
            showColour();
        }));
        colourRow = row;
        return row;
    }

    private View buttonBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(colour(R.color.value_display_surface));
        int pad = dp(8);
        bar.setPadding(pad, pad, pad, pad);

        MaterialButton reset = flatButton(R.string.value_display_reset);
        reset.setEnabled(editor.hasStoredPreferences());
        reset.setOnClickListener(v -> {
            editor.reset();
            close(true);
        });
        bar.addView(reset, wrap());
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        MaterialButton cancel = flatButton(R.string.value_display_cancel);
        cancel.setOnClickListener(v -> close(false));
        bar.addView(cancel, wrap());

        MaterialButton save = new MaterialButton(this);
        save.setText(R.string.value_display_save);
        save.setOnClickListener(v -> save());
        LinearLayout.LayoutParams saveLp = wrap();
        saveLp.setMarginStart(dp(8));
        bar.addView(save, saveLp);
        return bar;
    }

    private MaterialButton flatButton(int label) {
        MaterialButton b = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        b.setText(label);
        return b;
    }

    private LinearLayout column() {
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        return stack;
    }

    private TextView text(int sp, int colourRes) {
        TextView label = new TextView(this);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        label.setTextColor(colour(colourRes));
        return label;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams fullWidth(int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(bottomDp);
        return lp;
    }

    private int colour(int colourRes) {
        return ContextCompat.getColor(this, colourRes);
    }

    private int dp(int length) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(length * density);
    }

    // ---- behaviour -----------------------------------------------------------------------------

    private void save() {
        ValueDisplayEditor.Validation v = editor.save();
        if (!v.isValid()) {
            minLayout.setError(errorText(v.minError(), true));
            maxLayout.setError(errorText(v.maxError(), false));
            return;
        }
        close(true);
    }

    /** Ends the screen; {@code stored} tells the caller whether Save or Reset changed the store. */
    private void close(boolean stored) {
        setResult(stored ? Activity.RESULT_OK : Activity.RESULT_CANCELED);
        finish();
    }

    private void clearScaleErrors() {
        minLayout.setError(null);
        maxLayout.setError(null);
    }

    private String errorText(ValueDisplayEditor.FieldError error, boolean isMin) {
        if (error == null) {
            return null;
        }
        switch (error) {
            case NOT_A_NUMBER:
                return getString(R.string.value_display_error_number);
            case MIN_NOT_BELOW_MAX:
                return getString(isMin ? R.string.value_display_error_min_order
                        : R.string.value_display_error_max_order);
            case NEEDS_BOTH_ENDS:
            default:
                return getString(R.string.value_display_error_both_ends);
        }
    }

    private String rangeText() {
        if (editor.isDefaultScaleAutomatic()) {
            return getString(R.string.value_display_standard_range_none);
        }
        return getString(R.string.value_display_standard_range, editor.defaultMinText(),
                withUnit(editor.defaultMaxText(), editor.scaleUnit()));
    }

    private static String withUnit(String number, String unit) {
        return unit.isEmpty() ? number : number + " " + unit;
    }

    private void showName() {
        nameView.setText(editor.effectiveLabel());
    }

    private void showColour() {
        int shown = editor.effectiveColour();
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(shown);
        colourSwatch.setBackground(dot);
        headerStripe.setBackgroundColor(shown);
        nameView.setTextColor(shown);
        colourState.setText(editor.colour() == null ? R.string.value_display_colour_default
                : R.string.value_display_colour_chosen);
        colourRow.setContentDescription(getString(R.string.value_display_colour_change) + ", "
                + colourState.getText());
    }

    private void showCurrent() {
        DecodedValue v = currentValue(editor.key());
        currentView.setText(v == null ? getString(R.string.value_display_no_value)
                : getString(R.string.value_display_current, v.display(unitSystem)));
    }

    /** The value under the key; for a key without an ECU, the newest from any ECU. */
    private DecodedValue currentValue(ValueKey key) {
        DecodedValue v = values.get(key);
        if (v == null && key.ecu() == EcuMessage.UNKNOWN_ECU) {
            v = values.latest(key.service(), key.pid(), key.field());
        }
        return v;
    }

    // ---- live value (ui-spec 2.7: observe while started, post to the main thread) --------------

    @Override
    protected void onStart() {
        super.onStart();
        if (editor == null) {
            return;
        }
        final ValueKey key = editor.key();
        subscription = values.observe(key.service(), key.pid(), new ValueStore.Observer() {
            @Override
            public void onValue(ValueKey arrived, DecodedValue value, long atMillis) {
                if (arrived.field().equals(key.field())) {
                    uiThread.post(ValueDisplayEditorActivity.this::showCurrentWhileStarted);
                }
            }

            @Override
            public void onCleared(int service) {
                uiThread.post(ValueDisplayEditorActivity.this::showCurrentWhileStarted);
            }
        });
        showCurrent();
    }

    private void showCurrentWhileStarted() {
        if (subscription != null) {
            showCurrent();
        }
    }

    @Override
    protected void onStop() {
        if (subscription != null) {
            subscription.cancel();
            subscription = null;
        }
        uiThread.removeCallbacksAndMessages(null);
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (editor != null) {
            state.putBoolean(STATE_HAS_FORM, true);
            if (editor.colour() != null) {
                state.putInt(STATE_COLOUR, editor.colour());
            }
        }
    }

    /** Hears the text of a field after each edit. */
    private abstract static class AfterEdit implements TextWatcher {
        abstract void edited(String now);

        @Override
        public final void beforeTextChanged(CharSequence text, int from, int removed, int added) {
        }

        @Override
        public final void onTextChanged(CharSequence text, int from, int removed, int added) {
        }

        @Override
        public final void afterTextChanged(Editable text) {
            edited(text.toString());
        }
    }
}
