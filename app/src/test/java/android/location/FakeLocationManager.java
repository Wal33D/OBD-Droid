package android.location;

import android.os.Looper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The phone's location service in memory, for JVM tests. It is in this package because
 * LocationManager's constructor is not public.
 */
public class FakeLocationManager extends LocationManager {

    /** Who gets the fixes now. */
    public final Set<LocationListener> listeners = new LinkedHashSet<>();

    @Override
    public void requestLocationUpdates(String provider, long minTimeMs, float minDistanceM,
            LocationListener listener, Looper looper) {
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
        for (LocationListener listener : new ArrayList<>(listeners)) {
            listener.onLocationChanged(fix);
        }
    }
}
