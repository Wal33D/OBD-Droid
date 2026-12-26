package com.obddroid.scan;

import android.content.Context;

/** Starts a full vehicle scan for code that has no scan screen; {@link ScanServiceStarter} is the app's. */
public interface ScanStarter {

    /**
     * Asks for a scan and waits until it is known whether one started, not until it ends. Not for the
     * main thread.
     */
    ScanStart start(Context context, ScanConfiguration configuration) throws InterruptedException;
}
