package br.com.gameorbit;

import br.com.gameorbit.deals.DealsQuery;
import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dates, numbers and prices in both interface languages, independent of the Java runtime's locale data and
 * of the JVM's default locale; system language detection; and the bundles' encoding.
 */
final class LocalizationFormattingTest {
    private static final String NBSP = " ";
    private final LocalizationService pt = new LocalizationService(LanguagePreference.PT_BR);
    private final LocalizationService en = new LocalizationService(LanguagePreference.EN_US);

    @Test
    void portugueseStatisticsUsePortugueseWeekdaysAndMonths() {
        LocalDate monday = LocalDate.of(2026, 12, 7);
        List<String> ptDays = new ArrayList<>(), enDays = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            ptDays.add(pt.formatWeekdayShort(monday.plusDays(i)));
            enDays.add(en.formatWeekdayShort(monday.plusDays(i)));
        }
        assertEquals(List.of("seg", "ter", "qua", "qui", "sex", "sáb", "dom"), ptDays);
        assertEquals(List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), enDays);

        List<String> ptMonths = new ArrayList<>(), enMonths = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            ptMonths.add(pt.formatMonthShort(LocalDate.of(2026, m, 1)));
            enMonths.add(en.formatMonthShort(LocalDate.of(2026, m, 1)));
        }
        assertEquals(List.of("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez"), ptMonths);
        assertEquals(List.of("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"), enMonths);
    }

    @Test
    void datesAndTimesFollowTheInterfaceLanguage() {
        assertEquals("08 dez 2026", pt.formatDate(LocalDate.of(2026, 12, 8)));
        assertEquals("Dec 8, 2026", en.formatDate(LocalDate.of(2026, 12, 8)));
        assertEquals("01 fev 2027, 21:05", pt.formatDateTime(LocalDateTime.of(2027, 2, 1, 21, 5)));
        assertEquals("Feb 1, 2027, 9:05 PM", en.formatDateTime(LocalDateTime.of(2027, 2, 1, 21, 5)));
        assertEquals("May 3, 2027, 12:00 AM", en.formatDateTime(LocalDateTime.of(2027, 5, 3, 0, 0)));
        assertEquals("May 3, 2027, 12:30 PM", en.formatDateTime(LocalDateTime.of(2027, 5, 3, 12, 30)));
        Instant noon = LocalDateTime.of(2026, 12, 8, 12, 0).atZone(ZoneId.systemDefault()).toInstant();
        assertEquals("08 dez 2026", pt.formatDate(noon));
        assertEquals("12:00", pt.formatTime(noon));
        assertEquals("12:00 PM", en.formatTime(noon));
        assertEquals("—", pt.formatDate((Instant) null));
    }

    @Test
    void numbersUseTheSeparatorsOfTheInterfaceLanguage() {
        assertEquals("1.234.567", pt.formatInt(1_234_567));
        assertEquals("1,234,567", en.formatInt(1_234_567));
        assertEquals("1.234,50", pt.formatDecimal(1234.5, 2));
        assertEquals("1,234.50", en.formatDecimal(1234.5, 2));
        assertEquals("1,50 GB", pt.formatBytes(3L * 1024 * 1024 * 1024 / 2));
        assertEquals("1.50 GB", en.formatBytes(3L * 1024 * 1024 * 1024 / 2));
        assertEquals("2,5 MB", pt.formatBytes(5L * 1024 * 1024 / 2));
        assertEquals("1.536,00 GB", pt.formatBytes(1536L * 1024 * 1024 * 1024));
        assertEquals("1,536.00 GB", en.formatBytes(1536L * 1024 * 1024 * 1024));
    }

    @Test
    void brazilianPricesLookTheSameInBothLanguages() {
        assertEquals("R$" + NBSP + "199,99", DealsQuery.brl(new BigDecimal("199.99")));
        assertEquals("R$" + NBSP + "1.299,90", DealsQuery.brl(new BigDecimal("1299.9")));
        assertEquals("R$" + NBSP + "0,00", DealsQuery.brl(BigDecimal.ZERO));
        assertEquals("R$" + NBSP + "12.345.678,00", DealsQuery.brl(new BigDecimal("12345678")));
        assertEquals("R$" + NBSP + "0,01", DealsQuery.brl(new BigDecimal("0.005")), "half-up");
        // Range filter labels go through the same formatter (no hand-written "R$ 25").
        assertEquals("Até R$" + NBSP + "25,00", pt.t("deals.range.up_to_25", DealsQuery.PriceRange.UP_TO_25.labelArguments()));
        assertEquals("De R$" + NBSP + "25,00 a R$" + NBSP + "50,00", pt.t("deals.range.from_25_to_50", DealsQuery.PriceRange.FROM_25_TO_50.labelArguments()));
        assertEquals("R$" + NBSP + "25,00 to R$" + NBSP + "50,00", en.t("deals.range.from_25_to_50", DealsQuery.PriceRange.FROM_25_TO_50.labelArguments()));
        assertEquals("Over R$" + NBSP + "200,00", en.t("deals.range.over_200", DealsQuery.PriceRange.OVER_200.labelArguments()));
        assertEquals(0, DealsQuery.PriceRange.FREE.labelArguments().length);
    }

    @Test
    void formattingDoesNotDependOnTheJvmDefaultLocale() {
        Locale before = Locale.getDefault(), display = Locale.getDefault(Locale.Category.DISPLAY), format = Locale.getDefault(Locale.Category.FORMAT);
        try {
            for (Locale l : List.of(Locale.ROOT, Locale.US, Locale.GERMANY, Locale.forLanguageTag("ar-EG"))) {
                Locale.setDefault(l);
                assertEquals("08 dez 2026", pt.formatDate(LocalDate.of(2026, 12, 8)), l.toString());
                assertEquals("sáb", pt.formatWeekdayShort(LocalDate.of(2026, 12, 12)), l.toString());
                assertEquals("1.234,50", pt.formatDecimal(1234.5, 2), l.toString());
                assertEquals("1,234.50", en.formatDecimal(1234.5, 2), l.toString());
                assertEquals("R$" + NBSP + "1.299,90", DealsQuery.brl(new BigDecimal("1299.90")), l.toString());
            }
        } finally {
            Locale.setDefault(before);
            Locale.setDefault(Locale.Category.DISPLAY, display);
            Locale.setDefault(Locale.Category.FORMAT, format);
        }
    }

    @Test
    void systemLanguageFollowsTheWindowsDisplayLanguage() {
        Locale before = Locale.getDefault(), display = Locale.getDefault(Locale.Category.DISPLAY), format = Locale.getDefault(Locale.Category.FORMAT);
        try {
            // English Windows with Brazilian regional settings: English interface.
            Locale.setDefault(Locale.Category.DISPLAY, Locale.US);
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("pt-BR"));
            assertEquals("en", new LocalizationService(LanguagePreference.SYSTEM).locale().getLanguage());
            // Portuguese Windows (any region): Portuguese interface.
            Locale.setDefault(Locale.Category.DISPLAY, Locale.forLanguageTag("pt-PT"));
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            assertEquals("pt-BR", new LocalizationService(LanguagePreference.SYSTEM).locale().toLanguageTag());
            // Unsupported languages fall back to English.
            assertEquals("en-US", LanguagePreference.SYSTEM.resolveLocale(Locale.FRANCE).toLanguageTag());
            assertEquals("pt-BR", LanguagePreference.PT_BR.resolveLocale(Locale.US).toLanguageTag());
        } finally {
            Locale.setDefault(before);
            Locale.setDefault(Locale.Category.DISPLAY, display);
            Locale.setDefault(Locale.Category.FORMAT, format);
        }
    }

    @Test
    void switchingTheLanguageAtRuntimeChangesEveryFormatterBothWays() {
        LocalizationService i18n = new LocalizationService(LanguagePreference.PT_BR);
        LocalDate d = LocalDate.of(2026, 12, 8);
        assertEquals("08 dez 2026", i18n.formatDate(d));
        i18n.setPreference(LanguagePreference.EN_US);
        assertEquals("Dec 8, 2026", i18n.formatDate(d));
        assertEquals("Tue", i18n.formatWeekdayShort(d));
        assertEquals("1,234", i18n.formatInt(1234));
        i18n.setPreference(LanguagePreference.PT_BR);
        assertEquals("ter", i18n.formatWeekdayShort(d));
        assertEquals("1.234", i18n.formatInt(1234));
    }

    // ---- bundles and packaging ------------------------------------------------------------------

    private static byte[] bundleBytes(String name) throws Exception {
        try (InputStream in = LocalizationFormattingTest.class.getResourceAsStream("/i18n/" + name + ".properties")) {
            return Objects.requireNonNull(in, name).readAllBytes();
        }
    }

    @Test
    void bundlesAreStrictUtf8WithoutMojibake() throws Exception {
        for (String name : List.of("messages", "messages_pt_BR", "messages_en_US")) {
            byte[] bytes = bundleBytes(name);
            String text;
            try {
                text = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes)).toString();
            } catch (CharacterCodingException e) {
                fail(name + " is not valid UTF-8");
                return;
            }
            assertFalse(bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB, name + ": no byte-order mark");
            for (String broken : List.of("Ã", "Â", "â€", "�")) assertFalse(text.contains(broken), name + " contains mojibake: " + broken);
        }
        String pt = new String(bundleBytes("messages_pt_BR"), StandardCharsets.UTF_8);
        for (String word : List.of("Configurações", "não", "sáb", "Indisponíveis")) assertTrue(pt.contains(word), "accents intact: " + word);
    }

    @Test
    void thePortableRuntimeKeepsPortugueseLocaleData() throws Exception {
        Path script = Path.of("build-windows.ps1");
        assertTrue(Files.isRegularFile(script), "run from the project folder");
        String text = Files.readString(script, StandardCharsets.UTF_8);
        assertTrue(text.contains("jdk.localedata"), "jlink must include jdk.localedata");
        assertTrue(text.contains("--include-locales=en,pt"), "and keep the en and pt locales");
    }
}
