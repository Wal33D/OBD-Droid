package com.obddroid.ui.activities;

import android.app.Activity;

import com.obddroid.R;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * How each card of {@link DashboardCards#ALL} looks on the main screen, and what a tap or a long
 * press on it does (docs/ui-spec.md 3.1).
 */
final class HomeCards {

    /** Label and icon of one card. */
    static final class Look {
        final int viewId;
        final int labelRes;
        final int iconRes;
        final int circleRes;

        Look(int viewId, int labelRes, int iconRes, int circleRes) {
            this.viewId = viewId;
            this.labelRes = labelRes;
            this.iconRes = iconRes;
            this.circleRes = circleRes;
        }
    }

    /** What a card asks the screen to do. */
    interface Host {
        void openActivity(Class<? extends Activity> target);

        /** The Test Control card. */
        void openTestControl();

        /** Show a card's explanation. */
        void explain(String title, String text);

        /** A string resource's text. */
        String text(int res);
    }

    static final List<Look> LOOKS = Collections.unmodifiableList(Arrays.asList(
            new Look(R.id.card_live_data, R.string.home_card_live_data,
                    R.drawable.ic_dashboard_live_data, R.drawable.circle_background_live_data),
            new Look(R.id.card_test_control, R.string.home_card_test_control,
                    R.drawable.ic_dashboard_test_control, R.drawable.circle_background_test_control),
            new Look(R.id.card_fault_codes, R.string.home_card_fault_codes,
                    R.drawable.ic_dashboard_fault_codes, R.drawable.circle_background_fault_codes),
            new Look(R.id.card_fuel_economy, R.string.home_card_fuel_economy,
                    R.drawable.ic_dashboard_fuel_economy, R.drawable.circle_background_fuel_economy),
            new Look(R.id.card_emissions, R.string.home_card_emissions,
                    R.drawable.ic_emissions, R.drawable.circle_background_emissions),
            new Look(R.id.card_vehicle_history, R.string.home_card_vehicle_history,
                    R.drawable.ic_dashboard_vehicle_history, R.drawable.circle_background_vehicle_history),
            new Look(R.id.card_vehicle_recalls, R.string.home_card_recalls,
                    R.drawable.ic_dashboard_recalls, R.drawable.circle_background_recalls),
            new Look(R.id.card_ecu_list, R.string.home_card_ecu_list,
                    R.drawable.ic_obd_adapter, R.drawable.circle_background_ecu_list),
            new Look(R.id.card_vehicle_info, R.string.home_card_vehicle_info,
                    R.drawable.ic_dashboard_vehicle_info, R.drawable.circle_background_vehicle_info),
            new Look(R.id.card_copilot, R.string.home_card_copilot,
                    R.drawable.ic_ai_24, R.drawable.circle_background_copilot),
            new Look(R.id.card_full_scan, R.string.home_card_full_scan,
                    R.drawable.ic_search_24, R.drawable.circle_background_full_scan),
            new Look(R.id.card_track_mode, R.string.home_card_track_mode,
                    R.drawable.ic_flag_24, R.drawable.circle_background_track_mode)
    ));

    private HomeCards() {
    }

    /** The look of the card with this view id, or null. */
    static Look lookFor(int viewId) {
        for (Look look : LOOKS) {
            if (look.viewId == viewId) {
                return look;
            }
        }
        return null;
    }

    /** A tap: open the card's activity, or the Test Control view. */
    static void onTap(DashboardCards.Card card, Host host) {
        if (card.target != null) {
            host.openActivity(card.target);
        } else {
            host.openTestControl();
        }
    }

    /** A long press: the card's explanation. */
    static void onLongPress(DashboardCards.Card card, Host host) {
        String title = card.title != null ? card.title : host.text(card.titleRes);
        host.explain(title, card.info);
    }
}
