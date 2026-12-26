package com.obddroid.ui.activities;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.app.SearchManager;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.obddroid.R;
import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.services.FaultCodeService.CodeType;
import com.obddroid.services.ScannedCar;
import com.obddroid.ui.components.VehicleInfoFooter;
import com.obddroid.utils.SnackbarHelper;
import com.obddroid.utils.SystemBarColors;

import java.util.Date;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Activity for displaying detailed information and actions for a specific fault code.
 * Provides options to view freeze frame, search web, watch videos, ask AI, and copy code.
 * Web searches and CoPilot get the year, make and model of the car the code was read from, which is
 * not always the car connected now.
 */
public class FaultCodeDetailsActivity extends AppCompatActivity {

    private static final Logger log = Logger.getLogger(FaultCodeDetailsActivity.class.getSimpleName());

    // Intent extras keys
    public static final String EXTRA_FAULT_CODE = "fault_code";
    public static final String EXTRA_FAULT_DESCRIPTION = "fault_description";
    /** The name of the {@link CodeType}. */
    public static final String EXTRA_CODE_TYPE = "code_type";
    public static final String EXTRA_HAS_FREEZE = "has_freeze";
    public static final String EXTRA_ECU = "ecu";
    /** The {@link ScannedCar} the code was read from. */
    public static final String EXTRA_CAR = "car";

    // UI components
    private ImageView statusIcon;
    private TextView codeNumber;
    private TextView codeDescription;
    private TextView codeType;
    private LinearLayout freezeFrameOption;
    private LinearLayout searchWebOption;
    private LinearLayout nondaVideoOption;
    private LinearLayout askAiOption;
    private LinearLayout copyCodeOption;
    private TextView freezeFrameStatus;
    private TextView nondaVideoStatus;
    private TextView askAiStatus;
    private VehicleInfoFooter vehicleInfoFooter;

    // Fault code data
    private String faultCode;
    private String faultDescription;
    private CodeType type;
    private boolean hasFreeze;
    private int ecu;
    private ScannedCar car;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fault_code_details);

        SystemBarColors.setNavigationBar(getWindow(), ContextCompat.getColor(this, R.color.background_secondary));

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.fault_codes_details_title);
        }

        // Get fault code data from intent
        Intent intent = getIntent();
        faultCode = intent.getStringExtra(EXTRA_FAULT_CODE);
        faultDescription = intent.getStringExtra(EXTRA_FAULT_DESCRIPTION);
        type = typeOf(intent.getStringExtra(EXTRA_CODE_TYPE));
        hasFreeze = intent.getBooleanExtra(EXTRA_HAS_FREEZE, false);
        ecu = intent.getIntExtra(EXTRA_ECU, -1);
        car = carOf(intent);

        if (faultCode == null || faultDescription == null) {
            log.severe("FaultCodeDetailsActivity started without required extras");
            finish();
            return;
        }

        initializeViews();
        setupFaultCodeInfo();
        setupClickListeners();
        setupVehicleFooter();
    }

    private void initializeViews() {
        statusIcon = findViewById(R.id.fault_code_status_icon);
        codeNumber = findViewById(R.id.fault_code_number);
        codeDescription = findViewById(R.id.fault_code_description);
        codeType = findViewById(R.id.fault_code_type);
        freezeFrameOption = findViewById(R.id.option_freeze_frame);
        searchWebOption = findViewById(R.id.option_search_web);
        nondaVideoOption = findViewById(R.id.option_watch_nonda);
        askAiOption = findViewById(R.id.option_ask_ai);
        copyCodeOption = findViewById(R.id.option_copy_code);
        freezeFrameStatus = findViewById(R.id.freeze_frame_status);
        nondaVideoStatus = findViewById(R.id.nonda_video_status);
        askAiStatus = findViewById(R.id.ask_ai_status);
    }

    private void setupFaultCodeInfo() {
        codeNumber.setText(faultCode);
        codeDescription.setText(faultDescription);

        codeType.setText(typeText(type));
        if (type == CodeType.PENDING) {
            statusIcon.setImageResource(android.R.drawable.ic_menu_recent_history);
            statusIcon.setColorFilter(Color.parseColor("#FF9800"));
        } else {
            statusIcon.setImageResource(android.R.drawable.ic_menu_myplaces);
            statusIcon.setColorFilter(Color.parseColor("#F57C00"));
        }
    }

    /** The car an intent names; one that nothing is known of, so never the connected one, if it names none. */
    @SuppressWarnings("deprecation")
    private static ScannedCar carOf(Intent intent) {
        ScannedCar car = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? intent.getSerializableExtra(EXTRA_CAR, ScannedCar.class)
                : (ScannedCar) intent.getSerializableExtra(EXTRA_CAR);
        return car != null ? car : new ScannedCar(null, null, new Date());
    }

    /** The type an intent names; confirmed when it names none. */
    static CodeType typeOf(String name) {
        for (CodeType type : CodeType.values()) {
            if (type.name().equals(name)) {
                return type;
            }
        }
        return CodeType.CONFIRMED;
    }

    /** What the page calls a code of this type. */
    static int typeText(CodeType type) {
        switch (type) {
            case PERMANENT:
                return R.string.fault_codes_type_permanent;
            case PENDING:
                return R.string.fault_codes_type_pending;
            default:
                return R.string.fault_codes_type_confirmed;
        }
    }

    private void setupClickListeners() {
        // Freeze Frame Option
        int refusal = freezeFrameRefusal(car.connected(), hasFreeze);
        if (refusal != 0) {
            freezeFrameStatus.setText(refusal);
            freezeFrameOption.setAlpha(0.5f);
            freezeFrameOption.setEnabled(false);
            freezeFrameOption.setClickable(false);
        } else {
            freezeFrameOption.setOnClickListener(v -> showFreezeFrame());
        }

        // Search Web Option
        searchWebOption.setOnClickListener(v -> searchFaultCodeOnWeb());

        // Nonda Video Option
        boolean hasDirectVideo = FaultCodeUiHelper.hasDirectNondaVideo(faultCode);
        nondaVideoStatus.setText(hasDirectVideo ?
                R.string.fault_codes_nonda_watch_guide :
                R.string.fault_codes_nonda_search_channel);
        nondaVideoOption.setOnClickListener(v -> openNondaVideo());

        // Ask CoPilot Option - launches CoPilot with fault code context; the row and its divider are
        // gone in builds without CoPilot (obd-jln.7)
        if (CoPilotFeature.isBuilt()) {
            askAiOption.setOnClickListener(v -> askCoPilotAboutCode());
        } else {
            askAiOption.setVisibility(View.GONE);
            View askAiDivider = findViewById(R.id.divider_ask_ai);
            if (askAiDivider != null) {
                askAiDivider.setVisibility(View.GONE);
            }
        }

        // Copy Code Option
        copyCodeOption.setOnClickListener(v -> copyCodeToClipboard());
    }

    /** Why the freeze frame of the code cannot be read from what is connected, or 0 if it can. */
    static int freezeFrameRefusal(ScannedCar.Connected connected, boolean hasFreeze) {
        switch (connected) {
            case NONE:
                return R.string.fault_codes_freeze_connect_first;
            case OTHER_CAR:
                return R.string.fault_codes_freeze_other_car;
            default:
                return hasFreeze ? 0 : R.string.fault_codes_freeze_not_available;
        }
    }

    private void setupVehicleFooter() {
        vehicleInfoFooter = findViewById(R.id.vehicle_footer);
        if (vehicleInfoFooter != null) {
            vehicleInfoFooter.attachBackHandler(this);
            vehicleInfoFooter.setOverlayView(findViewById(R.id.footer_overlay));
        }
    }

    private void showFreezeFrame() {
        // Use the helper method from FaultCodeUiHelper to show freeze frame
        // Create a FaultCodeInfo object to pass to the helper
        com.obddroid.services.FaultCodeService.FaultCodeInfo faultCodeInfo =
                new com.obddroid.services.FaultCodeService.FaultCodeInfo(
                        faultCode, faultDescription, type == CodeType.PENDING, hasFreeze, ecu, type);

        FaultCodeUiHelper.showFreezeFrameDialogForCode(this, faultCodeInfo,
                () -> freezeFrameRefusal(car.connected(), hasFreeze));
    }

    private void searchFaultCodeOnWeb() {
        try {
            String query = searchQuery(faultCode, carName());
            log.info("Searching web for: " + query);

            Intent intent = new Intent(Intent.ACTION_WEB_SEARCH);
            intent.putExtra(SearchManager.QUERY, query);
            startActivity(intent);
        } catch (Exception e) {
            log.log(Level.SEVERE, "Failed to search web for fault code", e);
            SnackbarHelper.showError(this, getString(R.string.fault_codes_web_search_failed));
        }
    }

    /** The name of the car the code was read from, also if its VIN was decoded after the scan; or null. */
    private String carName() {
        return car.namedBy(ScannedCar.connectedNow()).name();
    }

    /** The code, after the year, make and model of its car when they are known. */
    static String searchQuery(String code, String carName) {
        return carName == null ? code : capitalizeWords(carName) + " " + code;
    }

    /**
     * Capitalizes the first letter of each word in a string and removes dashes.
     * Handles cases like:
     * - "HONDA CIVIC" -> "Honda Civic"
     * - "MERCEDES-BENZ" -> "Mercedes Benz"
     * - "mercedes-benz" -> "Mercedes Benz"
     */
    private static String capitalizeWords(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }

        // Replace dashes with spaces for better search results
        text = text.replace('-', ' ');

        StringBuilder result = new StringBuilder();
        boolean capitalizeNext = true;

        for (char c : text.toCharArray()) {
            if (Character.isWhitespace(c)) {
                result.append(c);
                capitalizeNext = true;
            } else if (capitalizeNext) {
                result.append(Character.toUpperCase(c));
                capitalizeNext = false;
            } else {
                result.append(Character.toLowerCase(c));
            }
        }

        return result.toString();
    }

    private void openNondaVideo() {
        String videoUrl = FaultCodeUiHelper.getNondaVideoUrl(faultCode);
        if (videoUrl == null) {
            SnackbarHelper.showWarning(this, getString(R.string.fault_codes_nonda_not_found));
            return;
        }

        boolean hasDirectVideo = FaultCodeUiHelper.hasDirectNondaVideo(faultCode);
        if (!hasDirectVideo) {
            SnackbarHelper.showInfo(this,
                    getString(R.string.fault_codes_nonda_searching, faultCode),
                    SnackbarHelper.Duration.SHORT);
        }

        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(videoUrl));
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            log.log(Level.SEVERE, "Failed to open nonda video", e);
            SnackbarHelper.showError(this, getString(R.string.fault_codes_nonda_failed));
        }
    }

    private void askCoPilotAboutCode() {
        FaultCodeUiHelper.launchCoPilotForFaultCode(this, faultCode, faultDescription, carName());
    }

    private void copyCodeToClipboard() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            String text = faultCode + " - " + faultDescription;
            ClipData clip = ClipData.newPlainText("OBD Fault Code", text);
            clipboard.setPrimaryClip(clip);
            SnackbarHelper.showSuccess(this,
                    getString(R.string.fault_codes_copied, faultCode),
                    SnackbarHelper.Duration.SHORT);
        } else {
            SnackbarHelper.showError(this, getString(R.string.fault_codes_copy_failed));
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
