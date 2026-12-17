package com.obddroid.ui.settings;

import android.os.Bundle;
import android.view.Window;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.preference.PreferenceManager;

import com.obddroid.R;

/**
 * The settings screen (docs/ui-spec.md 3.2): a toolbar with the title and a back button over
 * {@link AppSettingsFragment}. Reached from the main screen's menu, CoPilot's open-screen tool and
 * the remote telemetry "not configured" dialog once obd-7ba.9 points them here.
 */
public class AppSettingsActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.Theme_ObdDroid_Settings);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_settings);
        ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true);
            bar.setTitle(R.string.appset_title);
        }
        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.appset_container, new AppSettingsFragment())
                    .commit();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive(PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean(SettingKeys.IMMERSIVE_MODE, false));
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    /** Hides the system bars while the immersive setting is on (ui-spec 2.8); a swipe shows them briefly. */
    void applyImmersive(boolean immersive) {
        Window window = getWindow();
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        if (immersive) {
            bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars());
        }
    }
}
