package com.obddroid.utils;

import com.obddroid.link.decode.Vin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** An invented VIN database in memory, with the table layout of the bundled one. */
final class VinTables implements NhtsaOfflineVINDecoder.Rows, AutoCloseable {

    private static final String[] NAME_TABLES = {
        "Make", "Model", "Manufacturer", "Country", "VehicleType", "BodyStyle", "DriveType", "FuelType",
        "Transmission", "EngineConfiguration", "Turbo", "GrossVehicleWeightRating", "ValvetrainDesign",
        "EngineModel", "VinSchema"};

    private final Connection db;
    private int nextId = 1000;

    VinTables() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        for (String table : NAME_TABLES) {
            sql("CREATE TABLE " + table + " (Id INTEGER NOT NULL, Name TEXT NOT NULL)");
        }
        sql("CREATE TABLE Wmi (Id INTEGER NOT NULL, Wmi TEXT NOT NULL, ManufacturerId INTEGER, MakeId INTEGER,"
            + " VehicleTypeId INTEGER, CountryId INTEGER, TruckTypeId INTEGER)");
        sql("CREATE TABLE Wmi_Make (WmiId INTEGER NOT NULL, MakeId INTEGER NOT NULL)");
        sql("CREATE TABLE Make_Model (Id INTEGER NOT NULL, MakeId INTEGER NOT NULL, ModelId INTEGER NOT NULL)");
        sql("CREATE TABLE Wmi_VinSchema (Id INTEGER NOT NULL, WmiId INTEGER NOT NULL,"
            + " VinSchemaId INTEGER NOT NULL, YearFrom INTEGER NOT NULL, YearTo INTEGER)");
        sql("CREATE TABLE Pattern (Id INTEGER NOT NULL, VinSchemaId INTEGER NOT NULL, Keys TEXT NOT NULL,"
            + " ElementId INTEGER NOT NULL, AttributeId TEXT NOT NULL)");
        sql("CREATE TABLE EngineModelPattern (Id INTEGER NOT NULL, EngineModelId INTEGER NOT NULL,"
            + " ElementId INTEGER NOT NULL, AttributeId TEXT NOT NULL)");
    }

    void sql(String statement) throws SQLException {
        try (Statement s = db.createStatement()) {
            s.executeUpdate(statement);
        }
    }

    /** Adds a row to a table of names and returns its id. */
    int name(String table, String name) throws SQLException {
        int id = nextId++;
        sql("INSERT INTO " + table + " (Id, Name) VALUES (" + id + ", '" + name + "')");
        return id;
    }

    /** Adds a manufacturer code without a make, as most are; {@code truckType} may be null. */
    int code(String wmi, String manufacturer, int vehicleType, Integer truckType) throws SQLException {
        int id = nextId++;
        sql("INSERT INTO Wmi (Id, Wmi, ManufacturerId, VehicleTypeId, TruckTypeId) VALUES (" + id + ", '" + wmi
            + "', " + name("Manufacturer", manufacturer) + ", " + vehicleType + ", " + truckType + ")");
        return id;
    }

    int schema(int wmiId, String name, int yearFrom, Integer yearTo) throws SQLException {
        int id = name("VinSchema", name);
        sql("INSERT INTO Wmi_VinSchema VALUES (" + nextId++ + ", " + wmiId + ", " + id + ", " + yearFrom + ", "
            + yearTo + ")");
        return id;
    }

    void pattern(int schemaId, String keys, int elementId, Object attribute) throws SQLException {
        sql("INSERT INTO Pattern VALUES (" + nextId++ + ", " + schemaId + ", '" + keys + "', " + elementId
            + ", '" + attribute + "')");
    }

    NhtsaOfflineVINDecoder.VehicleInfo decode(String vin) {
        return new NhtsaOfflineVINDecoder(this, 2026).decode(vin);
    }

    /** The VIN with the check digit of its other 16 characters. */
    static String withCheckDigit(String vin) {
        return vin.substring(0, 8) + Vin.check(vin).expectedCheckDigit + vin.substring(9);
    }

    @Override
    public List<String[]> query(String sql, String... args) {
        List<String[]> result = new ArrayList<>();
        try (PreparedStatement s = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                s.setString(i + 1, args[i]);
            }
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    String[] row = new String[r.getMetaData().getColumnCount()];
                    for (int i = 0; i < row.length; i++) {
                        row[i] = r.getString(i + 1);
                    }
                    result.add(row);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return result;
    }

    @Override
    public void close() throws SQLException {
        db.close();
    }
}
