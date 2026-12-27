package com.obddroid.ui.valueviews;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;


import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.ViewModelStore;

import com.obddroid.connection.FakeLink;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveDataUsers;
import com.obddroid.link.value.ValueKey;
import com.obddroid.telemetry.FakePhone;
import com.obddroid.ui.MainThread;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

/**
 * The gauges and the chart keep the polling on that Live Data started, also when Android destroys
 * Live Data below them, and give it up when they close (obd-a08z). No device, adapter or car.
 */
@RunWith(Parameterized.class)
public class ValueScreensPollingTest {

    @Parameterized.Parameters(name = "{0}")
    public static Object[] screens() {
        return new Object[] {"gauges", "chart"};
    }

    @Parameterized.Parameter
    public String kind;

    @Rule
    public final MainThread mainThread = new MainThread();

    private final LiveDataUsers users = LinkService.get().liveDataUsers();
    private final Object liveData = new Object();
    private final ViewModelStore viewModels = new ViewModelStore();
    private FakeLink link;
    private Screen screen;

    /** Live Data has started the polling, and the screen was opened from it. */
    @Before
    public void open() {
        link = FakeLink.install(FakePhone.PHONE);
        users.begin(liveData);
        link.startLiveData();
        screen = opened(ValueFixtures.RPM);
    }

    @After
    public void close() {
        viewModels.clear();
        users.end(liveData);
        link.remove();
    }

    @Test
    public void thePollingGoesOnWhenLiveDataIsDestroyedBelow() {
        users.end(liveData);
        assertTrue(link.polling);

        screen.finish(false);
        assertFalse(link.polling);
    }

    @Test
    public void aClosedScreenLeavesThePollingToLiveData() {
        screen.finish(true);
        assertTrue(link.polling);

        users.end(liveData);
        assertFalse(link.polling);
    }

    @Test
    public void aScreenDestroyedInTheBackgroundEndsThePolling() {
        users.end(liveData);
        screen.pause();
        assertTrue(link.polling);

        screen.destroy(false);
        assertFalse(link.polling);
    }

    /** Android destroys the old screen before it makes the new one. */
    @Test
    public void aRotationKeepsThePolling() {
        users.end(liveData);
        screen.pause();
        screen.destroy(true);
        assertTrue(link.polling);

        screen = opened(ValueFixtures.RPM);
        screen.finish(true);
        assertFalse(link.polling);
    }

    @Test
    public void aScreenWithNothingToShowNeedsNoPolling() {
        screen.finish(true);
        screen = opened();
        users.end(liveData);
        assertFalse(link.polling);
    }

    private Screen opened(ValueKey... keys) {
        Screen made = new Screen();
        ValueScreenActivity page = "chart".equals(kind) ? new Chart(made) : new Gauges(made);
        MainThread.attach(page);
        made.page = page;
        page.board = new ValueFixtures().board(keys);
        page.units = new UnitSetting(FakePhone.PHONE, page);
        made.event(Lifecycle.Event.ON_CREATE);
        page.onResume();
        return made;
    }

    /** Takes a screen without its window through its life as Android does. */
    private final class Screen {
        final ViewModelStore store = viewModels;
        ValueScreenActivity page;
        Runnable onDestroy;
        boolean finishing;
        boolean changingConfigurations;

        void pause() {
            page.onPause();
        }

        /** @param destroyed false: only paused so far; Android destroys it later */
        void finish(boolean destroyed) {
            finishing = true;
            pause();
            if (destroyed) {
                destroy(false);
            }
        }

        void destroy(boolean forRotation) {
            changingConfigurations = forRotation;
            event(Lifecycle.Event.ON_DESTROY); // the library clears the view models here, or keeps them
            onDestroy.run();
        }

        void event(Lifecycle.Event event) {
            ((LifecycleRegistry) page.getLifecycle()).handleLifecycleEvent(event);
        }
    }

    private static final class Gauges extends GaugeDashboardActivity {
        private final Screen screen;

        Gauges(Screen screen) {
            this.screen = screen;
            screen.onDestroy = super::onDestroy;
        }

        @Override
        public ViewModelStore getViewModelStore() {
            return screen.store;
        }

        @Override
        public boolean isFinishing() {
            return screen.finishing;
        }

        @Override
        public boolean isChangingConfigurations() {
            return screen.changingConfigurations;
        }

        @Override
        void applySystemBars() {
        }
    }

    private static final class Chart extends ValueChartActivity {
        private final Screen screen;

        Chart(Screen screen) {
            this.screen = screen;
            screen.onDestroy = super::onDestroy;
        }

        @Override
        public ViewModelStore getViewModelStore() {
            return screen.store;
        }

        @Override
        public boolean isFinishing() {
            return screen.finishing;
        }

        @Override
        public boolean isChangingConfigurations() {
            return screen.changingConfigurations;
        }

        @Override
        void applySystemBars() {
        }
    }
}
