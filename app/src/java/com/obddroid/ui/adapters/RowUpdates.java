package com.obddroid.ui.adapters;

import androidx.recyclerview.widget.RecyclerView;

/**
 * Change events for adapters whose rows are replaced or refreshed together. The rows on screen are bound
 * again in their own views, without the cross-fade a plain change event plays, and the list keeps its place.
 */
public final class RowUpdates {

    /** Any payload makes RecyclerView reuse the row's view; adapters here bind the whole row regardless. */
    private static final Object SAME_VIEW = new Object();

    private RowUpdates() {
    }

    /** Every row was replaced; call after the change with the row count from before it. */
    public static void replaced(RecyclerView.Adapter<?> adapter, int oldCount) {
        int newCount = adapter.getItemCount();
        int common = Math.min(oldCount, newCount);
        if (common > 0) {
            adapter.notifyItemRangeChanged(0, common, SAME_VIEW);
        }
        if (oldCount > newCount) {
            adapter.notifyItemRangeRemoved(newCount, oldCount - newCount);
        } else if (newCount > oldCount) {
            adapter.notifyItemRangeInserted(oldCount, newCount - oldCount);
        }
    }

    /** The same rows show new values. */
    public static void refreshed(RecyclerView.Adapter<?> adapter) {
        replaced(adapter, adapter.getItemCount());
    }

    /** One row looks different. */
    public static void refreshed(RecyclerView.Adapter<?> adapter, int position) {
        adapter.notifyItemChanged(position, SAME_VIEW);
    }
}
