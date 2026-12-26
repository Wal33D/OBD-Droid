package android.location;

import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The phone's location service in memory, for JVM tests. It is in this package because
 * LocationManager's constructor is not public.
 */
public class FakeLocationManager extends LocationManager {

    /** Who gets the fixes now. */
    public final Set<LocationListener> listeners = new LinkedHashSet<>();
    /** The providers this phone does not have; asking for one throws, as on a phone. */
    public final Set<String> missingProviders = new HashSet<>();

    @Override
    public void requestLocationUpdates(String provider, long minTimeMs, float minDistanceM,
            LocationListener listener, Looper looper) {
        if (missingProviders.contains(provider)) {
            throw new IllegalArgumentException("provider doesn't exist: " + provider);
        }
        listeners.add(listener);
    }

    @Override
    public void removeUpdates(LocationListener listener) {
        listeners.remove(listener);
    }

    /** Gives every listener a fix at this (invented) latitude. */
    public void deliverFix(double latitude) {
        Location fix = new Location(LocationManager.GPS_PROVIDER) {
            @Override
            public double getLatitude() {
                return latitude;
            }
        };
        deliver(fix);
    }

    /** Gives every listener this fix. */
    public void deliver(Location fix) {
        for (LocationListener listener : new ArrayList<>(listeners)) {
            listener.onLocationChanged(fix);
        }
    }

    /** The person switches a provider off in the phone's settings. */
    public void switchOff(String provider) {
        for (LocationListener listener : new ArrayList<>(listeners)) {
            listener.onProviderDisabled(provider);
        }
    }
}
