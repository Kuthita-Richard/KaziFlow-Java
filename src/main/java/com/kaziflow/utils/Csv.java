package com.kaziflow.utils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * The one CSV writer: UTF-8 with a byte-order mark (Excel cannot detect UTF-8 without it, and the PC's default charset corrupts
 * "—" and accented names on Windows), quoting, locale-safe numbers, and CSV-injection defence on text cells. Report exports
 * ({@code ReportExportService}) and every analytics table export go through here.
 */
public final class Csv {
    private Csv() {}

    /** Opens a CSV for writing as UTF-8 with a byte-order mark. */
    public static PrintWriter open(File file) throws IOException {
        PrintWriter pw = new PrintWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8));
        pw.print('\uFEFF');
        return pw;
    }

    /**
     * Escapes a text value for CSV. A text cell that starts like a formula would be EXECUTED by Excel when the file is opened (CSV
     * injection: a customer named "=HYPERLINK(...)"), so those get an apostrophe prefix. A leading + or - is left alone when it is
     * followed by a digit, space or dot, so phone numbers (+254 7…) and negative numbers keep their value.
     */
    public static String cell(String value) {
        if (value == null) return "";
        String v = value;
        if (!v.isEmpty()) {
            char c0 = v.charAt(0), c1 = v.length() > 1 ? v.charAt(1) : ' ';
            boolean formula = c0 == '=' || c0 == '@' || c0 == '\t' || c0 == '\r'
                    || ((c0 == '+' || c0 == '-') && !(Character.isDigit(c1) || c1 == ' ' || c1 == '.'));
            if (formula) v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) return "\"" + v.replace("\"", "\"\"") + "\"";
        return v;
    }

    /** A cell from any value: null is empty, decimals are written with two places and a dot (never the PC's locale), integers as they are. */
    public static String cell(Object value) {
        if (value == null) return "";
        if (value instanceof Double || value instanceof Float) return String.format(Locale.ROOT, "%.2f", ((Number) value).doubleValue());
        if (value instanceof Number) return value.toString();
        return cell(value.toString());
    }

    /** Writes a header row and data rows. */
    public static void write(File file, List<String> header, List<? extends List<?>> rows) throws IOException {
        try (PrintWriter pw = open(file)) {
            pw.println(String.join(",", header.stream().map(Csv::cell).toList()));
            for (List<?> r : rows) pw.println(String.join(",", r.stream().map(x -> cell((Object) x)).toList()));
        }
    }
}
