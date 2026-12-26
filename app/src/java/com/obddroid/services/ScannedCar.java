package com.obddroid.services;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.utils.VehicleData;

import java.io.Serializable;
import java.util.Date;
import java.util.Objects;

/**
 * The car a scan read, and when. The car connected later can be another one, or none, so a report
 * takes the VIN and the name from here (obd-89wd), and the fault code screens ask here whether the
 * codes may be used on the car connected now (obd-tggi).
 */
public final class ScannedCar implements Serializable {

    /** What is connected now, as seen from a car that was scanned. */
    public enum Connected {
        /** No vehicle answers. */
        NONE,
        /** The scanned car. */
        THIS_CAR,
        /** Another car, or one that cannot be told to be the scanned one. */
        OTHER_CAR
    }

    private static final long serialVersionUID = 1L;

    /** Stands for the connection while the demo runs, which has none. */
    private static final String DEMO = "demo";

    private final String vin;
    private final String name;
    private final Date readAt;
    private final String connectionId;

    /** @param vin the VIN, or null if not known; the same for the name */
    public ScannedCar(String vin, String name, Date readAt) {
        this(vin, name, readAt, null);
    }

    /** @param connectionId the connection it was read on ({@link LinkService#connectionId}), or null */
    public ScannedCar(String vin, String name, Date readAt, String connectionId) {
        this.vin = vin == null || vin.isEmpty() ? null : vin;
        this.name = name == null || name.isEmpty() ? null : name;
        this.readAt = new Date(readAt.getTime());
        this.connectionId = connectionId;
    }

    /** The car connected now. */
    public static ScannedCar connectedNow() {
        VehicleManager vm = VehicleManager.getInstance();
        String vin = vm.getCurrentVIN(); // before the name: a new VIN takes the old name away
        VehicleData data = vm.getCurrentVehicleData();
        ObdLink link = LinkService.get().current();
        String connectionId = link != null && link.isDemoRunning() ? DEMO : LinkService.get().connectionId();
        return new ScannedCar(vin, data == null ? null : data.getDisplayName(), new Date(), connectionId);
    }

    /** Whether this car is the one connected now. */
    public Connected connected() {
        return connected(LinkService.get().isVehicleReachable(), connectedNow());
    }

    /**
     * The VINs decide when both are known. Without one of them only the connection can tell, and a
     * car that cannot be told to be this one counts as another.
     */
    Connected connected(boolean vehicleReachable, ScannedCar now) {
        if (!vehicleReachable) {
            return Connected.NONE;
        }
        boolean same = vin != null && now.vin != null
                ? vin.equals(now.vin)
                : connectionId != null && connectionId.equals(now.connectionId);
        return same ? Connected.THIS_CAR : Connected.OTHER_CAR;
    }

    /**
     * This car, with the VIN of the car connected when the scan ended if none was known at its start.
     * On another connection that can be the VIN of another car, so it is not taken.
     */
    ScannedCar atEnd(ScannedCar end) {
        return vin == null && Objects.equals(connectionId, end.connectionId)
                ? new ScannedCar(end.vin, end.name, readAt, connectionId)
                : namedBy(end);
    }

    /** This car, with the name of the other if that is the same car and its VIN was decoded since. */
    public ScannedCar namedBy(ScannedCar other) {
        return name == null && vin != null && vin.equals(other.vin)
                ? new ScannedCar(vin, other.name, readAt, connectionId)
                : this;
    }

    /** The VIN, or null if it is not known. */
    public String vin() {
        return vin;
    }

    /** Year, make and model, or null if not known. */
    public String name() {
        return name;
    }

    /** When the scan started. */
    public Date readAt() {
        return new Date(readAt.getTime());
    }
}
