package com.obddroid.utils;

import java.util.Locale;

/**
 * Vehicle data model - compatible with NHTSA decoder
 * Populated from both online NHTSA API and offline NHTSA vPIC database
 */
public class VehicleData {

    /** What {@link VINDecoder} puts in a field that the offline database cannot fill. Shown alone, never in a text. */
    static final String REQUIRES_INTERNET = "Requires internet";

    // Core fields
    public String make;
    public String model;
    public String modelYear;
    public String bodyClass;
    public String vehicleType;
    public String trim;
    public String series;

    // Additional fields
    public String manufacturer;
    public String plantCountry;
    public String plantCity;
    public String plantState;
    public String driveType;
    public String fuelType;
    public String engineConfiguration;
    public String transmission;
    public String transmissionStyle;
    public String transmissionSpeeds;
    public String bodyStyle;
    public String doors;
    public String wheelBase;

    // Engine specifications
    public String displacementL;        // Engine displacement in liters
    public String displacementCC;       // Engine displacement in cubic centimeters
    public String engineCylinders;      // Number of cylinders
    public String engineModel;          // Engine model name
    public String engineManufacturer;   // Engine manufacturer (e.g., "Daimler")
    public String engineStrokeCycles;   // 2 or 4 stroke
    public String engineBrakeHp;        // Horsepower
    public String topSpeed;             // Top speed in MPH
    public String fuelTypePrimary;      // Primary fuel type
    public String fuelDeliveryType;     // Fuel injection type
    public String valveTrainDesign;     // DOHC, SOHC, etc.
    public String coolingType;          // Water, Air, etc.
    public String electrificationLevel; // Hybrid/EV level
    public String turbo;                // Turbo status (Yes/No)
    public String axles;                // Number of axles

    // Dimensions
    public String numberOfSeats;        // Total seats
    public String numberOfSeatRows;     // Seat rows
    public String wheelSizeFront;       // Front wheel size (inches)
    public String wheelSizeRear;        // Rear wheel size (inches)
    public String numberOfWheels;       // Number of wheels

    // Steering
    public String steeringLocation;     // Left/Right-Hand Drive

    // Weight specifications
    public String gvwr;                 // Gross Vehicle Weight Rating
    public String curbWeight;           // Curb weight

    // Safety Features - Standard
    public String abs;                  // Anti-lock Braking System
    public String esc;                  // Electronic Stability Control
    public String tractionControl;      // Traction Control
    public String dynamicBrakeSupport;  // Dynamic Brake Support
    public String pretensioner;         // Seat belt pretensioner
    public String seatBeltType;         // Seat belt type
    public String otherRestraintInfo;   // Additional restraint info
    public String frontAirBagLocations; // Front airbag locations
    public String sideAirBagLocations;  // Side airbag locations
    public String backupCamera;         // Backup camera
    public String automaticCrashNotification; // ACN/AACN
    public String daytimeRunningLight;  // DRL
    public String semiautomaticHeadlampBeamSwitching; // Auto high beams
    public String autoReverseSystem;    // Auto-reverse windows/sunroof
    public String tpmsType;             // TPMS type (Direct/Indirect)

    // Safety Features - Optional/Advanced
    public String adaptiveCruiseControl; // ACC
    public String crashImminentBraking;  // CIB
    public String forwardCollisionWarning; // FCW
    public String pedestrianAEB;        // Pedestrian Auto Emergency Braking
    public String blindSpotWarning;     // BSW
    public String laneDepartureWarning; // LDW
    public String laneKeepingAssistance; // LKA
    public String parkingAssist;        // Parking assist
    public String keylessIgnition;      // Keyless ignition
    public String adaptiveDrivingBeam;  // ADB
    public String activeSafetyNote;     // Additional safety notes

    // Pricing
    public String basePrice;            // MSRP

    // Metadata
    public String vin;
    private boolean valid;
    private String errorMessage;
    private String message;  // Decode message (e.g., "Decoded offline")
    public String dataSource;  // "NHTSA API (Online)" or "Offline Database"
    /** What NHTSA said about the VIN when its answer is not clean ("1 - Check Digit ..."), else null. */
    public String decodeNote;

    /** Make and model as the decoder gave them, when {@link #make} and {@link #model} were tidied for display. */
    private transient String decodedMake; // transient: not in the saved JSON
    private transient String decodedModel;

    public VehicleData() {
        this.valid = false;
    }

    // Getters (maintaining API compatibility)
    public String getMake() {
        return make;
    }

    public String getModel() {
        return model;
    }

    /** The make as NHTSA writes it, for a lookup in its services; {@link #getMake()} is for display. */
    public String getDecodedMake() {
        return decodedMake != null ? decodedMake : make;
    }

    /** The model as NHTSA writes it, for a lookup in its services; {@link #getModel()} is for display. */
    public String getDecodedModel() {
        return decodedModel != null ? decodedModel : model;
    }

    public String getModelYear() {
        return modelYear;
    }

    public String getBodyClass() {
        return bodyClass;
    }

    public String getVehicleType() {
        return vehicleType;
    }

    public String getManufacturer() {
        return manufacturer;
    }

    public String getPlantCountry() {
        return plantCountry;
    }

    public String getDriveType() {
        return driveType;
    }

    public String getFuelType() {
        return fuelType;
    }

    public String getEngineConfiguration() {
        return engineConfiguration;
    }

    public String getTransmission() {
        return transmission;
    }

    public boolean isValid() {
        return valid;
    }

    /**
     * Get display name (e.g., "2003 Honda Accord")
     */
    public String getDisplayName() {
        StringBuilder sb = new StringBuilder();
        if (modelYear != null) {
            sb.append(modelYear).append(" ");
        }
        if (make != null) {
            sb.append(make);
        }
        if (model != null) {
            sb.append(" ").append(model);
        }
        return sb.toString().trim();
    }

    /**
     * The value of a decoded field for a text built from several, or null when the decoder has none:
     * the field is empty or says "Requires internet".
     */
    public static String known(String value) {
        return value == null || value.isEmpty() || value.equals(REQUIRES_INTERNET) ? null : value;
    }

    /**
     * Get engine description combining available engine data; null when there is none
     */
    public String getEngineDescription() {
        StringBuilder sb = new StringBuilder();
        if (known(displacementL) != null) {
            sb.append(displacementL).append("L");
        }
        if (known(engineCylinders) != null) {
            if (sb.length() > 0) sb.append(" ");
            sb.append(engineCylinders).append("-cyl");
        }
        if (known(engineConfiguration) != null) {
            if (sb.length() > 0) sb.append(" ");
            sb.append(engineConfiguration);
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getVin() {
        return vin;
    }

    // Setters
    public void setMake(String make) {
        this.decodedMake = make;
        this.make = displayName(make);
    }

    public void setModel(String model) {
        this.decodedModel = model;
        this.model = displayName(model);
    }

    public void setModelYear(String modelYear) {
        this.modelYear = modelYear;
    }

    public void setBodyClass(String bodyClass) {
        this.bodyClass = bodyClass;
    }

    public void setVehicleType(String vehicleType) {
        this.vehicleType = vehicleType;
    }

    public void setManufacturer(String manufacturer) {
        this.manufacturer = manufacturer;
    }

    public void setPlantCountry(String plantCountry) {
        this.plantCountry = plantCountry;
    }

    public void setDriveType(String driveType) {
        this.driveType = driveType;
    }

    public void setFuelType(String fuelType) {
        this.fuelType = fuelType;
    }

    public void setEngineConfiguration(String engineConfiguration) {
        this.engineConfiguration = engineConfiguration;
    }

    public void setTransmission(String transmission) {
        this.transmission = transmission;
    }

    public void setValid(boolean valid) {
        this.valid = valid;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public void setVin(String vin) {
        this.vin = vin;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getMessage() {
        return message;
    }

    /**
     * Create VehicleData from offline NHTSA decoder result
     */
    public static VehicleData fromOfflineDecoder(NhtsaOfflineVINDecoder.VehicleInfo info) {
        VehicleData data = new VehicleData();
        data.vin = info.vin;
        data.setMake(info.make);
        data.setModel(info.model);
        data.modelYear = info.modelYear;
        data.series = info.series;
        data.trim = info.trim;
        data.bodyClass = info.bodyClass != null ? info.bodyClass : info.bodyStyle;
        data.bodyStyle = info.bodyStyle;
        data.vehicleType = info.vehicleType;
        data.manufacturer = info.manufacturer;
        data.plantCountry = info.plantCountry;
        data.driveType = info.driveType;
        data.fuelType = info.fuelType;
        data.fuelTypePrimary = info.fuelTypePrimary;
        data.engineConfiguration = info.engineConfiguration;
        data.transmission = info.transmission;
        data.transmissionStyle = info.transmissionStyle;
        data.transmissionSpeeds = info.transmissionSpeeds;
        data.displacementL = info.displacementL;
        data.displacementCC = info.displacementCC;
        data.engineCylinders = info.engineCylinders;
        data.engineModel = info.engineModel;
        data.engineManufacturer = info.engineManufacturer;
        data.turbo = info.turbo;
        data.doors = info.doors;
        data.wheelBase = info.wheelBase;
        data.gvwr = info.gvwr;
        data.curbWeight = info.curbWeight;
        data.valid = info.valid;
        data.errorMessage = info.errorMessage;
        return data;
    }

    /** A word all in capitals from this length on is written as a name; a shorter one is a code (BMW, CR-V, GTI). */
    private static final int SHORTEST_NAME = 4;

    /**
     * A make or model as shown on the screen. Dashes stay, they are part of the name.
     * - "HONDA CIVIC" -> "Honda Civic", "MERCEDES-BENZ" -> "Mercedes-Benz"
     * - "mercedes-benz" -> "Mercedes-Benz" (a text without any capital)
     * - "CR-V", "F-150", "RAV4", "BMW" and "e-Golf" stay as they are
     */
    private static String displayName(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        boolean noCapitals = text.equals(text.toLowerCase(Locale.ROOT));
        StringBuilder result = new StringBuilder(text);
        int start = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i < text.length() && text.charAt(i) != '-' && !Character.isWhitespace(text.charAt(i))) {
                continue;
            }
            if (i > start && (noCapitals || isNameInCapitals(text, start, i))) {
                result.setCharAt(start, Character.toUpperCase(text.charAt(start)));
                for (int j = start + 1; j < i; j++) {
                    result.setCharAt(j, Character.toLowerCase(text.charAt(j)));
                }
            }
            start = i + 1;
        }
        return result.toString();
    }

    private static boolean isNameInCapitals(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (!Character.isUpperCase(text.charAt(i))) {
                return false;
            }
        }
        return end - start >= SHORTEST_NAME;
    }

    @Override
    public String toString() {
        if (!valid) {
            return "Invalid: " + errorMessage;
        }
        return String.format("%s %s %s",
                modelYear != null ? modelYear : "Unknown",
                make != null ? make : "Unknown",
                model != null ? model : "");
    }
}
