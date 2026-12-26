package com.obddroid.services;

import static com.obddroid.services.FaultCodeService.DIFFERS_BY_MAKER;
import static com.obddroid.services.FaultCodeService.UNKNOWN_DESCRIPTION;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.ecu.DtcDescriptions;
import com.obddroid.utils.VehicleData;

import org.junit.After;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/** obd-qtcu: a maker-defined code is described for the make of the car, or says that it is not. */
public class FaultCodeDescriptionTest {

    private static final String VIN = "TESTV1N0000000001";

    private final Book book = new Book()
        .add("P1131", null, "generic P1131")
        .add("P1131", "Chevrolet", "Chevrolet P1131")
        .add("P1131", "Subaru", "Subaru P1131")
        .add("P1633", "Toyota", "Toyota P1633")
        .add("P0420", null, "generic P0420")
        .add("P0420", "Audi", "Audi P0420");

    @After
    public void forgetTheCar() {
        DtcDescriptions.install(null);
        VehicleManager.getInstance().clearVehicle();
    }

    @Test
    public void aMakerDefinedCodeHasTheTextOfTheCarsMaker() {
        assertEquals("Chevrolet P1131", describe("P1131", "Chevrolet"));
        assertEquals("Subaru P1131", describe("P1131", "Subaru"));
        assertEquals("Toyota P1633", describe("P1633", "Toyota"));
    }

    @Test
    public void withoutAMakeOrARowForItTheGenericTextSaysThatItCanDiffer() {
        for (String make : new String[] {null, "Volvo", "Toyota"}) {
            assertEquals("generic P1131" + DIFFERS_BY_MAKER, describe("P1131", make));
        }
        assertEquals(UNKNOWN_DESCRIPTION + DIFFERS_BY_MAKER, describe("P1633", null));
        assertEquals(UNKNOWN_DESCRIPTION + DIFFERS_BY_MAKER, describe("P1633", "Subaru"));
    }

    @Test
    public void aStandardCodeHasTheSameTextOnEveryCar() {
        for (String make : new String[] {null, "Volvo", "Chevrolet", "Audi"}) {
            assertEquals("generic P0420", describe("P0420", make));
            assertEquals(UNKNOWN_DESCRIPTION, describe("P0999", make));
        }
    }

    @Test
    public void theMakeIsThatOfTheConnectedCar() {
        DtcDescriptions.install(book);
        assertEquals("generic P1131" + DIFFERS_BY_MAKER, FaultCodeService.describe("P1131"));

        VehicleData car = new VehicleData();
        car.make = "Subaru";
        VehicleManager.getInstance().setVIN(VIN);
        VehicleManager.getInstance().handleDecodedVehicle(VIN, car);

        assertEquals("Subaru P1131", FaultCodeService.describe("P1131"));
    }

    @Test
    public void theCodesTheStandardLeavesToTheMakers() {
        for (String code : new String[] {"P1000", "p1131", "P3000", "P33FF", "B1000", "B2FFF", "C1234", "C2000",
            "U1000", "U2100"}) {
            assertTrue(code, FaultCodeService.isMakerDefined(code));
        }
        for (String code : new String[] {null, "", "P", "P0420", "P2BAD", "P3400", "B0001", "B3000", "C0035", "C3000",
            "U0100", "U3000"}) {
            assertFalse(code, FaultCodeService.isMakerDefined(code));
        }
    }

    private String describe(String code, String make) {
        return FaultCodeService.describe(code, make, book);
    }

    private static final class Book implements DtcDescriptions {
        private final Map<String, String> texts = new HashMap<>();

        Book add(String code, String make, String text) {
            texts.put(code + "/" + make, text);
            return this;
        }

        @Override
        public String describe(String code) {
            return texts.get(code + "/" + null);
        }

        @Override
        public String describeForMake(String code, String make) {
            return make == null ? null : texts.get(code + "/" + make);
        }
    }
}
