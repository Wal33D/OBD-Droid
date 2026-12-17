package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;

import com.obddroid.R;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** UI-MAIN-10 (every card opens its target; long press explains it) and UI-MAIN-01 (toolbar icon). */
public class HomeCardsTest {

    private static final class RecordingHost implements HomeCards.Host {
        final List<String> calls = new ArrayList<>();

        @Override public void openActivity(Class<? extends Activity> target) {
            calls.add("open " + target.getSimpleName());
        }
        @Override public void openTestControl() { calls.add("testControl"); }
        @Override public void explain(String title, String text) { calls.add("explain " + title + ": " + text); }
        @Override public String text(int res) { return "res" + res; }
    }

    @Test
    public void everyCardHasOneLookInTableOrder() {
        assertEquals(DashboardCards.ALL.size(), HomeCards.LOOKS.size());
        Set<Integer> labels = new HashSet<>();
        for (int i = 0; i < DashboardCards.ALL.size(); i++) {
            DashboardCards.Card card = DashboardCards.ALL.get(i);
            HomeCards.Look look = HomeCards.lookFor(card.viewId);
            assertNotNull(card.logName, look);
            assertEquals(card.viewId, HomeCards.LOOKS.get(i).viewId);
            assertTrue(card.logName, labels.add(look.labelRes));
        }
        assertNull(HomeCards.lookFor(R.id.service_home));
    }

    @Test
    public void everyCardOpensItsTarget() {
        for (DashboardCards.Card card : DashboardCards.ALL) {
            RecordingHost host = new RecordingHost();
            HomeCards.onTap(card, host);
            String expected = card.target != null ? "open " + card.target.getSimpleName() : "testControl";
            assertEquals(card.logName, expected, host.calls.get(0));
            assertEquals(1, host.calls.size());
        }
    }

    @Test
    public void onlyTestControlStaysOnTheMainScreen() {
        for (DashboardCards.Card card : DashboardCards.ALL) {
            assertEquals(card.logName, card.viewId == R.id.card_test_control, card.target == null);
        }
    }

    @Test
    public void longPressShowsTheCardsExplanation() {
        for (DashboardCards.Card card : DashboardCards.ALL) {
            RecordingHost host = new RecordingHost();
            HomeCards.onLongPress(card, host);
            String title = card.title != null ? card.title : "res" + card.titleRes;
            assertEquals("explain " + title + ": " + card.info, host.calls.get(0));
            assertFalse(card.info.isEmpty());
        }
    }

    @Test
    public void toolbarIconFollowsTheMode() {
        List<String> shown = new ArrayList<>();
        MainMenuController menu = new MainMenuController(new MainMenuController.Host() {
            @Override public void goHome() { }
            @Override public void selectAdapter() { }
            @Override public void confirmDisconnect() { }
            @Override public void openSettings() { }
            @Override public void showHelp() { }
            @Override public void startService(int obdService, CharSequence title) { }
            @Override public void warnEcuNotReady() { }
        }, new MainConnectionState(), (id, visible) -> {
            if (visible) {
                shown.add(id == R.id.disconnect ? "connected" : id == R.id.secure_connect_scan ? "connect" : "?");
            }
        });
        for (com.obddroid.ui.model.OperatingMode mode : com.obddroid.ui.model.OperatingMode.values()) {
            menu.showConnected(mode.showsConnected());
        }
        assertEquals(java.util.Arrays.asList("connect", "connected", "connected", "connected"), shown);
    }
}
