package br.com.gameorbit;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage 5: reproducible fuzzing and property tests for {@link ManifestParser} (JSON and Valve KeyValues).
 *
 * <p>Contract checked for every input: the parser either returns a value or throws
 * {@link IllegalArgumentException} — never another exception, never {@link StackOverflowError},
 * never an endless loop. Seeds are fixed, so any failure is reproducible: the assertion message
 * prints the seed, the iteration and the input.
 */
class ParserFuzzTest {
    private static final long[] SEEDS = {1L, 42L, 2026_11_30L, 0x0DDBA11L};
    private static final String ALPHABET = "{}[]\":,\\/ \t\r\nabcAZ019.-+eEtrufalsn\u00e9\u20ac\uFEFF\0";

    private static final String JSON_SAMPLE = """
            {"FormatVersion":0,"DisplayName":"Jogo \\"Teste\\" \\u00e9","InstallLocation":"C:\\\\Games\\\\X",
             "LaunchExecutable":"bin/x.exe","tags":[1,2.5,-3e2,true,false,null],"nested":{"a":{"b":[{}]}}}""";
    private static final String VDF_SAMPLE = """
            "libraryfolders"
            {
                // comment
                "0"
                {
                    "path"		"C:\\\\Program Files (x86)\\\\Steam"
                    "apps"
                    {
                        "431960"		"123"
                        "570"		"456"
                    }
                }
                "1" { "path" "D:\\\\SteamLibrary" }
            }""";

    // ---- contract helpers ----------------------------------------------------------------------

    private static void parseJson(String input, String context) {
        try {
            ManifestParser.jsonAny(input);
            ManifestParser.json(input);
        } catch (IllegalArgumentException expected) {
            // invalid input rejected
        } catch (Throwable t) {
            fail(context + " -> " + t + " for input: " + printable(input));
        }
    }

    private static void parseVdf(String input, String context) {
        try {
            ManifestParser.vdf(input);
        } catch (IllegalArgumentException expected) {
            // invalid input rejected
        } catch (Throwable t) {
            fail(context + " -> " + t + " for input: " + printable(input));
        }
    }

    private static String printable(String s) {
        String cut = s.length() > 300 ? s.substring(0, 300) + "…(" + s.length() + " chars)" : s;
        return cut.replace("\0", "\\0").replace("\n", "\\n");
    }

    private static String mutate(String base, Random r) {
        StringBuilder b = new StringBuilder(base);
        int edits = 1 + r.nextInt(6);
        for (int i = 0; i < edits && b.length() > 0; i++) {
            int at = r.nextInt(b.length());
            switch (r.nextInt(5)) {
                case 0 -> b.deleteCharAt(at);
                case 1 -> b.insert(at, ALPHABET.charAt(r.nextInt(ALPHABET.length())));
                case 2 -> b.setCharAt(at, ALPHABET.charAt(r.nextInt(ALPHABET.length())));
                case 3 -> b.setLength(at); // truncate
                default -> {
                    int end = Math.min(b.length(), at + 1 + r.nextInt(20));
                    b.insert(at, b.substring(at, end)); // duplicate a slice
                }
            }
        }
        return b.toString();
    }

    private static String randomText(Random r, int max) {
        int n = r.nextInt(max + 1);
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) b.append(ALPHABET.charAt(r.nextInt(ALPHABET.length())));
        return b.toString();
    }

    // ---- tests -----------------------------------------------------------------------------------

    @Test
    void validSamplesParse() {
        Map<String, Object> json = ManifestParser.json(JSON_SAMPLE);
        assertEquals("bin/x.exe", ManifestParser.str(json, "LaunchExecutable"));
        assertEquals("Jogo \"Teste\" \u00e9", ManifestParser.str(json, "DisplayName"));
        Map<String, Object> vdf = ManifestParser.map(ManifestParser.vdf(VDF_SAMPLE).get("libraryfolders"));
        assertEquals("D:\\SteamLibrary", ManifestParser.str(ManifestParser.map(vdf.get("1")), "path"));
    }

    @Test
    void everyTruncationIsParsedOrRejected() {
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (int i = 0; i <= JSON_SAMPLE.length(); i++) parseJson(JSON_SAMPLE.substring(0, i), "json prefix " + i);
            for (int i = 0; i <= VDF_SAMPLE.length(); i++) parseVdf(VDF_SAMPLE.substring(0, i), "vdf prefix " + i);
        });
        assertThrows(IllegalArgumentException.class, () -> ManifestParser.json("{\"a\":"));
        assertThrows(IllegalArgumentException.class, () -> ManifestParser.vdf("\"a\" { \"b\" \"c\""));
    }

    @Test
    void mutatedInputsNeverCrashOrHang() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            for (long seed : SEEDS) {
                Random r = new Random(seed);
                for (int i = 0; i < 1500; i++) {
                    parseJson(mutate(JSON_SAMPLE, r), "seed " + seed + " json mutation " + i);
                    parseVdf(mutate(VDF_SAMPLE, r), "seed " + seed + " vdf mutation " + i);
                }
            }
        });
    }

    @Test
    void randomInputsNeverCrashOrHang() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            for (long seed : SEEDS) {
                Random r = new Random(seed * 31 + 7);
                for (int i = 0; i < 2000; i++) {
                    String s = randomText(r, 200);
                    parseJson(s, "seed " + seed + " random json " + i);
                    parseVdf(s, "seed " + seed + " random vdf " + i);
                }
            }
        });
    }

    @Test
    void invalidEscapesAndUnexpectedCharactersAreRejected() {
        for (String bad : List.of("\"\\x\"", "\"\\u12\"", "\"\\u12G4\"", "\"\\", "\"abc", "{\"a\" 1}", "{1:2}",
                "[1,]", "[,1]", "{\"a\":1,}", "tru", "nul", "--1", "1e", "[\"a\" \"b\"]", "{\"a\":1 \"b\":2}", "", "   ")) {
            assertThrows(IllegalArgumentException.class, () -> ManifestParser.jsonAny(bad), bad);
        }
        for (String bad : List.of("}", "\"a\" {", "\"a\"", "\"a\" { \"b\" { }", "{", "\"unterminated")) {
            assertThrows(IllegalArgumentException.class, () -> ManifestParser.vdf(bad), bad);
        }
        // A lone backslash before the closing quote in VDF is kept literally, as Steam writes paths.
        assertEquals("C:\\x", ManifestParser.str(ManifestParser.vdf("\"k\" \"C:\\x\""), "k"));
    }

    @Test
    void excessiveDepthIsRejectedWithoutStackOverflow() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            String deepArray = "[".repeat(100_000) + "]".repeat(100_000);
            assertThrows(IllegalArgumentException.class, () -> ManifestParser.jsonAny(deepArray));
            String deepObject = "{\"a\":".repeat(50_000) + "1" + "}".repeat(50_000);
            assertThrows(IllegalArgumentException.class, () -> ManifestParser.json(deepObject));
            String deepVdf = "\"a\" {".repeat(50_000) + "}".repeat(50_000);
            assertThrows(IllegalArgumentException.class, () -> ManifestParser.vdf(deepVdf));
        });
        // The limit (96) still accepts realistic depth.
        String ok = "[".repeat(90) + "]".repeat(90);
        assertDoesNotThrow(() -> ManifestParser.jsonAny(ok));
    }

    @Test
    void unexpectedStructuresDegradeToEmptyValues() {
        // Callers use map()/str(), which never throw on the wrong type.
        Map<String, Object> notAnObject = ManifestParser.json("[1,2,3]");
        assertTrue(notAnObject.isEmpty());
        assertEquals("", ManifestParser.str(ManifestParser.json("{\"k\":5}"), "k"));
        assertTrue(ManifestParser.map("text").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> ManifestParser.jsonArray("{\"a\":1}"));
        assertTrue(ManifestParser.jsonArray("[1,\"x\",null]").stream().allMatch(Map::isEmpty));
    }

    @Test
    void largeInputsStayLinearAndManifestReaderEnforcesItsLimit() throws IOException {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < 200_000; i++) b.append(i == 0 ? "" : ",").append("{\"n\":").append(i).append('}');
        String big = b.append(']').toString(); // ~2.5 MB
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertEquals(200_000, ManifestParser.jsonArray(big).size()));

        Path tmp = Files.createTempFile("gameorbit-fuzz-", ".json");
        try {
            Files.write(tmp, new byte[8 * 1024 * 1024 + 1]);
            IOException e = assertThrows(IOException.class, () -> Detector.readManifest(tmp));
            assertTrue(e.getMessage().contains("too large"));
            Files.write(tmp, new byte[]{(byte) 0xC3, (byte) 0x28}); // invalid UTF-8
            assertThrows(IOException.class, () -> Detector.readManifest(tmp));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Test
    void randomJsonDocumentsRoundTrip() {
        for (long seed : SEEDS) {
            Random r = new Random(seed);
            for (int i = 0; i < 300; i++) {
                Object value = randomValue(r, 0);
                String text = write(value);
                assertEquals(value, ManifestParser.jsonAny(text), "seed " + seed + " #" + i + ": " + printable(text));
            }
        }
    }

    @Test
    void randomVdfDocumentsRoundTrip() {
        for (long seed : SEEDS) {
            Random r = new Random(seed);
            for (int i = 0; i < 300; i++) {
                Map<String, Object> doc = randomVdf(r, 0);
                String text = writeVdf(doc);
                assertEquals(doc, ManifestParser.vdf(text), "seed " + seed + " #" + i + ": " + printable(text));
            }
        }
    }

    // ---- generators / writers for the round-trip properties --------------------------------------

    private static Object randomValue(Random r, int depth) {
        int kind = depth > 4 ? r.nextInt(4) : r.nextInt(6);
        return switch (kind) {
            case 0 -> randomString(r);
            case 1 -> (double) (r.nextInt(2_000_001) - 1_000_000) / (1 + r.nextInt(4));
            case 2 -> r.nextBoolean();
            case 3 -> null;
            case 4 -> {
                List<Object> list = new ArrayList<>();
                for (int i = r.nextInt(4); i > 0; i--) list.add(randomValue(r, depth + 1));
                yield list;
            }
            default -> {
                Map<String, Object> m = new LinkedHashMap<>();
                for (int i = r.nextInt(4); i > 0; i--) m.put(randomString(r), randomValue(r, depth + 1));
                yield m;
            }
        };
    }

    private static String randomString(Random r) {
        String chars = "aZ09 _-\"\\/\n\t\u00e9\u20ac{}[]:,";
        StringBuilder b = new StringBuilder();
        for (int i = r.nextInt(8); i > 0; i--) b.append(chars.charAt(r.nextInt(chars.length())));
        return b.toString();
    }

    private static String write(Object v) {
        if (v == null) return "null";
        if (v instanceof Boolean || v instanceof Double) return String.valueOf(v);
        if (v instanceof String s) {
            StringBuilder b = new StringBuilder("\"");
            for (char c : s.toCharArray()) {
                switch (c) {
                    case '"' -> b.append("\\\"");
                    case '\\' -> b.append("\\\\");
                    case '\n' -> b.append("\\n");
                    case '\t' -> b.append("\\t");
                    default -> b.append(c < 0x80 ? String.valueOf(c) : String.format("\\u%04x", (int) c));
                }
            }
            return b.append('"').toString();
        }
        if (v instanceof List<?> l) {
            StringJoiner j = new StringJoiner(", ", "[", "]");
            l.forEach(x -> j.add(write(x)));
            return j.toString();
        }
        StringJoiner j = new StringJoiner(",\n", "{", "}");
        ((Map<?, ?>) v).forEach((k, x) -> j.add(write(k) + " : " + write(x)));
        return j.toString();
    }

    private static Map<String, Object> randomVdf(Random r, int depth) {
        Map<String, Object> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 1 + r.nextInt(3); i > 0; i--) {
            String key = "k" + r.nextInt(50);
            m.put(key, depth < 3 && r.nextBoolean() ? randomVdf(r, depth + 1) : "v " + r.nextInt(1000) + " C:\\dir");
        }
        return m;
    }

    @SuppressWarnings("unchecked")
    private static String writeVdf(Map<String, Object> m) {
        StringBuilder b = new StringBuilder();
        m.forEach((k, v) -> {
            b.append('"').append(k).append("\"\t");
            if (v instanceof Map<?, ?> child) b.append("{\n").append(writeVdf((Map<String, Object>) child)).append("}\n");
            else b.append('"').append(((String) v).replace("\\", "\\\\")).append("\"\n");
        });
        return b.toString();
    }
}
