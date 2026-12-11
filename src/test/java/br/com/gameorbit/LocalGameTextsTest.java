package br.com.gameorbit;

import br.com.gameorbit.localgames.GameEngine;
import br.com.gameorbit.localgames.LocalCandidate;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Keys the local game dialog builds at run time exist in both languages. */
class LocalGameTextsTest {
    private static Properties load(String name) throws IOException {
        Properties p = new Properties();
        try (InputStream in = LocalGameTextsTest.class.getResourceAsStream("/i18n/" + name)) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    @Test
    void confidenceSignalAndEngineTextsExistInBothLanguages() throws IOException {
        for (String file : new String[]{"messages_en_US.properties", "messages_pt_BR.properties"}) {
            Properties p = load(file);
            for (LocalCandidate.Confidence c : LocalCandidate.Confidence.values()) assertTrue(p.containsKey("local.detect.confidence." + c.name()), file + c);
            for (LocalCandidate.Signal s : LocalCandidate.Signal.values()) assertTrue(p.containsKey("local.detect.signal." + s.name()), file + s);
            for (GameEngine e : GameEngine.values()) assertTrue(p.containsKey("local.detect.engine." + e.name()), file + e);
        }
    }
}
