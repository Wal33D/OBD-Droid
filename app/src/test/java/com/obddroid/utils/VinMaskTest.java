package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class VinMaskTest {

    @Test
    public void keepsOnlyTheLastFourCharacters() {
        assertEquals("***9186", VinMask.mask("1HGBH41JXMN109186"));
        assertEquals("***9186", VinMask.mask("  1HGBH41JXMN109186 "));
    }

    @Test
    public void nullOrShortValuesRevealNothing() {
        assertEquals("***", VinMask.mask(null));
        assertEquals("***", VinMask.mask(""));
        assertEquals("***", VinMask.mask("9186"));
    }

    @Test
    public void neverContainsTheFullVin() {
        String vin = "WVWZZZ1JZXW000001";
        assertFalse(VinMask.mask(vin).contains(vin.substring(0, 13)));
    }
}
