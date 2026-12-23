package com.obddroid.ui.rows;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.obddroid.R;
import com.obddroid.ui.adapters.RowUpdates;

import java.util.ArrayList;
import java.util.List;

/**
 * Shows {@link FaultCodeRow}s (ui-spec 3.8). A tap goes to the listener, which opens the fault
 * code options ({@code FaultCodeUiHelper.showFaultCodeOptionsModal} in the fault code screen).
 */
public final class FaultCodeRowAdapter extends RecyclerView.Adapter<FaultCodeRowAdapter.Holder> {

    /** Taps on a row. */
    public interface Listener {
        void onFaultCodeTapped(FaultCodeRow row);
    }

    private final Listener listener;
    private final List<FaultCodeRow> rows = new ArrayList<>();

    public FaultCodeRowAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<FaultCodeRow> newRows) {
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
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.obddroid_row_fault_code, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        final FaultCodeRow row = rows.get(position);
        Context c = h.itemView.getContext();
        int colour = ContextCompat.getColor(c, kindColour(row.kind()));
        h.icon.setImageResource(kindIcon(row.kind()));
        h.icon.setColorFilter(colour);
        h.code.setText(row.code());
        h.kind.setText(kindLabel(row.kind()));
        h.kind.setTextColor(colour);
        h.description.setText(row.description() != null ? row.description()
                : c.getString(R.string.row_dtc_no_description));
        h.itemView.setOnClickListener(v -> listener.onFaultCodeTapped(row));
    }

    static int kindColour(FaultCodeRow.Kind kind) {
        switch (kind) {
            case PENDING:
                return R.color.obddroid_dtc_pending;
            case PERMANENT:
                return R.color.obddroid_dtc_permanent;
            default:
                return R.color.obddroid_dtc_confirmed;
        }
    }

    static int kindIcon(FaultCodeRow.Kind kind) {
        switch (kind) {
            case PENDING:
                return R.drawable.ic_row_dtc_pending;
            case PERMANENT:
                return R.drawable.ic_row_dtc_permanent;
            default:
                return R.drawable.ic_row_dtc_confirmed;
        }
    }

    static int kindLabel(FaultCodeRow.Kind kind) {
        switch (kind) {
            case PENDING:
                return R.string.row_dtc_pending;
            case PERMANENT:
                return R.string.row_dtc_permanent;
            default:
                return R.string.row_dtc_confirmed;
        }
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView code;
        final TextView kind;
        final TextView description;

        Holder(View v) {
            super(v);
            icon = v.findViewById(R.id.row_dtc_icon);
            code = v.findViewById(R.id.row_dtc_code);
            kind = v.findViewById(R.id.row_dtc_kind);
            description = v.findViewById(R.id.row_dtc_description);
        }
    }
}
