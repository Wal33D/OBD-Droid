package com.obddroid.ui.activities;

import com.obddroid.link.decode.Units;
import com.obddroid.utils.VehicleData;
import com.obddroid.utils.VehicleMeasures;
import com.obddroid.utils.VinCheckText;

/** The CSV file the VIN decoder saves: a header, then a line for each field the decoder filled. */
final class VehicleInfoCsv {

    private final StringBuilder text = new StringBuilder("Field,Value\n");

    private VehicleInfoCsv() {
    }

    /** The file's text, with the wheelbase in the units of the system, as on the screen. */
    static String of(String vin, VehicleData data, Units.UnitSystem system) {
        VehicleInfoCsv csv = new VehicleInfoCsv();

        // Vehicle Identification
        csv.add("VIN", vin);
        csv.add("VIN Check", VinCheckText.of(vin));
        csv.add("Manufacturer", data.manufacturer);
        csv.add("Model", data.model);
        csv.add("Year", data.modelYear);
        csv.add("Series", data.series);
        csv.add("Trim", data.trim);

        // Body & Structure
        csv.add("Body Class", data.bodyClass);
        csv.add("Vehicle Type", data.vehicleType);
        csv.add("Doors", data.doors);
        csv.add("Wheelbase", VehicleMeasures.wheelbase(data, system));

        // Engine
        csv.add("Engine Model", data.engineModel);
        csv.add("Configuration", data.engineConfiguration);
        csv.add("Displacement", data.displacementL, "L");
        csv.add("Cylinders", data.engineCylinders);
        csv.add("Horsepower", data.engineBrakeHp, " hp");
        csv.add("Fuel Type", data.fuelTypePrimary);

        // Drivetrain
        csv.add("Transmission", data.transmissionStyle);
        csv.add("Drive Type", data.driveType);

        // Manufacturing
        csv.add("Plant Country", data.plantCountry);
        csv.add("Plant City", data.plantCity);
        csv.add("Plant State", data.plantState);

        // Metadata
        csv.add("Data Source", data.dataSource);
        csv.add("Decoder Note", data.decodeNote);
        return csv.text.toString();
    }

    private void add(String field, String value) {
        add(field, value, "");
    }

    /** Adds the line, with the unit after the value, unless there is no value. */
    private void add(String field, String value, String unit) {
        if (value != null && !value.isEmpty()) {
            text.append(field).append(",\"").append(value.replace("\"", "\"\"")).append(unit).append("\"\n");
        }
    }
}
