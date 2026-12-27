package com.obddroid;

import android.os.Build;

import org.junit.rules.ExternalResource;

import java.lang.reflect.Field;

/** The Android version of the test's phone; without it that is 0. It is put back after the test. */
public final class AndroidVersion extends ExternalResource {

    private int before;

    @Override
    protected void before() {
        before = Build.VERSION.SDK_INT;
    }

    @Override
    protected void after() {
        set(before);
    }

    public void set(int version) {
        try {
            // The field is final, so plain reflection cannot set it; android.jar hides Unsafe from the compiler.
            Class<?> type = Class.forName("sun.misc.Unsafe");
            Field instance = type.getDeclaredField("theUnsafe");
            instance.setAccessible(true);
            Object unsafe = instance.get(null);
            Field field = Build.VERSION.class.getField("SDK_INT");
            Object base = type.getMethod("staticFieldBase", Field.class).invoke(unsafe, field);
            Object offset = type.getMethod("staticFieldOffset", Field.class).invoke(unsafe, field);
            type.getMethod("putInt", Object.class, long.class, int.class).invoke(unsafe, base, offset, version);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
