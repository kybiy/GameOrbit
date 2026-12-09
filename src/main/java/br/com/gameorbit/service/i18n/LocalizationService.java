package br.com.gameorbit.service.i18n;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;

/**
 * Manages active locale, UTF-8 {@link ResourceBundle} lookup, and regional formatting
 * for dates, times, numbers, durations, and storage sizes.
 */
public final class LocalizationService {
    private static final String BUNDLE_BASE = "i18n.messages";
    private static final ResourceBundle.Control UTF8_NO_FALLBACK = new ResourceBundle.Control() {
        @Override
        public Locale getFallbackLocale(String baseName, Locale locale) {
            return null;
        }

        @Override
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                                        ClassLoader loader, boolean reload)
                throws IllegalAccessException, InstantiationException, IOException {
            String bundleName = toBundleName(baseName, locale);
            String resourceName = toResourceName(bundleName, "properties");
            URL url = loader.getResource(resourceName);
            if (url == null) return null;
            URLConnection conn = url.openConnection();
            if (reload) conn.setUseCaches(false);
            try (InputStream stream = conn.getInputStream();
                 InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return new PropertyResourceBundle(reader);
            }
        }
    };

    private final ObjectProperty<Locale> locale = new SimpleObjectProperty<>();
    private LanguagePreference preference;
    private volatile ResourceBundle bundle;

    public LocalizationService(LanguagePreference initialPreference) {
        this(initialPreference, systemLanguage());
    }

    public LocalizationService(LanguagePreference initialPreference, Locale systemDefault) {
        setPreference(initialPreference == null ? LanguagePreference.SYSTEM : initialPreference, systemDefault);
    }

    public synchronized void setPreference(LanguagePreference pref) {
        setPreference(pref, systemLanguage());
    }

    public synchronized void setPreference(LanguagePreference pref, Locale systemDefault) {
        this.preference = pref == null ? LanguagePreference.SYSTEM : pref;
        Locale resolved = this.preference.resolveLocale(systemDefault);
        this.bundle = ResourceBundle.getBundle(BUNDLE_BASE, resolved, UTF8_NO_FALLBACK);
        this.locale.set(resolved);
    }

    public synchronized LanguagePreference preference() {
        return preference;
    }

    public Locale locale() {
        return locale.get();
    }

    public ReadOnlyObjectProperty<Locale> localeProperty() {
        return locale;
    }

    /** Translates a message key using the active locale bundle. Returns {@code [key]} if missing. */
    public String t(String key) {
        if (key == null || key.isBlank()) return "";
        try {
            return bundle.getString(key);
        } catch (MissingResourceException e) {
            return "[" + key + "]";
        }
    }

    /** Translates and formats a message key with {@link String#format(Locale, String, Object...)}. */
    public String t(String key, Object... args) {
        String pattern = t(key);
        if (args == null || args.length == 0) return pattern;
        if (pattern.startsWith("[") && pattern.endsWith("]")) return pattern;
        return String.format(locale(), pattern, args);
    }

    /**
     * Count-dependent text: uses {@code key.one} when {@code count} is 1 and {@code key.other} otherwise
     * (the rule of both pt-BR and en-US: "1 dia", "0 dias", "2 dias"), then formats it with {@code args}.
     * The count itself is passed in {@code args} wherever the text shows it.
     */
    public String plural(String key, long count, Object... args) {
        return t(key + (count == 1 ? ".one" : ".other"), args);
    }

    /**
     * Text to show the user for a failure: the translated message of the first
     * {@link br.com.gameorbit.UserMessageException} in the cause chain, otherwise the exception's
     * own message (technical, e.g. from the JDK), otherwise its class name.
     */
    public String describe(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof br.com.gameorbit.UserMessageException u) return t(u.key(), u.args());
            if (t.getCause() == t) break;
        }
        if (error == null) return "";
        String m = error.getMessage();
        return m == null || m.isBlank() ? error.getClass().getSimpleName() : m;
    }

    public boolean hasKey(String key) {
        return key != null && bundle.containsKey(key);
    }

    public String platformName(String canonical) {
        if ("Xbox".equals(canonical)) return t("platform.xbox");
        if ("Local".equals(canonical)) return t("platform.local");
        if ("Outros".equals(canonical)) return t("platform.other");
        return canonical;
    }

    /**
     * The Windows display language (what menus are shown in), not the regional format: an English
     * Windows with Brazilian date and number settings keeps an English interface.
     */
    static Locale systemLanguage() {
        return Locale.getDefault(Locale.Category.DISPLAY);
    }

    // Dates and numbers are built from this app's own bundles and separators, never from the Java
    // runtime's locale data: a trimmed runtime without it would otherwise fall back to English month and
    // weekday names and to "1,234.5" in Portuguese.

    private boolean portuguese() {
        return locale().getLanguage().equals("pt");
    }

    public String formatDate(Instant instant) {
        if (instant == null) return "—";
        return formatDate(instant.atZone(ZoneId.systemDefault()).toLocalDate());
    }

    /** "08 dez 2026" / "Dec 8, 2026". */
    public String formatDate(LocalDate d) {
        if (d == null) return "—";
        String month = t("date.month.short." + d.getMonthValue());
        return portuguese()
                ? String.format(Locale.ROOT, "%02d %s %d", d.getDayOfMonth(), month, d.getYear())
                : String.format(Locale.ROOT, "%s %d, %d", month, d.getDayOfMonth(), d.getYear());
    }

    public String formatTime(Instant instant) {
        if (instant == null) return "—";
        return formatTime(instant.atZone(ZoneId.systemDefault()).toLocalDateTime());
    }

    /** "21:05" / "9:05 PM". */
    private String formatTime(LocalDateTime t) {
        if (portuguese()) return String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
        int h = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        return String.format(Locale.ROOT, "%d:%02d %s", h, t.getMinute(), t.getHour() < 12 ? "AM" : "PM");
    }

    public String formatTimeWithSeconds(Instant instant) {
        if (instant == null) return "—";
        return DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(ZoneId.systemDefault()).format(instant);
    }

    public String formatDateTime(Instant instant) {
        if (instant == null) return "—";
        return formatDateTime(instant.atZone(ZoneId.systemDefault()).toLocalDateTime());
    }

    /** A wall-clock date and time as published (no time zone), e.g. a giveaway's end. */
    public String formatDateTime(LocalDateTime t) {
        if (t == null) return "—";
        return formatDate(t.toLocalDate()) + ", " + formatTime(t);
    }

    public String formatWeekdayShort(LocalDate day) {
        return t("date.weekday.short." + day.getDayOfWeek().getValue());
    }

    public String formatMonthShort(LocalDate month) {
        return t("date.month.short." + month.getMonthValue());
    }

    /** Grouping and decimal separators of the interface language: "1.234,5" / "1,234.5". */
    private DecimalFormatSymbols symbols() {
        return separators(portuguese());
    }

    static DecimalFormatSymbols separators(boolean portuguese) {
        DecimalFormatSymbols s = DecimalFormatSymbols.getInstance(Locale.ROOT);
        s.setDecimalSeparator(portuguese ? ',' : '.');
        s.setGroupingSeparator(portuguese ? '.' : ',');
        s.setMonetaryDecimalSeparator(portuguese ? ',' : '.');
        s.setMonetaryGroupingSeparator(portuguese ? '.' : ',');
        return s;
    }

    public String formatInt(long value) {
        return new DecimalFormat("#,##0", symbols()).format(value);
    }

    public String formatDecimal(double value, int fractionDigits) {
        String pattern = fractionDigits > 0 ? "#,##0." + "0".repeat(fractionDigits) : "#,##0";
        return new DecimalFormat(pattern, symbols()).format(value);
    }

    /**
     * Brazilian reais as Brazilians write them, whatever the interface language (the prices are
     * Brazilian): "R$ 1.299,90" with a non-breaking space, two decimals, half-up.
     */
    public static String formatBrl(java.math.BigDecimal amount) {
        DecimalFormat f = new DecimalFormat("#,##0.00", separators(true));
        f.setRoundingMode(java.math.RoundingMode.HALF_UP);
        return "R$ " + f.format(amount);
    }

    public String formatDurationShort(long seconds) {
        long safe = Math.max(0, seconds);
        if (safe < 60) return safe + t("unit.second.short");
        if (safe < 3600) return (safe / 60) + " " + t("unit.minute.short");
        long hours = safe / 3600;
        long mins = (safe % 3600) / 60;
        return String.format(locale(), "%d%s %02d%s", hours, t("unit.hour.short"), mins, t("unit.minute.short"));
    }

    public String formatDurationClock(long seconds) {
        long safe = Math.max(0, seconds);
        return String.format(locale(), "%d%s %02d%s %02d%s",
                safe / 3600, t("unit.hour.short"),
                (safe % 3600) / 60, t("unit.minute.short"),
                safe % 60, t("unit.second.short"));
    }

    public String formatBytes(long bytes) {
        if (bytes < 0) return t("common.unavailable");
        if (bytes < 1024) return formatInt(bytes) + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return formatDecimal(kb, 1) + " KB";
        double mb = kb / 1024.0;
        if (mb < 1024.0) return formatDecimal(mb, 1) + " MB";
        double gb = mb / 1024.0;
        return formatDecimal(gb, 2) + " GB";
    }
}
