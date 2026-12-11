package br.com.gameorbit;

import br.com.gameorbit.storage.GraphicsCache;
import br.com.gameorbit.storage.StorageMeasurement;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/** Keys built at run time by the graphics cache panel exist in both languages (the literal-key audit cannot see them). */
class GraphicsCacheTextsTest {
    private static Properties load(String name) throws IOException {
        Properties p = new Properties();
        try (InputStream in = GraphicsCacheTextsTest.class.getResourceAsStream("/i18n/" + name)) {
            p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    @Test
    void vendorAndStatusTextsExistInEnglishAndPortuguese() throws IOException {
        for (String file : new String[]{"messages_en_US.properties", "messages_pt_BR.properties"}) {
            Properties p = load(file);
            for (GraphicsCache.Vendor v : GraphicsCache.Vendor.values()) {
                assertTrue(p.containsKey("storage.cache.vendor." + v.name()), file + " vendor " + v);
            }
            for (StorageMeasurement.Status s : StorageMeasurement.Status.values()) {
                if (s.hasSize()) continue;
                assertTrue(p.containsKey("storage.status." + s.name()), file + " status " + s);
            }
        }
    }
}
