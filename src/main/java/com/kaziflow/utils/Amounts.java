package com.kaziflow.utils;

import java.util.regex.Pattern;

/**
 * Amounts — reads a number a person typed. One place, so every screen agrees what "10,000" means.
 *
 * <p>Kenya writes KES 10,000 with a comma between thousands and a dot for cents, so a comma is NOT a decimal point
 * unless that is the only sensible reading ("2,5", "12,50"). Anything that could be read two ways is refused (null) rather
 * than guessed: a wrong guess here silently turns KES 10,000 into KES 10.
 * <ul>
 *   <li>accepted: {@code 10000}, {@code 10,000}, {@code 10,000.50}, {@code 1,234,567}, {@code 10 000}, {@code KES 10,000},
 *       {@code Ksh10,000}, {@code 2,5} (= 2.5), {@code 12,50} (= 12.5), {@code 1.234,56} (= 1234.56), a leading minus;</li>
 *   <li>refused (null): empty, text, {@code 1,2345}, {@code 1,00,000}, {@code 1.2.3}, {@code .5}, {@code 5.}, exponents, NaN/Infinity,
 *       non-ASCII digits.</li>
 * </ul>
 */
public final class Amounts {
    private Amounts() {}

    private static final Pattern PLAIN = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern THOUSANDS_COMMA = Pattern.compile("-?\\d{1,3}(,\\d{3})+");
    private static final Pattern DECIMAL_COMMA = Pattern.compile("-?\\d+,\\d{1,2}");

    /** @return the number, or null when the text is empty, not a number, or ambiguous. */
    public static Double parse(String text) {
        if (text == null) return null;
        String t = text.trim().replaceAll("(?i)^(-?)\\s*(kes|ksh|ksh\\.|kshs)\\s*", "$1").replaceAll("(?i)\\s*(kes|ksh|kshs)$", "");
        t = t.replaceAll("[\\s\\u00A0']", "");
        int comma = t.lastIndexOf(','), dot = t.lastIndexOf('.');
        String n;
        if (comma >= 0 && dot >= 0) {
            // both present: the LAST one is the decimal point, the other groups thousands in threes
            char grp = dot > comma ? ',' : '.';
            int at = Math.max(comma, dot);
            String whole = t.substring(0, at), frac = t.substring(at + 1);
            String groupPattern = "-?\\d{1,3}(" + Pattern.quote(String.valueOf(grp)) + "\\d{3})+";
            if (!whole.matches(groupPattern)) return null;   // the fraction is checked with the rest below
            n = whole.replace(String.valueOf(grp), "") + "." + frac;
        } else if (comma >= 0) {
            if (THOUSANDS_COMMA.matcher(t).matches()) n = t.replace(",", "");
            else if (DECIMAL_COMMA.matcher(t).matches()) n = t.replace(',', '.');
            else return null;
        } else n = t;
        if (!PLAIN.matcher(n).matches()) return null;
        double d = Double.parseDouble(n);      // cannot throw: n matched PLAIN
        return Double.isFinite(d) ? d : null;  // 400 digits overflow to Infinity
    }
}
