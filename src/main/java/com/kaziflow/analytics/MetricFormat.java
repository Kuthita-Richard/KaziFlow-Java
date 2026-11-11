package com.kaziflow.analytics;

import com.kaziflow.utils.KESFormatter;

import java.util.Locale;

/** How analytics numbers read on screen. Null is "—", never a zero that pretends to be a result. */
public final class MetricFormat {
    private MetricFormat() {}

    public static String value(Metric.Unit unit, Double v) {
        if (v == null) return "—";
        return switch (unit) {
            case MONEY -> KESFormatter.formatShort(v);
            case COUNT -> String.format(Locale.ROOT, "%,d", Math.round(v));
            case QTY -> qty(v);
            case PERCENT -> String.format(Locale.ROOT, "%.1f%%", v);
        };
    }

    /** A table cell. The CSV carries the raw value; this is only for the screen. */
    public static String cell(TableData.Fmt fmt, Object v) {
        if (v == null) return "";
        if (v instanceof Number n) {
            return switch (fmt) {
                case MONEY -> KESFormatter.format(n.doubleValue());
                case QTY -> qty(n.doubleValue());
                case PERCENT -> String.format(Locale.ROOT, "%.1f%%", n.doubleValue());
                default -> v.toString();
            };
        }
        return v.toString();
    }

    /** Whole quantities without decimals, fractions with one place: 12, 2.5. */
    public static String qty(double v) {
        return Math.abs(v - Math.rint(v)) < 1e-9 ? String.format(Locale.ROOT, "%,d", Math.round(v)) : String.format(Locale.ROOT, "%,.1f", v);
    }
}
