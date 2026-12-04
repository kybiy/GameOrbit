package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Stage 5: every text shown to the user comes from matching pt-BR / en-US bundles. */
class I18nCompletenessTest {
    private static final Path MAIN = Path.of("src", "main", "java");
    private static final Pattern PLACEHOLDER = Pattern.compile("%(?:\\d+\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[sdfn%]");

    private static Properties load(String name) throws IOException {
        Properties p = new Properties();
        try (var in = I18nCompletenessTest.class.getResourceAsStream("/i18n/" + name)) {
            assertNotNull(in, name);
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    private static List<String> placeholders(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) if (!m.group().equals("%%")) out.add(m.group().replaceAll("[^sdfn]", ""));
        Collections.sort(out);
        return out;
    }

    private static String sources() throws IOException {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                all.append(Files.readString(f, StandardCharsets.UTF_8)).append('\n');
            }
        }
        return all.toString();
    }

    @Test
    void placeholdersMatchBetweenLanguagesAndNoValueIsEmpty() throws IOException {
        Properties en = load("messages_en_US.properties");
        Properties pt = load("messages_pt_BR.properties");
        assertEquals(en.keySet(), pt.keySet());
        List<String> problems = new ArrayList<>();
        for (String key : en.stringPropertyNames()) {
            String e = en.getProperty(key), p = pt.getProperty(key);
            if (e.isBlank() || p.isBlank()) problems.add(key + ": empty value");
            if (!placeholders(e).equals(placeholders(p))) problems.add(key + ": " + placeholders(e) + " vs " + placeholders(p));
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    @Test
    void everyLiteralKeyUsedInCodeExistsInBothLanguages() throws IOException {
        Properties en = load("messages_en_US.properties");
        Properties pt = load("messages_pt_BR.properties");
        String src = sources();
        Set<String> used = new TreeSet<>();
        Matcher t = Pattern.compile("\\.t\\(\\s*\"([a-zA-Z0-9_.]+)\"").matcher(src);
        while (t.find()) used.add(t.group(1));
        Matcher plural = Pattern.compile("\\.plural\\(\\s*\"([a-zA-Z0-9_.]+)\"").matcher(src);
        while (plural.find()) {
            used.add(plural.group(1) + ".one");
            used.add(plural.group(1) + ".other");
        }
        Matcher err = Pattern.compile("\"((?:error|griddb\\.err)\\.[a-zA-Z0-9_.]+)\"").matcher(src);
        while (err.find()) used.add(err.group(1));
        assertTrue(used.size() > 200, "scanner found " + used.size() + " keys");
        List<String> missing = used.stream().filter(k -> !en.containsKey(k) || !pt.containsKey(k)).toList();
        assertTrue(missing.isEmpty(), "Keys used in code but missing in a bundle: " + missing);
    }

    @Test
    void countTextsHaveSingularAndPluralFormsInsteadOfParentheses() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String bundle : List.of("messages.properties", "messages_en_US.properties", "messages_pt_BR.properties")) {
            Properties p = load(bundle);
            for (String key : p.stringPropertyNames()) {
                String v = p.getProperty(key);
                if (v.matches("(?s).*\\w\\((s|es)\\).*")) problems.add(bundle + " " + key + ": hand-made plural \"(s)\"");
                String base = key.endsWith(".one") ? key.substring(0, key.length() - 4) : "";
                if (key.endsWith(".one") && !p.containsKey(base + ".other") && !p.containsKey(base + ".many"))
                    problems.add(bundle + " " + key + ": no .other form");
                // A number glued to a plural noun must come from a .one/.other pair ("há %d dias" breaks for 1).
                boolean pluralForm = key.endsWith(".other") || key.endsWith(".many") || key.endsWith("Many"); // older one/many pairs
                if (!pluralForm && v.matches("(?is).*%(\\d\\$)?d (dias|days|horas|hours|minutos|minutes|segundos|seconds|jogos|games)\\b.*"))
                    problems.add(bundle + " " + key + ": count followed by a plural noun without a singular form");
            }
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    @Test
    void noPortugueseTextIsHardcodedInJavaStringLiterals() throws IOException {
        // Comments may be in any language; string literals with Portuguese letters must come from the bundles.
        Pattern literal = Pattern.compile("\"(?:[^\"\\\\\\n]|\\\\.)*[áàâãéêíóôõúçÁÀÂÃÉÊÍÓÔÕÚÇ](?:[^\"\\\\\\n]|\\\\.)*\"");
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i).strip();
                    if (line.startsWith("*") || line.startsWith("//") || line.startsWith("/*")) continue;
                    Matcher m = literal.matcher(line);
                    if (m.find()) found.add(f.getFileName() + ":" + (i + 1) + " " + m.group());
                }
            }
        }
        assertTrue(found.isEmpty(), "Hardcoded Portuguese literals:\n" + String.join("\n", found));
    }

    @Test
    void userMessageExceptionsAreTranslatedInBothLanguagesThroughTheCauseChain() {
        LocalizationService pt = new LocalizationService(LanguagePreference.PT_BR);
        LocalizationService en = new LocalizationService(LanguagePreference.EN_US);
        var inner = new UserMessageException("error.backup.invalid", "Invalid backup integrity");
        var wrapped = new IOException("restore failed", inner);

        assertEquals("Invalid backup integrity", inner.getMessage(), "logs keep English technical text");
        assertTrue(pt.describe(wrapped).startsWith("O arquivo não é um backup válido"));
        assertTrue(en.describe(wrapped).startsWith("The file is not a valid GameOrbit backup"));

        var grid = new GridDb.GridDbException(503, "griddb.err.unavailable", "SteamGridDB unavailable (HTTP 503)", 503);
        assertEquals("SteamGridDB indisponível (HTTP 503).", pt.describe(grid));
        assertEquals("SteamGridDB unavailable (HTTP 503).", en.describe(grid));
        assertEquals("plain", en.describe(new IOException("plain")));
        assertEquals("IOException", en.describe(new IOException()));
    }

    @Test
    void navigationIsIndependentOfTheLanguage() {
        assertEquals(Page.platform("Steam"), Page.platform("Steam"));
        assertTrue(Page.FAVORITES.isLibrary());
        assertFalse(Page.SETTINGS.isLibrary());
        assertThrows(IllegalArgumentException.class, () -> new Page(Page.Kind.PLATFORM, ""));
        assertThrows(IllegalArgumentException.class, () -> new Page(Page.Kind.SETTINGS, "Steam"));
        for (Page.Kind k : Page.Kind.values()) {
            assertTrue(k.name().matches("[A-Z_]+"), "page ids are code identifiers, not translated labels");
        }
    }
}
