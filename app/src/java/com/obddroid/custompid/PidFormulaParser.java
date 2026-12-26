package com.obddroid.custompid;

import android.util.Log;

import com.obddroid.utils.DebugLog;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Parser and evaluator for custom PID formulas
 * Supports expressions like: (A*256+B)/10, A-40, (A*100)/255
 *
 * <p>A formula is parsed first and calculated after. Parsing needs no byte values, and refuses
 * everything that is not in this grammar (spaces may stand between the parts, not inside them):
 *
 * <pre>
 *   sum     = product { ("+" | "-") product }
 *   product = signed { ("*" | "/") signed }
 *   signed  = "-" signed | power
 *   power   = operand { "^" exponent }
 *   exponent = "-" exponent | operand
 *   operand = number | "A" | "B" | "C" | "D" | "(" sum ")"
 *           | "abs" "(" sum ")" | ("min" | "max") "(" sum "," sum ")"
 *   number  = 12, 0.5, .5, 5. or 1E-3
 * </pre>
 *
 * So a minus applies to all of the power after it: -A^2 is -(A^2). Powers in a row are taken from
 * the left, as a spreadsheet does: 2^3^2 is (2^3)^2 = 64.
 *
 * @author Wal33D
 */
public class PidFormulaParser {
    private static final String TAG = "PidFormulaParser";

    /** Brackets and signs inside each other: far more than a formula needs, and safe on any stack. */
    private static final int MAX_DEPTH = 100;

    /**
     * Evaluate a formula with given byte values
     *
     * @param formula Formula string, e.g., "(A*256+B)/10"
     * @param bytes   OBD response bytes (A=bytes[0], B=bytes[1], etc.)
     * @return Calculated value, always a finite number
     * @throws NoValueException if the formula is valid but has no result for these bytes, such as
     *     a division by zero
     * @throws FormulaException if formula is invalid or needs a byte that is not there
     */
    public static double evaluate(String formula, int[] bytes) throws FormulaException {
        List<Step> steps = new Parser(formula).parse();
        if (bytes == null || bytes.length == 0) {
            throw new FormulaException("No byte values provided");
        }

        Deque<Double> stack = new ArrayDeque<>();
        for (Step step : steps) {
            step.run(stack, bytes);
        }
        double result = stack.pop();
        DebugLog.d(TAG, "Formula: " + formula + " Result: " + result);
        if (Double.isNaN(result) || Double.isInfinite(result)) {
            throw new NoValueException("The result is not a number");
        }
        return result;
    }

    /**
     * Validate formula syntax without evaluating
     */
    public static boolean isValidFormula(String formula) {
        String refusal = refusal(formula);
        if (refusal != null) {
            Log.w(TAG, "Invalid formula: " + formula + ": " + refusal);
        }
        return refusal == null;
    }

    /** Why this text is not a valid formula, or null if it is one. */
    public static String refusal(String formula) {
        try {
            new Parser(formula).parse();
            return null;
        } catch (FormulaException e) {
            return e.getMessage();
        }
    }

    /** One step of the calculation: takes its operands off the stack and puts its result there. */
    private interface Step {
        void run(Deque<Double> stack, int[] bytes) throws FormulaException;
    }

    /** A calculation with two operands. */
    private interface Binary {
        double apply(double a, double b) throws FormulaException;
    }

    /** Turns the text of one formula into steps, each operand before the operator that uses it. */
    private static final class Parser {
        /** Stands for the end of the text. */
        private static final char END = '\0';

        private final String text;
        private final List<Step> steps = new ArrayList<>();
        private int pos;
        private int depth;

        Parser(String formula) {
            this.text = formula == null ? "" : formula;
        }

        List<Step> parse() throws FormulaException {
            if (text.trim().isEmpty()) {
                throw new FormulaException("Formula is empty");
            }
            sum();
            peek();
            if (pos < text.length()) {
                throw unexpected();
            }
            return steps;
        }

        private void sum() throws FormulaException {
            product();
            while (true) {
                if (accept('+')) {
                    product();
                    binary((a, b) -> a + b);
                } else if (accept('-')) {
                    product();
                    binary((a, b) -> a - b);
                } else {
                    return;
                }
            }
        }

        private void product() throws FormulaException {
            signed();
            while (true) {
                if (accept('*')) {
                    signed();
                    binary((a, b) -> a * b);
                } else if (accept('/')) {
                    signed();
                    binary(PidFormulaParser::divide);
                } else {
                    return;
                }
            }
        }

        private void signed() throws FormulaException {
            if (accept('-')) {
                enter();
                signed();
                depth--;
                negate();
            } else {
                power();
            }
        }

        private void power() throws FormulaException {
            operand();
            while (accept('^')) {
                exponent();
                binary(Math::pow);
            }
        }

        private void exponent() throws FormulaException {
            if (accept('-')) {
                enter();
                exponent();
                depth--;
                negate();
            } else {
                operand();
            }
        }

        private void operand() throws FormulaException {
            char c = peek();
            if (c >= 'A' && c <= 'D') {
                pos++;
                int index = c - 'A';
                steps.add((stack, bytes) -> {
                    if (index >= bytes.length) {
                        throw new FormulaException("The answer has no byte " + c);
                    }
                    stack.push((double) (bytes[index] & 0xFF));
                });
            } else if (isDigit(c) || c == '.') {
                double number = number();
                steps.add((stack, bytes) -> stack.push(number));
            } else if (c == '(') {
                open();
                sum();
                close();
            } else if (acceptWord("abs")) {
                open();
                sum();
                close();
                steps.add((stack, bytes) -> stack.push(Math.abs(stack.pop())));
            } else if (acceptWord("min")) {
                twoArguments();
                binary(Math::min);
            } else if (acceptWord("max")) {
                twoArguments();
                binary(Math::max);
            } else {
                throw unexpected();
            }
        }

        private void twoArguments() throws FormulaException {
            open();
            sum();
            expect(',');
            sum();
            close();
        }

        /** Reads digits with at most one point, and an exponent such as E-3 or e3. */
        private double number() throws FormulaException {
            int start = pos;
            int digits = digits();
            if (at(pos) == '.') {
                pos++;
                digits += digits();
            }
            if (digits == 0) {
                pos = start;
                throw unexpected();
            }
            if (at(pos) == 'E' || at(pos) == 'e') {
                pos++;
                if (at(pos) == '+' || at(pos) == '-') {
                    pos++;
                }
                if (digits() == 0) {
                    throw unexpected();
                }
            }
            double number = Double.parseDouble(text.substring(start, pos));
            if (Double.isInfinite(number)) {
                throw new FormulaException("Number too large: " + text.substring(start, pos));
            }
            return number;
        }

        /** Skips digits; returns how many there were. */
        private int digits() {
            int start = pos;
            while (isDigit(at(pos))) {
                pos++;
            }
            return pos - start;
        }

        private void open() throws FormulaException {
            expect('(');
            enter();
        }

        private void close() throws FormulaException {
            expect(')');
            depth--;
        }

        private void enter() throws FormulaException {
            if (++depth > MAX_DEPTH) {
                throw new FormulaException("Too many brackets or signs inside each other");
            }
        }

        private void negate() {
            steps.add((stack, bytes) -> stack.push(-stack.pop()));
        }

        private void binary(Binary operation) {
            steps.add((stack, bytes) -> {
                double b = stack.pop();
                double a = stack.pop();
                stack.push(operation.apply(a, b));
            });
        }

        /** The next character that is not a space, or {@link #END}; it is not taken yet. */
        private char peek() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
            return at(pos);
        }

        private boolean accept(char wanted) {
            if (peek() != wanted) {
                return false;
            }
            pos++;
            return true;
        }

        private boolean acceptWord(String wanted) {
            peek();
            if (!text.startsWith(wanted, pos)) {
                return false;
            }
            pos += wanted.length();
            return true;
        }

        private void expect(char wanted) throws FormulaException {
            if (!accept(wanted)) {
                throw unexpected();
            }
        }

        private char at(int index) {
            return index < text.length() ? text.charAt(index) : END;
        }

        private FormulaException unexpected() {
            return new FormulaException(peek() == END ? "The formula is not complete"
                    : "Unexpected '" + peek() + "' at position " + (pos + 1));
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }
    }

    private static double divide(double a, double b) throws NoValueException {
        if (b == 0) {
            throw new NoValueException("Division by zero");
        }
        return a / b;
    }

    /**
     * Exception for formula parsing/evaluation errors
     */
    public static class FormulaException extends Exception {
        public FormulaException(String message) {
            super(message);
        }

        public FormulaException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** The formula is valid, but it has no result for these bytes. Other bytes may give one. */
    public static class NoValueException extends FormulaException {
        public NoValueException(String message) {
            super(message);
        }
    }
}
