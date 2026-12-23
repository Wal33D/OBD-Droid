package com.obddroid.ui.adapters;

import android.content.Context;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueDefinition;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;
import com.obddroid.ui.model.ValuePalette;
import com.obddroid.utils.DebugLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * RecyclerView adapter for displaying live values from the app's {@link ValueStore} in a staggered
 * grid with sections. Each tile shows the newest value stored under its key when bound.
 */
public class ObdRecyclerAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int VIEW_TYPE_HEADER = 0;
    private static final int VIEW_TYPE_ITEM = 1;
    private static final int VIEW_TYPE_MAP = 3;
    private static final int VIEW_TYPE_TILT = 4;

    private final Context context;
    private final ValueStore store;
    private List<ListItem> items = new ArrayList<>();
    private final Set<Integer> selectedPositions = new HashSet<>();
    private OnSelectionChangedListener selectionListener;

    public interface OnSelectionChangedListener {
        void onSelectionChanged(int selectedCount);
    }

    // Wrapper class for list items (either header, data, map, or tilt)
    private static class ListItem {
        final boolean isHeader;
        final boolean isFullWidth;
        final boolean isMap;
        final boolean isTilt;
        final String headerTitle;
        final DecodedValue dataPv;

        ListItem(String headerTitle) {
            this.isHeader = true;
            this.isFullWidth = false;
            this.isMap = false;
            this.isTilt = false;
            this.headerTitle = headerTitle;
            this.dataPv = null;
        }

        ListItem(DecodedValue dataPv, boolean isFullWidth) {
            this.isHeader = false;
            this.isFullWidth = isFullWidth;
            this.isMap = false;
            this.isTilt = false;
            this.headerTitle = null;
            this.dataPv = dataPv;
        }

        // Special constructor for map/tilt tiles
        private ListItem(boolean isMapTile, boolean isTiltTile) {
            this.isHeader = false;
            this.isFullWidth = false;
            this.isMap = isMapTile;
            this.isTilt = isTiltTile;
            this.headerTitle = null;
            this.dataPv = null;
        }

        static ListItem createMapTile() {
            return new ListItem(true, false);
        }

        static ListItem createTiltTile() {
            return new ListItem(false, true);
        }
    }

    public ObdRecyclerAdapter(Context context, List<DecodedValue> pvList, OnSelectionChangedListener listener) {
        this.context = context;
        this.store = LinkService.get().values();
        this.selectionListener = listener;
        updateData(pvList);
    }

    /** The label of a value: its definition's, else the name it came with. */
    private String labelOf(DecodedValue v) {
        ValueDefinition d = store.definition(v.service(), v.pid(), v.field());
        if (d != null && d.label() != null) {
            return d.label();
        }
        return v.name() != null ? v.name() : "";
    }

    public void updateData(List<DecodedValue> pvList) {
        int oldCount = items.size();
        items.clear();

        if (pvList == null || pvList.isEmpty()) {
            DebugLog.d("ObdRecyclerAdapter", "updateData: pvList is null or empty");
            RowUpdates.replaced(this, oldCount);
            return;
        }

        DebugLog.d("ObdRecyclerAdapter", "updateData: pvList size = " + pvList.size());

        // Categorize items
        List<DecodedValue> gpsItems = new ArrayList<>();
        List<DecodedValue> motionItems = new ArrayList<>();
        List<DecodedValue> temperatureItems = new ArrayList<>();
        List<DecodedValue> pressureItems = new ArrayList<>();
        List<DecodedValue> fuelSystemItems = new ArrayList<>();
        List<DecodedValue> oxygenSensorItems = new ArrayList<>();
        List<DecodedValue> testStatusItems = new ArrayList<>();
        List<DecodedValue> diagnosticItems = new ArrayList<>();
        List<DecodedValue> unidentifiedItems = new ArrayList<>();
        List<DecodedValue> obdItems = new ArrayList<>();

        for (DecodedValue pv : new ArrayList<>(pvList)) {
            String key = String.format(Locale.US, "%02X", pv.pid());
            String desc = labelOf(pv);
            String descUpper = desc.toUpperCase(Locale.ROOT);

            // Categorize based on key or description
            // IMPORTANT: Check for test/monitor/system status FIRST before other categories
            if (descUpper.contains("NUMBER OF FAULT CODES") ||
                descUpper.contains("MIL STATUS") ||
                descUpper.contains("MALFUNCTION INDICATOR") ||
                (descUpper.contains("WARM") && descUpper.contains("SINCE")) ||
                (descUpper.contains("DISTANCE") && descUpper.contains("SINCE") && descUpper.contains("MIL"))) {
                // MIL, Fault Codes, Warm-ups since reset, and Distance since MIL activated go to Diagnostic Status section
                diagnosticItems.add(pv);
            } else if ((descUpper.contains("TEST") && descUpper.contains("STATUS")) ||
                       (descUpper.contains("MONITOR") && descUpper.contains("STATUS")) ||
                       (descUpper.contains("SYSTEM") && descUpper.contains("STATUS")) ||
                       descUpper.contains("MISFIRE")) {
                // Test/Monitor/System status fields + Misfire go to Readiness Monitors (full-width)
                testStatusItems.add(pv);
            } else if (GpsTelemetryManager.isGpsPid(pv.pid()) || descUpper.contains("GPS")) {
                gpsItems.add(pv);
            } else if (SensorTelemetryManager.isMotionPid(pv.pid()) || descUpper.contains("ACCEL") || descUpper.contains("GYRO")) {
                motionItems.add(pv);
            } else if ((descUpper.contains("TEMP") || descUpper.contains("TEMPERATURE")) &&
                       !descUpper.contains("SENSOR") &&
                       !descUpper.contains("CIRCUIT")) {
                // Temperature readings (coolant, intake air, oil, catalyst, transmission, etc.)
                temperatureItems.add(pv);
            } else if ((descUpper.contains("PRESSURE") || descUpper.contains("VACUUM")) &&
                       !descUpper.contains("SENSOR") &&
                       !descUpper.contains("CIRCUIT")) {
                // Pressure readings (fuel, manifold, barometric, evap, etc.)
                pressureItems.add(pv);
            } else if ((descUpper.contains("FUEL") &&
                       (descUpper.contains("TRIM") || descUpper.contains("LEVEL") ||
                        descUpper.contains("RATE") || descUpper.contains("RAIL") ||
                        descUpper.contains("TYPE"))) ||
                       descUpper.contains("INJECTOR") ||
                       descUpper.contains("ETHANOL")) {
                // Fuel system parameters (excluding "FUEL SYSTEM STATUS" which is caught above)
                fuelSystemItems.add(pv);
            } else if (descUpper.contains("OXYGEN SENSOR") && descUpper.contains("PRESENT")) {
                oxygenSensorItems.add(pv);
            } else if (desc.isEmpty() ||
                       descUpper.startsWith("PID ") ||
                       descUpper.startsWith("VID ") ||
                       descUpper.matches("^[0-9A-F]+$") ||
                       key.equals(desc)) {
                // Unidentified PIDs/VIDs: empty desc, starts with "PID "/"VID ", is hex value, or desc equals key
                unidentifiedItems.add(pv);
            } else {
                // Everything else goes into Live OBD Data
                obdItems.add(pv);
            }
        }

        // Build sectioned list - Diagnostic Status first
        if (!diagnosticItems.isEmpty()) {
            items.add(new ListItem("🔧 Diagnostic Status"));
            for (DecodedValue pv : diagnosticItems) {
                items.add(new ListItem(pv, false)); // 2-column grid
            }
        }

        // Live OBD Data after Diagnostic Status
        if (!obdItems.isEmpty()) {
            items.add(new ListItem("🚗 Live OBD Data"));
            for (DecodedValue pv : obdItems) {
                items.add(new ListItem(pv, false)); // 2-column grid
            }
        }

        // Temperature sensors section
        if (!temperatureItems.isEmpty()) {
            items.add(new ListItem("🌡️ Temperature Sensors"));
            for (DecodedValue pv : temperatureItems) {
                items.add(new ListItem(pv, false)); // 2-column grid
            }
        }

        // Pressure sensors section
        if (!pressureItems.isEmpty()) {
            items.add(new ListItem("🔘 Pressure Sensors"));
            for (DecodedValue pv : pressureItems) {
                items.add(new ListItem(pv, false)); // 2-column grid
            }
        }

        // Fuel system section
        if (!fuelSystemItems.isEmpty()) {
            items.add(new ListItem("⛽ Fuel System"));
            for (DecodedValue pv : fuelSystemItems) {
                items.add(new ListItem(pv, false)); // 2-column grid
            }
        }

        // Oxygen sensors in specific section
        if (!oxygenSensorItems.isEmpty()) {
            items.add(new ListItem("💨 Oxygen Sensors"));
            for (DecodedValue pv : oxygenSensorItems) {
                items.add(new ListItem(pv, true)); // FULL WIDTH
            }
        }

        // Test/Monitor/System status fields in separate section
        if (!testStatusItems.isEmpty()) {
            items.add(new ListItem("📋 Readiness Monitors"));
            for (DecodedValue pv : testStatusItems) {
                items.add(new ListItem(pv, true)); // FULL WIDTH
            }
        }

        // Separate section for unidentified PIDs/VIDs
        if (!unidentifiedItems.isEmpty()) {
            items.add(new ListItem("❓ Unidentified PID/VID"));
            for (DecodedValue pv : unidentifiedItems) {
                items.add(new ListItem(pv, true)); // FULL WIDTH
            }
        }

        // GPS Telemetry moved to bottom
        if (!gpsItems.isEmpty()) {
            items.add(new ListItem("📍 GPS Telemetry"));
            for (DecodedValue pv : gpsItems) {
                items.add(new ListItem(pv, false)); // 2-column grid
            }
            // Add map preview tile at the end, when this build has a tile source (review P-9)
            if (com.obddroid.utils.MapTileConfig.isAvailable()) {
                ListItem mapTile = ListItem.createMapTile();
                items.add(mapTile);
                DebugLog.d("ObdRecyclerAdapter", "Added map tile to items list. Map tile isMap=" + mapTile.isMap);
            }
        }

        // Motion Telemetry at the very bottom
        if (!motionItems.isEmpty()) {
            items.add(new ListItem("📱 Motion Telemetry"));
            for (DecodedValue pv : motionItems) {
                items.add(new ListItem(pv, false)); // 2-column grid
            }
            // Add tilt indicator tile at the end
            ListItem tiltTile = ListItem.createTiltTile();
            items.add(tiltTile);
            DebugLog.d("ObdRecyclerAdapter", "Added tilt tile to items list. Tilt tile isTilt=" + tiltTile.isTilt);
        }

        // Log categorization summary
        DebugLog.d("ObdRecyclerAdapter", String.format(Locale.ROOT,
            "updateData summary: total=%d, diagnostic=%d, obd=%d, temp=%d, pressure=%d, fuel=%d, o2=%d, test=%d, unidentified=%d, gps=%d, motion=%d, finalItems=%d",
            pvList.size(), diagnosticItems.size(), obdItems.size(), temperatureItems.size(), pressureItems.size(),
            fuelSystemItems.size(), oxygenSensorItems.size(), testStatusItems.size(), unidentifiedItems.size(),
            gpsItems.size(), motionItems.size(), items.size()));

        RowUpdates.replaced(this, oldCount);
    }

    @Override
    public int getItemViewType(int position) {
        ListItem item = items.get(position);
        if (item.isHeader) {
            return VIEW_TYPE_HEADER;
        } else if (item.isMap) {
            return VIEW_TYPE_MAP;
        } else if (item.isTilt) {
            return VIEW_TYPE_TILT;
        } else if (item.isFullWidth) {
            return 2; // Full-width item type
        } else {
            return VIEW_TYPE_ITEM;
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == VIEW_TYPE_HEADER) {
            View view = LayoutInflater.from(context).inflate(R.layout.obd_section_header, parent, false);
            return new HeaderViewHolder(view);
        } else if (viewType == VIEW_TYPE_MAP) {
            // Map tile layout
            View view = LayoutInflater.from(context).inflate(R.layout.gps_map_tile, parent, false);
            return new MapViewHolder(view);
        } else if (viewType == VIEW_TYPE_TILT) {
            // Tilt indicator tile layout
            View view = LayoutInflater.from(context).inflate(R.layout.motion_tilt_tile, parent, false);
            return new TiltViewHolder(view);
        } else if (viewType == 2) {
            // Full-width layout for diagnostic tests
            View view = LayoutInflater.from(context).inflate(R.layout.obd_item_full_width, parent, false);
            return new ItemViewHolder(view);
        } else {
            // Grid tile layout
            View view = LayoutInflater.from(context).inflate(R.layout.obd_item_grid, parent, false);
            return new ItemViewHolder(view);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        ListItem item = items.get(position);
        DebugLog.d("ObdRecyclerAdapter", String.format(Locale.ROOT, "onBindViewHolder pos=%d, isHeader=%s, isMap=%s, holder=%s",
            position, item.isHeader, item.isMap, holder.getClass().getSimpleName()));

        if (holder instanceof HeaderViewHolder) {
            // Bind header
            HeaderViewHolder headerHolder = (HeaderViewHolder) holder;
            headerHolder.title.setText(item.headerTitle);

            // Make header span full width
            StaggeredGridLayoutManager.LayoutParams layoutParams =
                (StaggeredGridLayoutManager.LayoutParams) headerHolder.itemView.getLayoutParams();
            layoutParams.setFullSpan(true);

        } else if (holder instanceof MapViewHolder) {
            // Bind map tile - normal grid size (NOT full width)
            MapViewHolder mapHolder = (MapViewHolder) holder;

            // Load map with GPS coordinates from the GPS telemetry data
            loadMapForGpsData(mapHolder);

        } else if (holder instanceof TiltViewHolder) {
            // Bind tilt indicator tile - normal grid size (NOT full width)
            TiltViewHolder tiltHolder = (TiltViewHolder) holder;

            // Update tilt indicator with acceleration data from motion telemetry
            loadTiltDataForMotion(tiltHolder);

        } else if (holder instanceof ItemViewHolder) {
            // Bind data item
            ItemViewHolder itemHolder = (ItemViewHolder) holder;
            if (item.dataPv == null) return;
            // The newest value under the tile's key, so a refresh shows current readings
            DecodedValue pv = store.get(ValueKey.of(item.dataPv));
            if (pv == null) {
                pv = item.dataPv;
            }

            // Set full-width for test items
            StaggeredGridLayoutManager.LayoutParams layoutParams =
                (StaggeredGridLayoutManager.LayoutParams) itemHolder.itemView.getLayoutParams();
            layoutParams.setFullSpan(item.isFullWidth);

            // Description
            itemHolder.label.setText(labelOf(pv));

            // Value and unit in the unit system chosen in settings
            String fmtText;
            String unitText;
            if (pv.hasNumber()) {
                Units.Measurement m = Units.convert(pv.value(), pv.unit(), LiveValues.unitSystem(context));
                fmtText = String.format(Locale.US, "%." + pv.decimals() + "f", m.value);
                unitText = m.unit != null ? m.unit : "";
            } else {
                fmtText = pv.text() != null ? pv.text() : "";
                unitText = "";
            }
            itemHolder.value.setText(fmtText);
            itemHolder.units.setText(unitText);

            // Color coding
            int pidColor = ValuePalette.shared(context).colourFor(ValueKey.of(pv));
            itemHolder.value.setTextColor(pidColor);

            // Progress bar (optional)
            itemHolder.progressBar.setVisibility(View.GONE);

            // Selection state
            boolean isSelected = selectedPositions.contains(position);
            itemHolder.cardView.setCardBackgroundColor(isSelected ?
                Color.parseColor("#3D5AFE") :
                ContextCompat.getColor(context, R.color.background_secondary));

            // Click and long-click to toggle selection
            View.OnClickListener toggleListener = v -> toggleSelection(itemHolder.getBindingAdapterPosition());
            itemHolder.itemView.setOnClickListener(toggleListener);
            itemHolder.itemView.setOnLongClickListener(v -> {
                toggleSelection(itemHolder.getBindingAdapterPosition());
                return true;
            });
        }
    }

    public void toggleSelection(int position) {
        if (position < 0 || position >= items.size()) {
            return;
        }

        // Don't allow selection of headers
        if (items.get(position).isHeader) {
            return;
        }

        if (selectedPositions.contains(position)) {
            selectedPositions.remove(position);
        } else {
            selectedPositions.add(position);
        }

        RowUpdates.refreshed(this, position);

        if (selectionListener != null) {
            selectionListener.onSelectionChanged(selectedPositions.size());
        }
    }

    public void clearSelection() {
        selectedPositions.clear();
        RowUpdates.refreshed(this);
    }

    public int[] getSelectedPositions() {
        int[] positions = new int[selectedPositions.size()];
        int i = 0;
        for (int pos : selectedPositions) {
            positions[i++] = pos;
        }
        return positions;
    }

    /**
     * The keys of the values at the selected positions
     */
    public List<ValueKey> getSelectedItems() {
        List<ValueKey> selectedItems = new ArrayList<>();
        for (int pos : selectedPositions) {
            if (pos >= 0 && pos < items.size()) {
                ListItem item = items.get(pos);
                if (!item.isHeader && item.dataPv != null) {
                    selectedItems.add(ValueKey.of(item.dataPv));
                }
            }
        }
        return selectedItems;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    // Header ViewHolder
    public static class HeaderViewHolder extends RecyclerView.ViewHolder {
        TextView title;

        public HeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.section_title);
        }
    }

    // Map ViewHolder
    public static class MapViewHolder extends RecyclerView.ViewHolder {
        android.widget.ImageView mapPreview;
        long lastUpdateTime = 0;
        double lastLatitude = 0.0;
        double lastLongitude = 0.0;

        public MapViewHolder(@NonNull View itemView) {
            super(itemView);
            mapPreview = itemView.findViewById(R.id.map_preview);
            com.obddroid.utils.MapTileHelper.bindAttribution(mapPreview, itemView.findViewById(R.id.map_attribution));
        }
    }

    // Tilt Indicator ViewHolder
    public static class TiltViewHolder extends RecyclerView.ViewHolder {
        com.obddroid.ui.views.TiltIndicatorView tiltIndicator;

        public TiltViewHolder(@NonNull View itemView) {
            super(itemView);
            tiltIndicator = itemView.findViewById(R.id.tilt_indicator);
        }
    }

    // Item ViewHolder
    public static class ItemViewHolder extends RecyclerView.ViewHolder {
        CardView cardView;
        TextView label;
        TextView value;
        TextView units;
        ProgressBar progressBar;

        public ItemViewHolder(@NonNull View itemView) {
            super(itemView);
            cardView = (CardView) itemView;
            label = itemView.findViewById(R.id.obd_label);
            value = itemView.findViewById(R.id.obd_value);
            units = itemView.findViewById(R.id.obd_units);
            progressBar = itemView.findViewById(R.id.bar);
        }
    }

    /**
     * Load map tile with GPS coordinates from GPS telemetry data
     */
    private void loadMapForGpsData(MapViewHolder holder) {
        DebugLog.d("ObdRecyclerAdapter", "loadMapForGpsData called");

        try {
            // GPS latitude and longitude from the phone-sensor values in the store
            Double latValue = LiveValues.number(store, GpsTelemetryManager.LATITUDE);
            Double lonValue = LiveValues.number(store, GpsTelemetryManager.LONGITUDE);

            DebugLog.d("ObdRecyclerAdapter", String.format("GPS values: lat=%s, lon=%s", latValue, lonValue));

            if (latValue == null || lonValue == null) {
                android.util.Log.w("ObdRecyclerAdapter", "No GPS values yet");
                return;
            }
            double latitude = latValue;
            double longitude = lonValue;

            // Check if GPS coordinates are valid (not 0,0 or near 0,0 which indicates no GPS lock)
            if (Math.abs(latitude) < 0.0001 && Math.abs(longitude) < 0.0001) {
                DebugLog.d("ObdRecyclerAdapter", "Skipping map update - invalid GPS coordinates (0,0)");
                return;
            }

            // Calculate distance from last position (in degrees, rough approximation)
            double latDiff = Math.abs(latitude - holder.lastLatitude);
            double lonDiff = Math.abs(longitude - holder.lastLongitude);
            double distanceChanged = Math.sqrt(latDiff * latDiff + lonDiff * lonDiff);

            // Check if location changed significantly (>0.001 degrees ≈ 100 meters)
            boolean locationChangedSignificantly = distanceChanged > 0.001;

            // Check if enough time has passed
            long currentTime = System.currentTimeMillis();
            boolean enoughTimePassed = (currentTime - holder.lastUpdateTime) >= 15000;

            // Update if: first load, location changed significantly, or 15 seconds passed
            boolean shouldUpdate = (holder.lastUpdateTime == 0) || locationChangedSignificantly || enoughTimePassed;

            if (!shouldUpdate) {
                DebugLog.d("ObdRecyclerAdapter", "Skipping map update - no significant change");
                return;
            }

            DebugLog.d("ObdRecyclerAdapter", String.format(Locale.ROOT, "Loading map for coords: lat=%f, lon=%f (distance changed: %f)",
                latitude, longitude, distanceChanged));

            // Update tracking variables
            holder.lastUpdateTime = currentTime;
            holder.lastLatitude = latitude;
            holder.lastLongitude = longitude;

            // Load map tile at zoom level 15 (street level)
            com.obddroid.utils.MapTileHelper.loadMapTile(latitude, longitude, 15, holder.mapPreview);

            // Make map clickable to open external maps app
            holder.itemView.setOnClickListener(v -> openExternalMap(latitude, longitude));
        } catch (Exception e) {
            android.util.Log.e("ObdRecyclerAdapter", "Failed to load GPS map: " + e.getMessage(), e);
        }
    }

    /**
     * Open external maps app with GPS coordinates
     */
    private void openExternalMap(double latitude, double longitude) {
        try {
            android.net.Uri geoUri = android.net.Uri.parse(String.format(Locale.ROOT, "geo:%f,%f?z=15", latitude, longitude));
            android.content.Intent mapIntent = new android.content.Intent(android.content.Intent.ACTION_VIEW, geoUri);
            context.startActivity(mapIntent);
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            android.util.Log.e("ObdRecyclerAdapter", "Failed to open map: " + e.getMessage());
        }
    }

    /**
     * Load tilt indicator with acceleration data from motion telemetry
     */
    private void loadTiltDataForMotion(TiltViewHolder holder) {
        DebugLog.d("ObdRecyclerAdapter", "loadTiltDataForMotion called");

        try {
            // Acceleration X/Y from the phone-sensor values in the store
            Double accelX = LiveValues.number(store, SensorTelemetryManager.ACC_X);
            Double accelY = LiveValues.number(store, SensorTelemetryManager.ACC_Y);

            DebugLog.d("ObdRecyclerAdapter", String.format("Accel values: X=%s, Y=%s", accelX, accelY));

            if (accelX != null && accelY != null) {
                // Update the tilt indicator view
                holder.tiltIndicator.setAcceleration(accelX.floatValue(), accelY.floatValue());
            } else {
                android.util.Log.w("ObdRecyclerAdapter", "No acceleration values yet");
            }
        } catch (Exception e) {
            android.util.Log.e("ObdRecyclerAdapter", "Failed to load tilt data: " + e.getMessage(), e);
        }
    }
}
