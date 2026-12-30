package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;

import com.obddroid.R;
import com.obddroid.ui.helpers.SafetyNotices;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;

/** The home screen shows the diagnostics safety notice until it is acknowledged (obd-y2ph). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HomeActivitySafetyNoticeTest {

    private ActivityController<HomeActivity> controller;

    @Before
    public void forgetTheAcknowledgement() {
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
                .edit().remove(SafetyNotices.PREF_DIAGNOSTICS).commit();
        ShadowDialog.reset();
    }

    @After
    public void closeTheScreen() {
        if (controller != null) {
            controller.close();
        }
    }

    @Test
    public void theFirstStartShowsTheNotice() {
        start();

        assertEquals(1, notices().size());
        AlertDialog notice = notices().get(0);
        assertTrue(notice.isShowing());
        assertEquals(text(R.string.safety_notice_message),
                ((TextView) notice.findViewById(android.R.id.message)).getText().toString());
    }

    @Test
    public void anAcknowledgedNoticeStaysAwayAtTheNextStart() {
        start();
        acknowledge(notices().get(0));
        assertFalse(notices().get(0).isShowing());
        controller.close();
        ShadowDialog.reset();

        start();

        assertEquals(0, notices().size());
    }

    @Test
    public void aRecreateDoesNotDoubleTheNotice() {
        start();

        controller.recreate();
        ShadowLooper.idleMainLooper();

        // The first screen's notice went with that screen; the new screen has shown one of its own.
        List<AlertDialog> ofThisScreen = new ArrayList<>();
        for (AlertDialog notice : notices()) {
            if (ownerOf(notice) == controller.get()) {
                ofThisScreen.add(notice);
            }
        }
        assertEquals(1, ofThisScreen.size());
        assertEquals(2, notices().size());

        acknowledge(ofThisScreen.get(0));
        ShadowDialog.reset();
        controller.recreate();
        ShadowLooper.idleMainLooper();
        assertEquals(0, notices().size());
    }

    @Test
    public void aReturnToTheScreenDoesNotShowASecondNotice() {
        start();

        controller.pause().stop().restart().start().resume();
        ShadowLooper.idleMainLooper();

        assertEquals(1, notices().size());
    }

    private void start() {
        controller = Robolectric.buildActivity(HomeActivity.class).setup();
        ShadowLooper.idleMainLooper();
    }

    private static void acknowledge(AlertDialog notice) {
        notice.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
    }

    /** Every safety notice shown since the last reset, told from other dialogs by its title. */
    private static List<AlertDialog> notices() {
        List<AlertDialog> found = new ArrayList<>();
        for (Dialog dialog : ShadowDialog.getShownDialogs()) {
            if (dialog instanceof AlertDialog) {
                TextView title = dialog.findViewById(androidx.appcompat.R.id.alertTitle);
                if (title != null && text(R.string.safety_notice_title).contentEquals(title.getText())) {
                    found.add((AlertDialog) dialog);
                }
            }
        }
        return found;
    }

    private static Activity ownerOf(Dialog dialog) {
        Context context = dialog.getContext();
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                return (Activity) context;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    private static String text(int res) {
        return RuntimeEnvironment.getApplication().getString(res);
    }
}
