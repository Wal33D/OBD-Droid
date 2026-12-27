package com.obddroid.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The keys of the vPIC patterns (obd-3tjl). The VIN is invented. */
public class VinKeyTest {

    /** Positions 4-8 are AB12C, positions 10-17 are RF000001. */
    private static final String VIN = "1ZZAB12C0RF000001";

    @Test
    public void aKeyStartsAtPosition4() {
        assertEquals(5, VinKey.match("AB12C", VIN));
        assertEquals(3, VinKey.match("AB1", VIN));
        assertEquals(1, VinKey.match("A", VIN));
        assertEquals(2, VinKey.match("*B*2", VIN));
    }

    @Test
    public void aShortKeyDoesNotMatchFurtherOn() {
        assertEquals(VinKey.NO_MATCH, VinKey.match("B12", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("12C", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("2", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("C", VIN));
    }

    @Test
    public void bothSidesOfTheBarMustMatch() {
        assertEquals(1, VinKey.match("*****|*F", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("*****|*G", VIN));
        assertEquals(4, VinKey.match("AB*|RF", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("AC*|RF", VIN));
        assertEquals(1, VinKey.match("*****|*******[0-4]", VIN));
    }

    @Test
    public void aSetHoldsCharactersAndRanges() {
        assertEquals(1, VinKey.match("[XAY]", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("[XBY]", VIN));
        assertEquals(1, VinKey.match("**[0-9]", VIN));
        assertEquals(1, VinKey.match("****[A-HJ]", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("****[D-HJ]", VIN));
        assertEquals(VinKey.NO_MATCH, VinKey.match("**[2-46-9]", VIN));
        assertEquals(1, VinKey.match("***[1-46-9AD]", VIN));
    }

    @Test
    public void aKeyLongerThanItsPartDoesNotMatch() {
        assertEquals(VinKey.NO_MATCH, VinKey.match("AB12C*", VIN));
    }
}
