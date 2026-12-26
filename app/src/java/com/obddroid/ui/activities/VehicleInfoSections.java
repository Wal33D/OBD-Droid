package com.obddroid.ui.activities;

import com.obddroid.link.decode.Units;
import com.obddroid.utils.VehicleData;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What the VIN decoder shows for a car: its sections and their rows, in order. A row is there when the
 * decoder filled its field and a section when it has a row, so no field decides about another one (a
 * battery electric car has horsepower and a fuel type, but no engine model, displacement or cylinders).
 */
final class VehicleInfoSections {

    private static final double MM_PER_INCH = 25.4;
    private static final double KG_PER_POUND = 0.45359237;

    private static final Pattern NUMBER = Pattern.compile("[0-9]+(\\.[0-9]+)?");

    /** A label and its value. */
    static final class Row {
        final String label;
        final String value;

        Row(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    /** A card: a title and its rows. */
    static final class Section {
        final String title;
        final List<Row> rows = new ArrayList<>();

        Section(String title) {
            this.title = title;
        }

        /** Adds the row unless there is no value. */
        private void add(String label, String value) {
            if (!isEmpty(value)) {
                rows.add(new Row(label, value));
            }
        }

        /** Adds the row, with the unit after the value, unless there is no value. */
        private void add(String label, String value, String unit) {
            if (!isEmpty(value)) {
                rows.add(new Row(label, value + unit));
            }
        }

        /**
         * Adds the row for a value decoded in a US unit: as decoded under IMPERIAL, converted and rounded to
         * a whole number under METRIC. Text that is not a number ("Requires internet") gets no unit.
         */
        private void add(String label, String value, String usUnit, double metricPerUs, String metricUnit,
                Units.UnitSystem system) {
            if (isEmpty(value) || !NUMBER.matcher(value.trim()).matches()) {
                add(label, value);
            } else if (system == Units.UnitSystem.IMPERIAL) {
                add(label, value, usUnit);
            } else {
                add(label, Long.toString(Math.round(Double.parseDouble(value.trim()) * metricPerUs)), metricUnit);
            }
        }
    }

    private VehicleInfoSections() {
    }

    /** The sections that have at least one row, with speed, length and weight in the units of the system. */
    static List<Section> of(String vin, VehicleData data, Units.UnitSystem system) {
        List<Section> sections = new ArrayList<>();
        sections.add(identification(vin, data));
        sections.add(body(data, system));
        sections.add(engine(data, system));
        sections.add(drivetrain(data));
        sections.add(dimensions(data));
        sections.add(safety(data));
        sections.add(advanced(data));
        sections.add(manufacturing(data));
        sections.add(weight(data, system));
        sections.add(pricing(data));
        sections.add(source(data));
        sections.removeIf(section -> section.rows.isEmpty());
        return sections;
    }

    private static Section identification(String vin, VehicleData data) {
        Section s = new Section("Vehicle Identification");
        s.add("VIN", vin);
        s.add("Manufacturer", data.manufacturer);
        s.add("Model", data.model);
        s.add("Year", data.modelYear);
        s.add("Series", data.series);
        s.add("Trim", data.trim);
        return s;
    }

    private static Section body(VehicleData data, Units.UnitSystem system) {
        Section s = new Section("Body & Structure");
        s.add("Body Class", data.bodyClass);
        s.add("Vehicle Type", data.vehicleType);
        s.add("Doors", data.doors);
        s.add("Wheelbase", data.wheelBase, " inches", MM_PER_INCH, " mm", system);
        return s;
    }

    private static Section engine(VehicleData data, Units.UnitSystem system) {
        Section s = new Section("Engine & Performance");
        s.add("Engine Model", data.engineModel);
        s.add("Configuration", data.engineConfiguration);
        s.add("Displacement", isEmpty(data.displacementL) || isEmpty(data.displacementCC)
                ? data.displacementL : data.displacementL + " (" + data.displacementCC + " cc)");
        s.add("Cylinders", data.engineCylinders);
        s.add("Stroke Cycles", data.engineStrokeCycles);
        s.add("Horsepower", data.engineBrakeHp, " hp");
        s.add("Top Speed", data.topSpeed, " mph", Units.KM_PER_MILE, " km/h", system);
        s.add("Turbo", data.turbo);
        s.add("Fuel Type (Primary)", data.fuelTypePrimary);
        s.add("Fuel Type", data.fuelType);
        s.add("Fuel Injection", data.fuelDeliveryType);
        s.add("Electrification", data.electrificationLevel);
        s.add("Valvetrain", data.valveTrainDesign);
        s.add("Cooling", data.coolingType);
        s.add("Engine Mfr", data.engineManufacturer);
        return s;
    }

    private static Section drivetrain(VehicleData data) {
        Section s = new Section("Drivetrain");
        s.add("Transmission", data.transmissionStyle);
        s.add("Speeds", data.transmissionSpeeds);
        s.add("Drive Type", data.driveType);
        s.add("Axles", data.axles);
        s.add("Steering", data.steeringLocation);
        return s;
    }

    private static Section dimensions(VehicleData data) {
        Section s = new Section("Dimensions");
        s.add("Seats", data.numberOfSeats);
        s.add("Seat Rows", data.numberOfSeatRows);
        s.add("Number of Wheels", data.numberOfWheels);
        s.add("Wheel Size", wheelSize(data));
        return s;
    }

    private static Section safety(VehicleData data) {
        Section s = new Section("Safety Features");
        s.add("ABS", data.abs);
        s.add("Stability Control", data.esc);
        s.add("Traction Control", data.tractionControl);
        s.add("Dynamic Brake Support", data.dynamicBrakeSupport);
        s.add("Backup Camera", data.backupCamera);
        s.add("Front Airbags", data.frontAirBagLocations);
        s.add("Side Airbags", data.sideAirBagLocations);
        s.add("Seat Belt Pretensioner", data.pretensioner);
        s.add("Seat Belt Type", data.seatBeltType);
        s.add("Other Restraints", data.otherRestraintInfo);
        s.add("TPMS", data.tpmsType);
        s.add("Daytime Running Lights", data.daytimeRunningLight);
        s.add("Auto High Beams", data.semiautomaticHeadlampBeamSwitching);
        s.add("Crash Notification", data.automaticCrashNotification);
        s.add("Auto Reverse System", data.autoReverseSystem);
        return s;
    }

    private static Section advanced(VehicleData data) {
        Section s = new Section("Advanced Features");
        s.add("Adaptive Cruise Control", data.adaptiveCruiseControl);
        s.add("Collision Warning", data.forwardCollisionWarning);
        s.add("Crash Imminent Braking", data.crashImminentBraking);
        s.add("Pedestrian Auto Braking", data.pedestrianAEB);
        s.add("Blind Spot Warning", data.blindSpotWarning);
        s.add("Lane Departure Warning", data.laneDepartureWarning);
        s.add("Lane Keeping Assist", data.laneKeepingAssistance);
        s.add("Parking Assist", data.parkingAssist);
        s.add("Adaptive Driving Beam", data.adaptiveDrivingBeam);
        s.add("Keyless Ignition", data.keylessIgnition);
        s.add("Safety Notes", data.activeSafetyNote);
        return s;
    }

    /** Front size, and the rear one if it differs. */
    private static String wheelSize(VehicleData data) {
        if (isEmpty(data.wheelSizeFront)) {
            return null;
        }
        String size = data.wheelSizeFront + "\"";
        if (!isEmpty(data.wheelSizeRear) && !data.wheelSizeRear.equals(data.wheelSizeFront)) {
            size += " / " + data.wheelSizeRear + "\"";
        }
        return size;
    }

    private static Section manufacturing(VehicleData data) {
        List<String> plant = new ArrayList<>();
        if (!isEmpty(data.plantCity)) {
            plant.add(data.plantCity.toUpperCase(Locale.ROOT));
        }
        if (!isEmpty(data.plantState)) {
            plant.add(data.plantState.toUpperCase(Locale.ROOT));
        }
        if (!isEmpty(data.plantCountry)) {
            String country = data.plantCountry.toUpperCase(Locale.ROOT);
            plant.add(country.contains("UNITED STATES") ? "UNITED STATES (USA)" : country);
        }
        Section s = new Section("Manufacturing");
        s.add("Plant Location", String.join(", ", plant));
        return s;
    }

    /** The GVWR comes as "Class 2E: 6,001 - 7,000 lb (2,722 - 3,175 kg)"; the class and the kg may be missing. */
    private static Section weight(VehicleData data, Units.UnitSystem system) {
        Section s = new Section("Weight");
        s.add("Curb Weight", data.curbWeight, " lbs", KG_PER_POUND, " kg", system);
        if (!isEmpty(data.gvwr)) {
            String range = data.gvwr;
            int colon = range.indexOf(':');
            if (colon >= 0) {
                s.add("GVWR Class", range.substring(0, colon).trim());
                range = range.substring(colon + 1).trim();
            }
            int open = range.indexOf('(');
            int close = range.indexOf(')');
            if (open >= 0 && close > open) {
                s.add("GVWR (lbs)", range.substring(0, open).trim());
                s.add("GVWR (kg)", range.substring(open + 1, close).trim());
            } else {
                s.add("GVWR (lbs)", range);
            }
        }
        return s;
    }

    private static Section pricing(VehicleData data) {
        Section s = new Section("Pricing");
        s.add("Base MSRP", isEmpty(data.basePrice) ? null : "$" + data.basePrice);
        return s;
    }

    private static Section source(VehicleData data) {
        Section s = new Section("Data Source");
        s.add("Decoder", data.dataSource);
        return s;
    }

    private static boolean isEmpty(String text) {
        return text == null || text.isEmpty();
    }
}
