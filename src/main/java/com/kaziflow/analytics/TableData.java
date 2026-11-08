package com.kaziflow.analytics;

import com.kaziflow.utils.Csv;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Rows behind a number or a table on an analytics page: what the drill-down shows and what "Export CSV" writes. */
public record TableData(String title, List<String> columns, List<Fmt> formats, List<List<Object>> rows, boolean truncated) {

    /** How a column is shown on screen (the CSV always carries the raw value). */
    public enum Fmt { TEXT, MONEY, QTY, PERCENT, DATE }

    public TableData {
        if (columns.size() != formats.size()) throw new IllegalArgumentException("one format per column");
        for (List<Object> r : rows) if (r.size() != columns.size()) throw new IllegalArgumentException("row width differs from the column count");
    }

    public int size() { return rows.size(); }

    public void exportCsv(File file) throws IOException { Csv.write(file, columns, rows); }

    /** e.g. {@code sales_2026-11-04.csv}. */
    public String defaultFileName(LocalDate today) {
        String slug = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        return (slug.isEmpty() ? "report" : slug) + "_" + today.format(DateTimeFormatter.ISO_LOCAL_DATE) + ".csv";
    }
}
