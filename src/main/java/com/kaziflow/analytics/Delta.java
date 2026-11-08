package com.kaziflow.analytics;

import java.util.Locale;

/**
 * Change against the comparison period. Never invents a percentage: when the comparison period had nothing there is no % to show,
 * and the text says so ("new") instead of dividing by zero.
 */
public record Delta(boolean available, double change, Double percent, Kind kind) {
    public enum Kind { PERCENT, POINTS }
    public enum Tone { GOOD, BAD, NEUTRAL }

    /** Relative change of an amount or count. */
    public static Delta of(double current, double previous) {
        double change = current - previous;
        if (Math.abs(previous) < 1e-9) return new Delta(Math.abs(current) >= 1e-9, change, null, Kind.PERCENT);
        return new Delta(true, change, change / Math.abs(previous) * 100.0, Kind.PERCENT);
    }

    /** Change of a percentage metric, in percentage points. */
    public static Delta points(double current, double previous) { return new Delta(true, current - previous, null, Kind.POINTS); }

    public boolean isZero() { return Math.abs(change) < (kind == Kind.POINTS ? 0.05 : 0.5) && (percent == null || Math.abs(percent) < 0.5); }

    public String text() {
        if (kind == Kind.POINTS) return isZero() ? "no change" : String.format(Locale.ROOT, "%+.1f pts", change);
        if (percent == null) return available ? "new" : "no change";
        return isZero() ? "no change" : String.format(Locale.ROOT, "%+.0f%%", percent);
    }

    public Tone tone(boolean higherIsBetter) {
        if (!available || isZero()) return Tone.NEUTRAL;
        return (change > 0) == higherIsBetter ? Tone.GOOD : Tone.BAD;
    }
}
