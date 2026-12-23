package com.obddroid.ui.picker;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.obddroid.R;
import com.obddroid.ui.adapters.RowUpdates;

import java.util.ArrayList;
import java.util.List;

/** Shows {@link PickerRow}s for the Bluetooth and USB tabs. */
public final class PickerRowAdapter extends RecyclerView.Adapter<PickerRowAdapter.Holder> {

    /** Taps on a row. */
    public interface Listener {
        void onRowTapped(PickerRow row);
    }

    private final Listener listener;
    private final List<PickerRow> rows = new ArrayList<>();

    public PickerRowAdapter(Listener listener) {
        this.listener = listener;
    }

    /** Replaces every row. */
    public void submit(List<PickerRow> newRows) {
        int oldCount = rows.size();
        rows.clear();
        rows.addAll(newRows);
        RowUpdates.replaced(this, oldCount);
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.obddroid_picker_row, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        final PickerRow row = rows.get(position);
        boolean bt = row.tab() == PickerTab.BLUETOOTH;
        h.icon.setImageResource(bt ? R.drawable.ic_bluetooth_device : R.drawable.ic_picker_usb);
        h.title.setText(row.title() != null ? row.title() : h.itemView.getContext().getString(R.string.picker_unknown_device));

        String second;
        if (!row.usable()) {
            second = h.itemView.getContext().getString(R.string.picker_usb_not_serial_row);
        } else if (row.hasNickname()) {
            second = row.reportedName();
        } else {
            second = h.itemView.getContext().getString(
                    row.likelyObd() ? R.string.picker_kind_obd : (bt ? R.string.picker_kind_bluetooth : R.string.picker_kind_usb));
        }
        h.subtitle.setText(second);
        h.detail.setText(row.detail());
        h.badge.setVisibility(row.recent() ? View.VISIBLE : View.GONE);
        h.itemView.setAlpha(row.usable() ? 1f : 0.5f);
        h.itemView.setOnClickListener(v -> listener.onRowTapped(row));
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView title;
        final TextView subtitle;
        final TextView detail;
        final TextView badge;

        Holder(View v) {
            super(v);
            icon = v.findViewById(R.id.picker_row_icon);
            title = v.findViewById(R.id.picker_row_title);
            subtitle = v.findViewById(R.id.picker_row_subtitle);
            detail = v.findViewById(R.id.picker_row_detail);
            badge = v.findViewById(R.id.picker_row_badge);
        }
    }
}
