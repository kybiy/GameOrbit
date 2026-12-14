package br.com.gameorbit;

import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Keys the collection screens build from values (rule fields, operators, sorts, icons) exist in every bundle. */
final class CollectionTextsTest {
    @Test void everyBuiltKeyExistsInAllThreeBundles() throws Exception {
        Set<String> keys = new TreeSet<>(SmartRulesDialog.dynamicKeys());
        for (String kind : List.of("manual", "smart"))
            for (String form : List.of("one", "other")) keys.add("collections.a11y." + kind + "." + form);
        assertTrue(keys.size() > 40, "found " + keys.size());
        for (String bundle : List.of("messages.properties", "messages_en_US.properties", "messages_pt_BR.properties")) {
            Properties p = new Properties();
            try (var in = getClass().getResourceAsStream("/i18n/" + bundle)) {
                p.load(new InputStreamReader(Objects.requireNonNull(in, bundle), StandardCharsets.UTF_8));
            }
            List<String> missing = keys.stream().filter(k -> p.getProperty(k, "").isBlank()).toList();
            assertTrue(missing.isEmpty(), bundle + " is missing " + missing);
        }
    }
}
