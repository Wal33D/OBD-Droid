package com.obddroid.services;

import com.obddroid.utils.VehicleData;

import java.util.Date;

/**
 * The car a scan read, and when. The car connected later can be another one, or none, so a report
 * takes the VIN and the name from here (obd-89wd).
 */
public final class ScannedCar {

    private final String vin;
    private final String name;
    private final Date readAt;

    /** @param vin the VIN, or null if not known; the same for the name */
    public ScannedCar(String vin, String name, Date readAt) {
        this.vin = vin == null || vin.isEmpty() ? null : vin;
        this.name = name == null || name.isEmpty() ? null : name;
        this.readAt = new Date(readAt.getTime());
    }

    /** The car connected now. */
    public static ScannedCar connectedNow() {
        VehicleManager vm = VehicleManager.getInstance();
        String vin = vm.getCurrentVIN(); // before the name: a new VIN takes the old name away
        VehicleData data = vm.getCurrentVehicleData();
        return new ScannedCar(vin, data == null ? null : data.getDisplayName(), new Date());
    }

    /** This car, with the VIN of the car connected when the scan ended if none was known at its start. */
    ScannedCar atEnd(ScannedCar end) {
        return vin == null ? new ScannedCar(end.vin, end.name, readAt) : namedBy(end);
    }

    /** This car, with the name of the other if that is the same car and its VIN was decoded since. */
    public ScannedCar namedBy(ScannedCar other) {
        return name == null && vin != null && vin.equals(other.vin) ? new ScannedCar(vin, other.name, readAt) : this;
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
