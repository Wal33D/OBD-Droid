package com.obddroid.ui.rows;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.obddroid.R;
import com.obddroid.ui.adapters.RowUpdates;

import java.util.ArrayList;
import java.util.List;

/** Shows {@link TestRow}s: the Test Control list (ui-spec 3.1, 3.8). */
public final class TestRowAdapter extends RecyclerView.Adapter<TestRowAdapter.Holder> {

    /** Taps on a row and on its run icon. */
    public interface Listener {
        void onTestTapped(TestRow row);

        void onRunTapped(TestRow row);
    }

    private final Listener listener;
    private final List<TestRow> rows = new ArrayList<>();

    public TestRowAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<TestRow> newRows) {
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
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.obddroid_row_test, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        final TestRow row = rows.get(position);
        Context c = h.itemView.getContext();
        h.description.setText(row.description());

        if (row.hasResult()) {
            h.result.setVisibility(View.VISIBLE);
            h.result.setText(c.getString(R.string.row_test_result, verdictText(c, row.verdict()), row.valueText()));
            h.result.setTextColor(ContextCompat.getColor(c, toneColour(row.tone())));
            String limits = limitsText(c, row);
            h.limits.setVisibility(limits == null ? View.GONE : View.VISIBLE);
            h.limits.setText(limits);
        } else {
            h.result.setVisibility(View.GONE);
            h.limits.setVisibility(View.GONE);
        }

        h.run.setVisibility(row.showRunIcon() ? View.VISIBLE : View.GONE);
        h.run.setOnClickListener(v -> listener.onRunTapped(row));
        h.itemView.setOnClickListener(v -> listener.onTestTapped(row));
    }

    private static String verdictText(Context c, TestRow.Verdict v) {
        switch (v) {
            case PASSED:
                return c.getString(R.string.row_test_passed);
            case FAILED:
                return c.getString(R.string.row_test_failed);
            default:
                return c.getString(R.string.row_test_not_completed);
        }
    }

    private static String limitsText(Context c, TestRow row) {
        if (row.minText() != null && row.maxText() != null) {
            return c.getString(R.string.row_test_limits, row.minText(), row.maxText());
        }
        if (row.minText() != null) {
            return c.getString(R.string.row_test_limit_min, row.minText());
        }
        if (row.maxText() != null) {
            return c.getString(R.string.row_test_limit_max, row.maxText());
        }
        return null;
    }

    static int toneColour(TestRow.Tone tone) {
        switch (tone) {
            case GOOD:
                return R.color.obddroid_row_good;
            case BAD:
                return R.color.obddroid_row_bad;
            default:
                return R.color.obddroid_row_neutral;
        }
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView description;
        final TextView result;
        final TextView limits;
        final ImageButton run;

        Holder(View v) {
            super(v);
            description = v.findViewById(R.id.row_test_description);
            result = v.findViewById(R.id.row_test_result);
            limits = v.findViewById(R.id.row_test_limits);
            run = v.findViewById(R.id.row_test_run);
        }
    }
}
