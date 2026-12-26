package android.hardware;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The phone's sensor service in memory, for JVM tests: it has an accelerometer. It is in this
 * package because the constructors of SensorManager and SensorEvent are not public.
 */
public class FakeSensorManager extends SensorManager {

    /** Who gets the readings now. */
    public final Set<SensorEventListener> listeners = new LinkedHashSet<>();
    private final Sensor accelerometer = new Sensor();

    @Override
    public Sensor getDefaultSensor(int type) {
        return type == Sensor.TYPE_ACCELEROMETER ? accelerometer : null;
    }

    @Override
    public boolean registerListener(SensorEventListener listener, Sensor sensor, int samplingPeriodUs) {
        listeners.add(listener);
        return true;
    }

    @Override
    public void unregisterListener(SensorEventListener listener) {
        listeners.remove(listener);
    }

    /** Gives every listener an (invented) acceleration. */
    public void deliverAcceleration(float x, float y, float z) throws ReflectiveOperationException {
        SensorEvent event = new SensorEvent();
        event.sensor = accelerometer;
        Field values = SensorEvent.class.getField("values");
        values.setAccessible(true);
        values.set(event, new float[] {x, y, z});
        for (SensorEventListener listener : new ArrayList<>(listeners)) {
            listener.onSensorChanged(event);
        }
    }
}
