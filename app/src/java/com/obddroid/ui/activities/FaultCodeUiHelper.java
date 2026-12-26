package com.obddroid.ui.activities;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.app.SearchManager;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.obddroid.R;
import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Units;
import com.obddroid.services.FaultCodeService;
import com.obddroid.services.ScannedCar;
import com.obddroid.ui.valueviews.ValueFormat;
import com.obddroid.utils.SnackbarHelper;
import com.obddroid.features.copilot.ui.CoPilotActivity;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * UI helper for displaying and interacting with fault code related dialogs.
 */
final class FaultCodeUiHelper
{
    private static final Logger log = Logger.getLogger(FaultCodeUiHelper.class.getName());
    private static final Map<String, String> NONDA_VIDEO_MAP = buildNondaVideoMap();

    private FaultCodeUiHelper()
    {
        // Utility class
    }

    /**
     * Show fault code options modal for FaultCodesActivity.
     * This is the new standalone Fault Codes page.
     */
    static void showFaultCodeOptionsModal(FaultCodesActivity activity,
                                          FaultCodeService.FaultCodeInfo faultCode)
    {
        boolean isConnected = LinkService.get().isVehicleReachable();

        LayoutInflater inflater = activity.getLayoutInflater();
        View dialogView = inflater.inflate(R.layout.dialog_fault_code_options, null);

        TextView codeNumber = dialogView.findViewById(R.id.fault_code_number);
        TextView codeDesc = dialogView.findViewById(R.id.fault_code_description);
        TextView codeType = dialogView.findViewById(R.id.fault_code_type);
        ImageView statusIcon = dialogView.findViewById(R.id.fault_code_status_icon);

        codeNumber.setText(faultCode.code);
        codeDesc.setText(faultCode.description);

        // Set code type and icon based on pending status
        if (faultCode.isPending)
        {
            codeType.setText(R.string.fault_code_pending_code);
            statusIcon.setImageResource(android.R.drawable.ic_menu_recent_history);
            statusIcon.setColorFilter(Color.parseColor("#FF9800"));
        }
        else
        {
            codeType.setText(R.string.common_confirmed_code);
            statusIcon.setImageResource(android.R.drawable.ic_menu_myplaces);
            statusIcon.setColorFilter(Color.parseColor("#F57C00"));
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(dialogView)
                .create();

        // Set transparent background to prevent white corners
        if (dialog.getWindow() != null)
        {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        View freezeFrameOption = dialogView.findViewById(R.id.option_freeze_frame);
        View searchOption = dialogView.findViewById(R.id.option_search_web);
        View nondaOption = dialogView.findViewById(R.id.option_watch_nonda);
        View askCopilotOption = dialogView.findViewById(R.id.option_ask_ai);
        View copyOption = dialogView.findViewById(R.id.option_copy_code);
        Button closeButton = dialogView.findViewById(R.id.btn_close);

        TextView freezeStatus = dialogView.findViewById(R.id.freeze_frame_status);
        if (!isConnected || !faultCode.mayHaveFreeze)
        {
            if (freezeStatus != null)
            {
                freezeStatus.setText(!isConnected ? "Connect to vehicle first" : "No freeze frame available");
            }
            freezeFrameOption.setAlpha(0.5f);
            freezeFrameOption.setEnabled(false);
        }
        else
        {
            freezeFrameOption.setOnClickListener(v ->
            {
                dialog.dismiss();
                showFreezeFrameDialogForCode(activity, faultCode, () -> 0);
            });
        }

        searchOption.setOnClickListener(v ->
        {
            dialog.dismiss();
            searchFaultCodeOnWeb(activity, faultCode.code);
        });

        if (nondaOption != null)
        {
            TextView nondaStatus = dialogView.findViewById(R.id.nonda_video_status);
            boolean hasDirectVideo = hasDirectNondaVideo(faultCode.code);
            if (nondaStatus != null)
            {
                nondaStatus.setText(hasDirectVideo
                        ? "Watch nonda's step-by-step guide"
                        : "Search nonda's channel for this code");
            }

            nondaOption.setOnClickListener(v ->
            {
                dialog.dismiss();
                String videoUrl = getNondaVideoUrl(faultCode.code);
                if (videoUrl == null)
                {
                    SnackbarHelper.showWarning(activity, "Could not open YouTube for this code");
                    return;
                }
                if (!hasDirectVideo)
                {
                    SnackbarHelper.showInfo(activity, "Opening nonda search results for " + faultCode.code);
                }
                launchNondaVideo(activity, videoUrl);
            });
        }

        // Ask CoPilot - launches CoPilot with fault code context; hidden in builds without CoPilot
        if (askCopilotOption != null && !CoPilotFeature.isBuilt())
        {
            askCopilotOption.setVisibility(View.GONE);
        }
        else if (askCopilotOption != null)
        {
            askCopilotOption.setOnClickListener(v ->
            {
                dialog.dismiss();
                launchCoPilotForFaultCode(activity, faultCode.code, faultCode.description);
            });
        }

        copyOption.setOnClickListener(v ->
        {
            copyFaultCodeToClipboard(activity, faultCode.code, faultCode.description);
            dialog.dismiss();
        });

        closeButton.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    /**
     * Show fault code options modal for MainActivity.
     * This is the legacy implementation.
     */
    /** The options modal for a code on the main screen's fault code list. */
    static void showFaultCodeOptionsModal(MainActivity activity,
                                          String code,
                                          String description,
                                          FaultCodeService.CodeType type)
    {
        LayoutInflater inflater = activity.getLayoutInflater();
        View dialogView = inflater.inflate(R.layout.dialog_fault_code_options, null);

        TextView codeNumber = dialogView.findViewById(R.id.fault_code_number);
        TextView codeDesc = dialogView.findViewById(R.id.fault_code_description);
        TextView codeType = dialogView.findViewById(R.id.fault_code_type);
        ImageView statusIcon = dialogView.findViewById(R.id.fault_code_status_icon);

        codeNumber.setText(code);
        codeDesc.setText(description);

        switch (type)
        {
            case PENDING:
                codeType.setText(R.string.fault_code_pending_code);
                statusIcon.setImageResource(android.R.drawable.ic_menu_recent_history);
                statusIcon.setColorFilter(Color.parseColor("#FF9800"));
                break;
            case PERMANENT:
                codeType.setText(R.string.fault_code_permanent_code);
                statusIcon.setImageResource(android.R.drawable.ic_dialog_alert);
                statusIcon.setColorFilter(Color.parseColor("#F44336"));
                break;
            default:
                codeType.setText(R.string.common_confirmed_code);
                statusIcon.setImageResource(android.R.drawable.ic_menu_myplaces);
                statusIcon.setColorFilter(Color.parseColor("#F57C00"));
                break;
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(dialogView)
                .create();

        // Set transparent background to prevent white corners
        if (dialog.getWindow() != null)
        {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        View freezeFrameOption = dialogView.findViewById(R.id.option_freeze_frame);
        View searchOption = dialogView.findViewById(R.id.option_search_web);
        View nondaOption = dialogView.findViewById(R.id.option_watch_nonda);
        View askCopilotOption = dialogView.findViewById(R.id.option_ask_ai);
        View copyOption = dialogView.findViewById(R.id.option_copy_code);
        Button closeButton = dialogView.findViewById(R.id.btn_close);

        boolean canViewFreezeFrames = LinkService.get().isVehicleReachable();

        TextView freezeStatus = dialogView.findViewById(R.id.freeze_frame_status);
        if (!canViewFreezeFrames)
        {
            if (freezeStatus != null)
            {
                freezeStatus.setText(R.string.fault_code_connect_to_vehicle_first);
            }
            freezeFrameOption.setAlpha(0.5f);
            freezeFrameOption.setEnabled(false);
        }
        else
        {
            freezeFrameOption.setOnClickListener(v ->
            {
                dialog.dismiss();
                showFreezeFrameDialog(activity, code, description, () -> 0);
            });
        }

        searchOption.setOnClickListener(v ->
        {
            dialog.dismiss();
            searchFaultCodeOnWeb(activity, code);
        });

        if (nondaOption != null)
        {
            TextView nondaStatus = dialogView.findViewById(R.id.nonda_video_status);
            boolean hasDirectVideo = hasDirectNondaVideo(code);
            if (nondaStatus != null)
            {
                nondaStatus.setText(hasDirectVideo
                        ? "Watch nonda's step-by-step guide"
                        : "Search nonda's channel for this code");
            }

            nondaOption.setOnClickListener(v ->
            {
                dialog.dismiss();
                String videoUrl = getNondaVideoUrl(code);
                if (videoUrl == null)
                {
                    SnackbarHelper.showWarning(activity, "Could not open YouTube for this code");
                    return;
                }
                if (!hasDirectVideo)
                {
                    SnackbarHelper.showInfo(activity, "Opening nonda search results for " + code);
                }
                launchNondaVideo(activity, videoUrl);
            });
        }

        // Ask CoPilot - launches CoPilot with fault code context; hidden in builds without CoPilot
        if (askCopilotOption != null && !CoPilotFeature.isBuilt())
        {
            askCopilotOption.setVisibility(View.GONE);
        }
        else if (askCopilotOption != null)
        {
            askCopilotOption.setOnClickListener(v ->
            {
                dialog.dismiss();
                launchCoPilotForFaultCode(activity, code, description);
            });
        }

        copyOption.setOnClickListener(v ->
        {
            copyFaultCodeToClipboard(activity, code, description);
            dialog.dismiss();
        });

        closeButton.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    /**
     * Shows freeze frame 0: the vehicle's values when the ECU stored the frame, read through the
     * active link. When another code stored it, the heading names that code.
     *
     * @param refusal the text that says why the frame may not be read now, or 0; asked before each read
     */
    private static void showFreezeFrameDialog(AppCompatActivity activity, String code, String description,
                                              IntSupplier refusal)
    {
        try
        {
            LayoutInflater inflater = activity.getLayoutInflater();
            View dialogView = inflater.inflate(R.layout.dialog_freeze_frame_data, null);

            TextView codeText = dialogView.findViewById(R.id.freeze_frame_code);
            String heading = activity.getString(R.string.fault_code_with_description_format, code, description);
            codeText.setText(heading);

            View loadingContainer = dialogView.findViewById(R.id.loading_container);
            View dataContainer = dialogView.findViewById(R.id.data_container);
            View noDataContainer = dialogView.findViewById(R.id.no_data_container);
            LinearLayout dataList = dialogView.findViewById(R.id.freeze_frame_data_list);
            Button closeButton = dialogView.findViewById(R.id.btn_close);
            Button refreshButton = dialogView.findViewById(R.id.btn_refresh);

            AlertDialog freezeDialog = new AlertDialog.Builder(activity)
                    .setView(dialogView)
                    .create();

            // Set transparent background to prevent white corners
            if (freezeDialog.getWindow() != null)
            {
                freezeDialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            }

            closeButton.setOnClickListener(v -> freezeDialog.dismiss());

            Runnable load = () ->
            {
                int refused = refusal.getAsInt();
                if (refused != 0)
                {
                    freezeDialog.dismiss();
                    SnackbarHelper.showWarning(activity, activity.getString(refused));
                    return;
                }
                loadingContainer.setVisibility(View.VISIBLE);
                dataContainer.setVisibility(View.GONE);
                noDataContainer.setVisibility(View.GONE);
                dataList.removeAllViews();
                codeText.setText(heading);
                refreshButton.setVisibility(View.GONE);

                // The callback runs on the main thread.
                LinkService.get().link().freezeFrame(0, (ObdResult<FreezeFrame> result) ->
                {
                    if (!freezeDialog.isShowing())
                    {
                        return;
                    }
                    loadingContainer.setVisibility(View.GONE);
                    refreshButton.setVisibility(View.VISIBLE);
                    FreezeFrame frame = result.isOk() ? result.value() : null;
                    if (frame != null && frame.exists() && !frame.values().isEmpty())
                    {
                        String owners = freezeFrameOwners(code, frame.values());
                        if (owners != null)
                        {
                            codeText.setText(activity.getString(
                                    R.string.freeze_frame_stored_for_format, heading, owners));
                        }
                        populateFreezeFrameList(activity, dataList, frame);
                        dataContainer.setVisibility(View.VISIBLE);
                        noDataContainer.setVisibility(View.GONE);
                    }
                    else
                    {
                        log.info("Freeze frame: none available (" + (result.isOk() ? "empty" : result.error()) + ")");
                        noDataContainer.setVisibility(View.VISIBLE);
                    }
                });
            };

            refreshButton.setOnClickListener(v -> load.run());

            freezeDialog.show();
            load.run();
            if (freezeDialog.getWindow() != null)
            {
                freezeDialog.getWindow().setLayout(
                        (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.9),
                        (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.7));
            }
        }
        catch (Exception e)
        {
            log.log(Level.SEVERE, "Show freeze frame modal", e);
            SnackbarHelper.showError(activity, "Error showing freeze frame data: " + e.getMessage());
        }
    }

    /**
     * The codes a freeze frame was stored for, or null when it belongs to this code alone or names
     * no code. Each control unit answers with its own frame, so there can be more than one.
     */
    static String freezeFrameOwners(String code, List<DecodedValue> frameValues)
    {
        Set<String> owners = new LinkedHashSet<>();
        for (DecodedValue v : frameValues)
        {
            if (v.dtc() != null)
            {
                owners.add(v.dtc().code());
            }
        }
        if (owners.isEmpty() || (owners.size() == 1 && owners.iterator().next().equalsIgnoreCase(code)))
        {
            return null;
        }
        return String.join(", ", owners);
    }

    private static void populateFreezeFrameList(Context context,
                                                LinearLayout dataList,
                                                FreezeFrame frame)
    {
        LayoutInflater inflater = LayoutInflater.from(context);
        Units.UnitSystem system = LiveValues.unitSystem(context);
        for (DecodedValue v : frame.values())
        {
            View itemView = inflater.inflate(R.layout.freeze_frame_data_item, dataList, false);
            TextView label = itemView.findViewById(R.id.data_label);
            TextView value = itemView.findViewById(R.id.data_value);

            String labelText = v.name();
            if (labelText == null || labelText.trim().isEmpty())
            {
                labelText = String.format(Locale.US, "PID 0x%02X", v.pid());
            }
            label.setText(labelText);
            value.setText(freezeFrameText(v, system, Locale.getDefault()));
            dataList.addView(itemView);
        }
    }

    /** A freeze frame value with its unit, in the units and the number format Live Data shows it in. */
    static String freezeFrameText(DecodedValue v, Units.UnitSystem system, Locale locale)
    {
        if (!v.isAvailable())
        {
            return "N/A";
        }
        if (!v.hasNumber())
        {
            return v.display(system);
        }
        Units.Measurement m = Units.convert(v.value(), v.unit(), system);
        String number = ValueFormat.number(m.value, v.decimals(), locale);
        return m.unit == null || m.unit.isEmpty() ? number : number + " " + m.unit;
    }

    private static void searchFaultCodeOnWeb(Context context, String code)
    {
        try
        {
            Intent intent = new Intent(Intent.ACTION_WEB_SEARCH);
            intent.putExtra(SearchManager.QUERY, "OBD " + code);
            context.startActivity(intent);
        }
        catch (ActivityNotFoundException | SecurityException e)
        {
            log.log(Level.SEVERE, "WebSearch DFC", e);
            SnackbarHelper.showError(context, e.getMessage());
        }
    }

    private static void copyFaultCodeToClipboard(Context context, String code, String description)
    {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null)
        {
            SnackbarHelper.showWarning(context, "Clipboard not available on this device");
            return;
        }

        String text = code + " - " + description;
        ClipData clip = ClipData.newPlainText("OBD Fault Code", text);
        clipboard.setPrimaryClip(clip);
        SnackbarHelper.showSuccess(context, "Copied: " + code);
    }

    static boolean hasDirectNondaVideo(String faultCode)
    {
        String normalized = normalizeFaultCode(faultCode);
        return normalized != null && NONDA_VIDEO_MAP.containsKey(normalized);
    }

    static String getNondaVideoUrl(String faultCode)
    {
        String normalized = normalizeFaultCode(faultCode);
        if (normalized == null)
        {
            return null;
        }

        String direct = NONDA_VIDEO_MAP.get(normalized);
        if (direct != null)
        {
            return direct;
        }

        String encodedQuery = Uri.encode("nonda " + normalized);
        return "https://www.youtube.com/results?search_query=" + encodedQuery;
    }

    private static void launchNondaVideo(Context context, String url)
    {
        try
        {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            context.startActivity(intent);
        }
        catch (ActivityNotFoundException | SecurityException ex)
        {
            log.log(Level.WARNING, "Failed to open nonda video link: " + url, ex);
            SnackbarHelper.showError(context, "Unable to open YouTube. Please try again later.");
        }
    }

    private static String normalizeFaultCode(String faultCode)
    {
        if (faultCode == null)
        {
            return null;
        }
        String trimmed = faultCode.trim();
        if (trimmed.isEmpty())
        {
            return null;
        }
        return trimmed.toUpperCase(Locale.US);
    }

    private static Map<String, String> buildNondaVideoMap()
    {
        Map<String, String> map = new HashMap<>();
        addNondaVideo(map, "P0030", "https://www.youtube.com/watch?v=Slk-wbFSOdg");
        addNondaVideo(map, "P0031", "https://www.youtube.com/watch?v=Slk-wbFSOdg");
        addNondaVideo(map, "P0032", "https://www.youtube.com/watch?v=Slk-wbFSOdg");
        addNondaVideo(map, "P0036", "https://www.youtube.com/watch?v=L8PMVL1bIyU");
        addNondaVideo(map, "P0037", "https://www.youtube.com/watch?v=L8PMVL1bIyU");
        addNondaVideo(map, "P0038", "https://www.youtube.com/watch?v=L8PMVL1bIyU");
        addNondaVideo(map, "P0050", "https://www.youtube.com/watch?v=YpW4LPtOtqM");
        addNondaVideo(map, "P0051", "https://www.youtube.com/watch?v=YpW4LPtOtqM");
        addNondaVideo(map, "P0052", "https://www.youtube.com/watch?v=YpW4LPtOtqM");
        addNondaVideo(map, "P0056", "https://www.youtube.com/watch?v=F1PgHzhgsto");
        addNondaVideo(map, "P0057", "https://www.youtube.com/watch?v=F1PgHzhgsto");
        addNondaVideo(map, "P0058", "https://www.youtube.com/watch?v=F1PgHzhgsto");
        addNondaVideo(map, "P0059", "https://www.youtube.com/watch?v=xxidKT-s-yU");
        addNondaVideo(map, "P0060", "https://www.youtube.com/watch?v=xxidKT-s-yU");
        addNondaVideo(map, "P0061", "https://www.youtube.com/watch?v=xxidKT-s-yU");
        addNondaVideo(map, "P0062", "https://www.youtube.com/watch?v=geRCXs2RjDo");
        addNondaVideo(map, "P0063", "https://www.youtube.com/watch?v=geRCXs2RjDo");
        addNondaVideo(map, "P0064", "https://www.youtube.com/watch?v=geRCXs2RjDo");
        addNondaVideo(map, "P0110", "https://www.youtube.com/watch?v=3LBsXeKMZX8");
        addNondaVideo(map, "P0111", "https://www.youtube.com/watch?v=3LBsXeKMZX8");
        addNondaVideo(map, "P0112", "https://www.youtube.com/watch?v=3LBsXeKMZX8");
        addNondaVideo(map, "P0113", "https://www.youtube.com/watch?v=3LBsXeKMZX8");
        addNondaVideo(map, "P0114", "https://www.youtube.com/watch?v=3LBsXeKMZX8");
        addNondaVideo(map, "P0300", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0301", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0302", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0303", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0304", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0305", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0306", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0307", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0308", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0309", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0310", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0311", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0312", "https://www.youtube.com/watch?v=-3dBSdomeDM");
        addNondaVideo(map, "P0420", "https://www.youtube.com/watch?v=ESGuybe1Usw");
        addNondaVideo(map, "P0430", "https://www.youtube.com/watch?v=ESGuybe1Usw");
        addNondaVideo(map, "P0450", "https://www.youtube.com/watch?v=sO_uZsiuFD4");
        addNondaVideo(map, "P0451", "https://www.youtube.com/watch?v=sO_uZsiuFD4");
        addNondaVideo(map, "P0452", "https://www.youtube.com/watch?v=sO_uZsiuFD4");
        addNondaVideo(map, "P0453", "https://www.youtube.com/watch?v=sO_uZsiuFD4");
        addNondaVideo(map, "P0454", "https://www.youtube.com/watch?v=sO_uZsiuFD4");
        return Collections.unmodifiableMap(map);
    }

    private static void addNondaVideo(Map<String, String> map, String code, String url)
    {
        if (code == null || url == null)
        {
            return;
        }
        map.put(code.toUpperCase(Locale.US), url);
    }

    static void showFreezeFrameDialogForCode(AppCompatActivity activity,
                                              FaultCodeService.FaultCodeInfo faultCode,
                                              IntSupplier refusal)
    {
        showFreezeFrameDialog(activity, faultCode.code, faultCode.description, refusal);
    }

    /** For a code of the car connected now. */
    static void launchCoPilotForFaultCode(AppCompatActivity activity, String code, String description)
    {
        launchCoPilotForFaultCode(activity, code, description, ScannedCar.connectedNow().name());
    }

    /** What CoPilot is asked about a code; carName is the car it was read from, or null if not known. */
    static String coPilotMessage(String code, String description, String carName)
    {
        StringBuilder message = new StringBuilder();
        message.append("I have a fault code: ").append(code);
        if (description != null && !description.isEmpty())
        {
            message.append(" - ").append(description);
        }
        if (carName != null)
        {
            message.append("\n\nVehicle: ").append(carName);
        }
        message.append("\n\nCan you analyze this code and tell me what it means, what might be causing it, and what I should do?");
        return message.toString();
    }

    /**
     * Launch CoPilot with a pre-filled message about the fault code.
     * This allows the Agent API to analyze the code with full conversation context and tool access.
     */
    static void launchCoPilotForFaultCode(AppCompatActivity activity, String code, String description,
                                          String carName)
    {
        try
        {
            Intent intent = new Intent(activity, CoPilotActivity.class);
            intent.putExtra(CoPilotActivity.EXTRA_INITIAL_MESSAGE, coPilotMessage(code, description, carName));
            activity.startActivity(intent);
        }
        catch (Exception e)
        {
            log.log(Level.SEVERE, "Failed to launch CoPilot", e);
            SnackbarHelper.showError(activity, "Error launching CoPilot: " + e.getMessage());
        }
    }
}
