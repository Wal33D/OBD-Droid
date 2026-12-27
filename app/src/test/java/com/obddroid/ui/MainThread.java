package com.obddroid.ui;

import androidx.activity.ComponentActivity;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentController;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleRegistry;
import androidx.savedstate.SavedStateRegistryController;

import org.junit.rules.ExternalResource;

import java.lang.reflect.Field;

/**
 * Lets a test make an activity: its lifecycle asks for the main thread, which the stub android.jar
 * does not have. Here every thread is the main one.
 */
public final class MainThread extends ExternalResource {

    /**
     * Does what Android and the library do up to onCreate, so that onResume, onPause and onDestroy
     * can be called. The screen has to bring its own view model store.
     */
    public static void attach(FragmentActivity screen) {
        SavedStateRegistryController savedState =
                field(ComponentActivity.class, "mSavedStateRegistryController", screen);
        savedState.performRestore(null);
        FragmentController fragments = field(FragmentActivity.class, "mFragments", screen);
        fragments.attachHost(null);
        LifecycleRegistry lifecycle = field(FragmentActivity.class, "mFragmentLifecycleRegistry", screen);
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE);
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Class<?> owner, String name, Object of) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(of);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    protected void before() {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override
            public void executeOnDiskIO(Runnable runnable) {
                runnable.run();
            }

            @Override
            public void postToMainThread(Runnable runnable) {
                runnable.run();
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        });
    }

    @Override
    protected void after() {
        ArchTaskExecutor.getInstance().setDelegate(null);
    }
}
