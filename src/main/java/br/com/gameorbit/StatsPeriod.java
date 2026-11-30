package br.com.gameorbit;

import java.time.LocalDate;

/** Period selector of the Statistics page, in local calendar days. Persisted as {@link #code}. */
enum StatsPeriod {
    TODAY("today", 1),
    LAST_3_DAYS("3d", 3),
    LAST_7_DAYS("7d", 7),
    LAST_14_DAYS("14d", 14),
    THIS_MONTH("month", 0),
    ALL_TIME("all", 0);

    static final String SETTING = "stats.period";

    final String code;
    private final int days;

    StatsPeriod(String code, int days) {
        this.code = code;
        this.days = days;
    }

    String labelKey() {
        return "stats.period." + code;
    }

    /** Unknown or missing values fall back to the full history (the behaviour before the selector existed). */
    static StatsPeriod fromCode(String code) {
        for (StatsPeriod p : values()) if (p.code.equals(code)) return p;
        return ALL_TIME;
    }

    /** First local day included ("today and the N-1 days before", first of the month), or null for all time. */
    LocalDate firstDay(LocalDate today) {
        return switch (this) {
            case THIS_MONTH -> today.withDayOfMonth(1);
            case ALL_TIME -> null;
            default -> today.minusDays(days - 1L);
        };
    }
}
