package com.obddroid.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * No log call that a release build keeps may be handed a VIN without {@link VinMask} (obd-a0w).
 * It goes by names ({@code vin}, {@code currentVin}, {@code getVin()}), so a VIN held in a variable
 * called something else gets past it. The one exception is a file name built from a VIN (obd-g58x):
 * in the file that builds it, neither that name nor {@code file.getName()} may be logged as it is.
 * {@link DebugLog} is silent in release builds and not checked.
 */
public class NoRawVinInLogTest {

    /** The start of a java.util.logging or android.util.Log call. */
    private static final Pattern LOG_CALL = Pattern.compile(
        "\\b(?:log|logger|LOG|LOGGER)\\.(?:severe|warning|info|config|fine|finer|finest|log)\\("
            + "|\\bLog\\.(?:v|d|i|w|e|wtf)\\(");
    private static final Pattern STRING = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"");
    private static final Pattern MASKED = Pattern.compile("\\b(?:VinMask\\.mask|maskV(?:in|IN)|logName)\\([\\w.]*(?:\\(\\))?\\)");
    /** Uses that reveal nothing: a null check, the length, whether it is empty. */
    private static final Pattern HARMLESS = Pattern.compile(
        "[\\w.]+(?:\\(\\))?\\s*[!=]=\\s*null|[\\w.]+(?:\\(\\))?\\.(?:length|isEmpty)\\(\\)");
    private static final Pattern RAW_VIN = Pattern.compile("\\b(?:\\w*[a-z])?(?:vin|Vin|VIN)\\b");

    /** A file name variable and the expression it is set to. */
    private static final Pattern FILE_NAME = Pattern.compile("\\b(\\w*[fF]ile_?[nN]ame)\\s*=(?!=)([^;]*);");
    private static final Pattern VIN_PART = Pattern.compile("\\bvin[A-Z]\\w*\\b");
    private static final Pattern NAME_OF_FILE = Pattern.compile("\\b\\w*[fF]ile\\.getName\\(\\)");

    @Test
    public void noLogCallGetsARawVin() throws IOException {
        File sources = new File("src/java");
        assertTrue("src/java not found from " + new File(".").getAbsolutePath(), sources.isDirectory());
        List<String> derived = derivedPaths();
        List<String> hits = new ArrayList<>();
        int calls = 0;
        try (Stream<Path> files = Files.walk(sources.toPath())) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java"))::iterator) {
                String path = "app/" + p.toString().replace(File.separatorChar, '/');
                if (derived.stream().anyMatch(path::startsWith)) {
                    continue;
                }
                String source = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
                Set<String> vinFileNames = vinFileNames(source);
                Matcher m = LOG_CALL.matcher(source);
                while (m.find()) {
                    calls++;
                    String arguments = arguments(source, m.end());
                    if (hasRawVin(arguments) || hasVinFileName(arguments, vinFileNames)) {
                        hits.add(path + ":" + (source.substring(0, m.start()).split("\n", -1).length));
                    }
                }
            }
        }
        assertTrue("only " + calls + " log calls found, the search is broken", calls > 100);
        assertEquals("raw VIN in a log call, use VinMask.mask()", new ArrayList<String>(), hits);
    }

    @Test
    public void theCheckTellsARawVinFromAMaskedOne() {
        assertTrue(hasRawVin("\"Cleared all scans for VIN: \" + vin"));
        assertTrue(hasRawVin("TAG, \"VIN \" + VinMask.mask(vin) + currentVin"));
        assertTrue(hasRawVin("\"for \" + manager.getCurrentVIN()"));
        assertFalse(hasRawVin("\"Cleared all scans for VIN: \" + VinMask.mask(vin)"));
        assertFalse(hasRawVin("TAG, \"Saved for \" + maskVIN(vin)"));
        assertFalse(hasRawVin("\"VIN cached: \" + (vin != null) + vin.length()"));
        assertFalse(hasRawVin("\"timed out after \" + VIN_RETRIEVAL_TIMEOUT_MS"));
        assertEquals("\"a)\" + f(vin)", arguments("log.info(\"a)\" + f(vin)); next(vin);", 9));
    }

    @Test
    public void theCheckKnowsAFileNameBuiltFromAVin() {
        Set<String> names = vinFileNames("String filename = vinSafe + \"_\" + time + \".json\";");
        assertEquals(Collections.singleton("filename"), names);
        assertTrue(hasVinFileName("TAG, \"Saved scan: \" + filename", names));
        assertTrue(hasVinFileName("TAG, \"Not loaded: \" + file.getName(), e", names));
        assertFalse(hasVinFileName("TAG, \"Saved scan: \" + logName(filename)", names));
        assertFalse(hasVinFileName("TAG, \"Not loaded: \" + logName(file.getName())", names));
        assertEquals(Collections.singleton("fileName"), vinFileNames("fileName = name(report.getVin(), \"csv\");"));

        Set<String> none = vinFileNames("String filename = \"live_data_\" + timestamp + \".csv\";");
        assertTrue(none.isEmpty());
        assertFalse(hasVinFileName("\"exported: \" + filename + file.getName()", none));
    }

    private static boolean hasRawVin(String arguments) {
        return RAW_VIN.matcher(revealing(arguments)).find();
    }

    /** The code without its strings and without the uses of a VIN that reveal nothing. */
    private static String revealing(String arguments) {
        String code = STRING.matcher(arguments).replaceAll("\"\"");
        code = MASKED.matcher(code).replaceAll("masked");
        return HARMLESS.matcher(code).replaceAll("harmless");
    }

    /** The file name variables of a source file that are set to something with a VIN in it. */
    private static Set<String> vinFileNames(String source) {
        Set<String> names = new HashSet<>();
        Matcher m = FILE_NAME.matcher(source);
        while (m.find()) {
            String value = revealing(m.group(2));
            if (RAW_VIN.matcher(value).find() || VIN_PART.matcher(value).find()) {
                names.add(m.group(1));
            }
        }
        return names;
    }

    private static boolean hasVinFileName(String arguments, Set<String> vinFileNames) {
        if (vinFileNames.isEmpty()) {
            return false;
        }
        String code = revealing(arguments);
        return NAME_OF_FILE.matcher(code).find()
            || vinFileNames.stream().anyMatch(name -> Pattern.compile("\\b" + name + "\\b").matcher(code).find());
    }

    /** The text from {@code start} to the parenthesis that closes the call, strings respected. */
    private static String arguments(String source, int start) {
        int depth = 1;
        char quote = 0;
        for (int i = start; i < source.length(); i++) {
            char c = source.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return source.substring(start, i);
            }
        }
        return source.substring(start);
    }

    /** Files that are being replaced and that clean work does not read (docs/rewrite/PLAN.md section 5). */
    private static List<String> derivedPaths() throws IOException {
        Path list = new File("../docs/rewrite/derived-paths.txt").toPath();
        if (!Files.exists(list)) {
            return new ArrayList<>(); // deleted with the last derived file
        }
        return Files.readAllLines(list, StandardCharsets.UTF_8).stream()
            .map(String::trim)
            .filter(line -> !line.isEmpty() && !line.startsWith("#"))
            .collect(Collectors.toList());
    }
}
