package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.custompid.PidFormulaParser.FormulaException;
import com.obddroid.custompid.PidFormulaParser.NoValueException;

import org.junit.Test;

/** The formulas of custom PIDs (obd-t6vx, obd-c542). All bytes are invented. */
public class PidFormulaParserTest {

    @Test
    public void commonFormulasGiveTheirNumber() throws Exception {
        assertValue(50, "(A*256+B)/10", 1, 244);
        assertValue(-15, "A-40", 25);
        assertValue(70, "100-(A+B)", 10, 20);
        assertValue(90, "-A+100", 10);
        assertValue(10, "abs(A-B)", 10, 20);
        assertValue(20, "(A*100)/255", 51);
        assertValue(-20, "2*-A", 10);
        assertValue(50, "A--40", 10);
        assertValue(0.1, "A^-1", 10);
        assertValue(7, "10-2-1");
        assertValue(5, "100/10/2");
        assertValue(14, "2+3*4");
        assertValue(6.5, " ( A + .5 ) * 1.0 ", 6);
        assertValue(1 + 2 * 3 - 4, "A+B*C-D", 1, 2, 3, 4);
        assertValue(255, "A", 0xFF);
    }

    @Test
    public void aMinusAppliesToTheWholeBracketOrPowerAfterIt() throws Exception {
        assertValue(-30, "-(A+B)", 10, 20);
        assertValue(-500, "50*-(A-10)", 20);
        assertValue(-100, "-A^2", 10);
        assertValue(100, "(-A)^2", 10);
        assertValue(-10, "-abs(A-B)", 10, 20);
        assertValue(-10, "-min(A,B)", 10, 20);
        assertValue(10, "--A", 10);
    }

    @Test
    public void smallAndLargeResultsOfAFunctionKeepTheirSize() throws Exception {
        assertValue(0.0005, "min(A*0.0001,1)", 5);
        assertValue(0.0005, "abs(A*0.0001)", 5);
        assertValue(0.0005, "max(A*0.0001,0)", 5);
        assertValue(100.0 * 65536 * 256, "max(A*65536*256,1)", 100);
    }

    @Test
    public void aNumberMayHaveAnExponent() throws Exception {
        assertValue(0.01, "A*1E-3", 10);
        assertValue(0.01, "A*1e-3", 10);
        assertValue(15000, "A*1.5E+3", 10);
        assertValue(1000, "1E3");
    }

    @Test
    public void functionsMayStandInsideEachOther() throws Exception {
        assertValue(20, "min(max(A,B),50)", 10, 20);
        assertValue(50, "min(max(A,B),50)", 10, 200);
        assertValue(10, "max(min(A,B),abs(-A))", 10, 5);
        assertValue(40, "min((A+B)*2,abs(A-B)*4)", 10, 20);
    }

    /** As a spreadsheet does. A saved formula keeps the number it always gave. */
    @Test
    public void powersInARowAreTakenFromTheLeft() throws Exception {
        assertValue(64, "2^3^2");
    }

    @Test
    public void aFormulaThatDividesByAByteIsValid() throws Exception {
        assertValue(100, "1000/A", 10);
        assertValue(0.5, "A/B", 10, 20);
        assertValue(25, "(A*100)/(A+B)", 10, 30);
    }

    @Test
    public void aFormulaWithoutAResultForTheseBytesIsValidButHasNoValue() throws Exception {
        assertNoValue("A/B", 10, 0);
        assertNoValue("1000/A", 0);
        assertNoValue("min(1000/A,50)", 0);
        assertNoValue("(A-40)^0.5", 10);
        assertNoValue("A^B^C", 255, 255, 255);
        assertValue(0.5, "A/B", 10, 20);
    }

    @Test
    public void whatIsNotAFormulaIsRefused() {
        for (String formula : new String[] {null, "", "  ",
                "signed(A)", "2A", "A2", "A B", "AB", "1 2", "2(A)", "(A)(B)", "E", "A*F", "a*2", "A%2", "A&B",
                "A*1,5", "A,B", "1.2.3", ".", "1E", "1E-", "A*1E999", "A\0", "0x10",
                "1000/", "*A", "+A", "A+", "A+*B", "()", "(A", "A)", ")A(", "(A*",
                "min(A)", "min(A,B,C)", "min(A,)", "min A,B", "min", "max(A,B", "abs()", "abs(A,B)", "absA"}) {
            assertFalse(formula + " is taken as valid", PidFormulaParser.isValidFormula(formula));
            try {
                double value = PidFormulaParser.evaluate(formula, new int[] {1, 2, 3, 4});
                fail(formula + " gives " + value);
            } catch (NoValueException e) {
                fail(formula + " is refused only for these bytes");
            } catch (FormulaException expected) {
                assertFalse(expected.getMessage().isEmpty());
            }
        }
    }

    @Test
    public void aByteTheAnswerDoesNotHaveIsAnError() {
        assertTrue(PidFormulaParser.isValidFormula("A*256+B"));
        for (int[] bytes : new int[][] {null, {}, {1}}) {
            try {
                fail("gives " + PidFormulaParser.evaluate("A*256+B", bytes));
            } catch (NoValueException e) {
                fail("the vehicle did not answer what the formula needs");
            } catch (FormulaException expected) {
                assertFalse(expected.getMessage().isEmpty());
            }
        }
    }

    @Test
    public void veryDeepBracketsAreRefusedAndALongSumIsNot() throws Exception {
        assertFalse(PidFormulaParser.isValidFormula("(".repeat(50_000) + "A" + ")".repeat(50_000)));
        assertFalse(PidFormulaParser.isValidFormula("-".repeat(50_000) + "A"));
        assertValue(50_001, "A" + "+A".repeat(50_000), 1);
    }

    private static void assertValue(double expected, String formula, int... bytes) throws FormulaException {
        assertTrue(formula + " is refused", PidFormulaParser.isValidFormula(formula));
        int[] data = bytes.length == 0 ? new int[] {0} : bytes;
        assertEquals(formula, expected, PidFormulaParser.evaluate(formula, data), 1e-9);
    }

    private static void assertNoValue(String formula, int... bytes) throws FormulaException {
        assertTrue(formula + " is refused", PidFormulaParser.isValidFormula(formula));
        try {
            fail(formula + " gives " + PidFormulaParser.evaluate(formula, bytes));
        } catch (NoValueException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }
}
