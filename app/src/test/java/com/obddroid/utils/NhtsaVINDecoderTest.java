package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** obd-15s6: NHTSA answers a wrong VIN too; every answer it gave counted as a good decode. Invented answers. */
public class NhtsaVINDecoderTest {

    private static final String VIN = "TESTVN00200000001"; // invented

    /** An answer from pairs of variable and value. */
    static String answer(String... pairs) {
        StringBuilder json = new StringBuilder("{\"Count\":1,\"Results\":[");
        for (int i = 0; i < pairs.length; i += 2) {
            json.append(i == 0 ? "" : ",").append("{\"Variable\":\"").append(pairs[i]).append("\",\"Value\":")
                    .append(pairs[i + 1] == null ? "null" : "\"" + pairs[i + 1] + "\"").append("}");
        }
        return json.append("]}").toString();
    }

    private static VehicleData decode(String... pairs) {
        return NhtsaVINDecoder.parseNhtsaResponse(answer(pairs), VIN);
    }

    @Test
    public void code0IsACleanDecode() {
        VehicleData data = decode("Error Code", "0", "Error Text", "0 - VIN decoded clean", "Make", "TESTMAKE");
        assertTrue(data.isValid());
        assertEquals("TESTMAKE", data.make);
        assertNull(data.decodeNote);
    }

    @Test
    public void anAnswerWithoutACodeIsJudgedByItsMake() {
        assertTrue(decode("Make", "TESTMAKE").isValid());
        assertFalse(decode("Make", null).isValid());
    }

    @Test
    public void code1WithAMakeIsADecodeWithANote() {
        VehicleData data = decode("Error Code", "1", "Error Text", "1 - Check Digit is wrong", "Make", "TESTMAKE");
        assertTrue(data.isValid());
        assertEquals("1 - Check Digit is wrong", data.decodeNote);
        assertEquals("NHTSA error code 1", decode("Make", "TESTMAKE", "Error Code", "1").decodeNote);
    }

    @Test
    public void withoutAMakeTheDecodeFailed() {
        VehicleData data = decode("Error Code", "7,11", "Error Text", "7 - Not registered; 11 - Model Year",
                "Make", null, "Model", "");
        assertFalse(data.isValid());
        assertEquals("7 - Not registered; 11 - Model Year", data.getErrorMessage());
    }
}
