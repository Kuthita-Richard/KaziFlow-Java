package com.kaziflow.utils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Time zones, in one place. SQLite's {@code CURRENT_TIMESTAMP} (the default of every {@code created_at}) is UTC; the people using
 * the application are not (Kenya is UTC+3). The rule: **storage stays UTC** (it never changes when a PC's zone does, and old rows
 * stay valid), and everything a person SEES or FILTERS BY is converted to the computer's own zone at the moment it is read:
 * <ul>
 *   <li>showing a stored timestamp: {@link #fromUtc} / {@link #display};</li>
 *   <li>"today", "this month", a period's first and last day: compare {@link #localDate(String) date(col,'localtime')} with
 *       {@link #TODAY} — never a plain date-of-column against the UTC clock, which rolls over at 03:00 Nairobi time and files a
 *       01:00 sale under yesterday;</li>
 *   <li>columns that already hold a LOCAL value ({@code expense_date}, {@code due_date}, {@code audit_log.created_at}, {@code last_login},
 *       anything the user typed) are NOT converted again — only the "now" side of the comparison uses {@code 'localtime'}.</li>
 * </ul>
 * (Before this existed a sale made at 12:05 in Nairobi was shown, on receipts and in the sales history, as 09:05.)
 */
public final class DbTime {
    private DbTime() {}

    /** SQL for today's date on this computer. */
    public static final String TODAY = "date('now','localtime')";

    /** SQL for the local date of a UTC timestamp column. */
    public static String localDate(String column) { return "date(" + column + ",'localtime')"; }

    /** SQL for the local {@code yyyy-MM} of a UTC timestamp column. */
    public static String localMonth(String column) { return "strftime('%Y-%m'," + column + ",'localtime')"; }

    /** A stored UTC timestamp ({@code 2026-11-11 09:05:33} or ISO) as a local date-time; null for null/blank/unparseable. */
    public static LocalDateTime fromUtc(String stored) { return fromUtc(stored, ZoneId.systemDefault()); }

    public static LocalDateTime fromUtc(String stored, ZoneId zone) {
        if (stored == null || stored.isBlank()) return null;
        try {
            return LocalDateTime.parse(stored.trim().replace(' ', 'T')).atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime();
        } catch (RuntimeException e) { return null; }
    }

    /**
     * A stored UTC timestamp as the text a table or export shows: the same {@code yyyy-MM-dd HH:mm:ss} shape as before, in local time.
     * Anything that is not a full timestamp (a date-only value, text, null) is returned unchanged.
     */
    public static String display(String stored) {
        LocalDateTime t = fromUtc(stored);
        return t == null ? stored : t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    /** A local date-time as the UTC text the database stores ({@code yyyy-MM-dd HH:mm:ss}). */
    public static String toUtcText(LocalDateTime local) { return toUtcText(local, ZoneId.systemDefault()); }

    public static String toUtcText(LocalDateTime local, ZoneId zone) {
        return local.atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    /** The first instant of a local date, as stored UTC text (for "from this local midnight" comparisons on raw timestamps). */
    public static String startOfDayUtc(LocalDate day) { return toUtcText(day.atStartOfDay()); }
}
