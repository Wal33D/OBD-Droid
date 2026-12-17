package com.obddroid.ui.widgets;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.obddroid.R;
import com.obddroid.ui.model.ValuePalette;

/**
 * The colour picker (docs/ui-spec.md 3.6, 3.10): a grid of the {@link ValuePalette} colours
 * with the current one marked, a "use default" button that clears the choice, and cancel.
 * Reusable: the caller gets the choice and decides where to store it.
 */
public final class ColourPickerDialog {

    /** Hears the choice. Not called on cancel. */
    public interface Listener {
        /** @param colour the chosen ARGB colour, or null for the value's default */
        void onColourChosen(Integer colour);
    }

    private static final int COLUMNS = 4;
    private static final int SWATCH_DP = 48;
    private static final int GAP_DP = 8;
    private static final int RING_DP = 3;

    private ColourPickerDialog() {
    }

    /**
     * Shows the picker.
     *
     * @param current the colour chosen now, or null when the value uses its default
     */
    public static AlertDialog show(Context context, Integer current, Listener listener) {
        final AlertDialog[] dialog = new AlertDialog[1];
        RecyclerView grid = new RecyclerView(context);
        int pad = px(context, 16);
        grid.setPadding(pad, pad, pad, 0);
        grid.setLayoutManager(new GridLayoutManager(context, COLUMNS));
        grid.setAdapter(new SwatchAdapter(selectedIndex(current), index -> {
            listener.onColourChosen(ValuePalette.colourAt(index));
            if (dialog[0] != null) {
                dialog[0].dismiss();
            }
        }));
        dialog[0] = new AlertDialog.Builder(context)
                .setTitle(R.string.colour_picker_title)
                .setView(grid)
                .setNeutralButton(current == null ? R.string.colour_picker_default_in_use
                        : R.string.colour_picker_use_default, (d, which) -> listener.onColourChosen(null))
                .setNegativeButton(android.R.string.cancel, (d, which) -> d.cancel())
                .create();
        dialog[0].show();
        return dialog[0];
    }

    /** The palette position of {@code current}, or -1 when it is null or not a palette colour. */
    public static int selectedIndex(Integer current) {
        if (current == null) {
            return -1;
        }
        for (int i = 0; i < ValuePalette.size(); i++) {
            if (ValuePalette.colourAt(i) == current) {
                return i;
            }
        }
        return -1;
    }

    private interface OnPick {
        void picked(int index);
    }

    private static final class SwatchAdapter extends RecyclerView.Adapter<SwatchAdapter.Holder> {
        private final int selected;
        private final OnPick onPick;

        SwatchAdapter(int selected, OnPick onPick) {
            this.selected = selected;
            this.onPick = onPick;
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            Context c = parent.getContext();
            FrameLayout cell = new FrameLayout(c);
            int gap = px(c, GAP_DP);
            cell.setPadding(gap / 2, gap / 2, gap / 2, gap / 2);
            View swatch = new View(c);
            cell.addView(swatch, new FrameLayout.LayoutParams(px(c, SWATCH_DP), px(c, SWATCH_DP), Gravity.CENTER));
            ImageView mark = new ImageView(c);
            mark.setImageResource(R.drawable.ic_colour_selected);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            cell.addView(mark, new FrameLayout.LayoutParams(px(c, 24), px(c, 24), Gravity.CENTER));
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            return new Holder(cell, swatch, mark);
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            Context c = holder.itemView.getContext();
            boolean isSelected = position == selected;
            android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
            circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            circle.setColor(ValuePalette.colourAt(position));
            if (isSelected) {
                circle.setStroke(px(c, RING_DP), 0xFFFFFFFF);
            }
            holder.swatch.setBackground(circle);
            holder.mark.setVisibility(isSelected ? View.VISIBLE : View.GONE);
            holder.itemView.setContentDescription(c.getString(isSelected
                    ? R.string.colour_picker_swatch_selected : R.string.colour_picker_swatch,
                    position + 1, ValuePalette.size()));
            holder.itemView.setOnClickListener(v -> {
                int at = holder.getBindingAdapterPosition();
                if (at != RecyclerView.NO_POSITION) {
                    onPick.picked(at);
                }
            });
        }

        @Override
        public int getItemCount() {
            return ValuePalette.size();
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final View swatch;
            final ImageView mark;

            Holder(View cell, View swatch, ImageView mark) {
                super(cell);
                this.swatch = swatch;
                this.mark = mark;
            }
        }
    }

    private static int px(Context context, int dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                context.getResources().getDisplayMetrics()));
    }
}
