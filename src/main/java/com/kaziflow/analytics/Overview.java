package com.kaziflow.analytics;

import com.kaziflow.analytics.SalesAnalytics.Granularity;
import com.kaziflow.analytics.SalesAnalytics.Point;
import com.kaziflow.analytics.SalesAnalytics.ProductRow;
import com.kaziflow.analytics.SalesAnalytics.TenderRow;
import com.kaziflow.utils.DateRange;
import com.kaziflow.utils.KESFormatter;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Everything the Overview page shows for a period (and the period it is compared with), loaded in one go. */
public record Overview(DateRange range, SalesSummary current, DateRange compareRange, SalesSummary previous, Positions positions,
                       Granularity granularity, List<Point> series, List<Point> previousSeries, List<ProductRow> topProducts,
                       List<TenderRow> paymentMix, List<Alert> alerts, List<Alert> notices) {

    public enum CompareMode {
        NONE("No comparison"), PREVIOUS_PERIOD("Previous period"), SAME_PERIOD_LAST_YEAR("Same period last year");
        public final String label;
        CompareMode(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    public record Alert(String text, Drill drill) {}

    /** The range this one is compared with, or null (no comparison chosen, or "all time" has nothing before it). */
    public static DateRange compareRangeFor(DateRange range, CompareMode mode) {
        if (mode == null || mode == CompareMode.NONE || range.isAll() || range.from() == null || range.to() == null) return null;
        return mode == CompareMode.PREVIOUS_PERIOD ? range.previousPeriod() : range.sameLastYear();
    }

    public static Overview load(Connection c, DateRange range, CompareMode mode, LocalDate today) throws SQLException {
        DateRange cmp = compareRangeFor(range, mode);
        SalesSummary cur = SalesAnalytics.summary(c, range);
        SalesSummary prev = cmp == null ? null : SalesAnalytics.summary(c, cmp);
        DateRange resolved = SalesAnalytics.resolve(c, range, today);
        Granularity g = SalesAnalytics.autoGranularity(resolved);
        List<Point> series = SalesAnalytics.netSalesSeries(c, resolved, g);
        List<Point> prevSeries = cmp == null ? null : SalesAnalytics.netSalesSeries(c, cmp, g);
        Positions pos = Positions.now(c);
        return new Overview(range, cur, cmp, prev, pos, g, series, prevSeries, SalesAnalytics.topProducts(c, range, 5, true),
                SalesAnalytics.paymentMix(c, range), alerts(c, pos, today), notices(c, range));
    }

    /** The value of a headline metric for the chosen period (or as of today for positions); null where undefined. */
    public Double value(Metric m) { return m.snapshot ? positions.value(m) : current.value(m); }

    public Double previousValue(Metric m) { return m.snapshot || previous == null ? null : previous.value(m); }

    /** Change against the comparison period; null when there is no comparison or either side is undefined. */
    public Delta delta(Metric m) {
        Double now = value(m), before = previousValue(m);
        if (now == null || before == null) return null;
        return m.unit == Metric.Unit.PERCENT ? Delta.points(now, before) : Delta.of(now, before);
    }

    /** The drill-down for a headline metric. */
    public Drill drill(Metric m) {
        return switch (m) {
            case NET_SALES, ORDERS, AVG_BASKET, CASH_COLLECTED -> Drills.sales(range);
            case GROSS_PROFIT, MARGIN, UNITS -> Drills.lines(range);
            case DISCOUNTS -> Drills.discounts(range);
            case REFUND_RATE -> Drills.returns(range);
            case RECEIVABLES -> Drills.receivables();
            case PAYABLES -> Drills.payables();
            case STOCK_VALUE -> Drills.stock();
            case LOW_STOCK -> Drills.lowStock();
        };
    }

    /** Warnings about the DATA behind the numbers (not about the business): shown with the figures they affect. */
    private static List<Alert> notices(Connection c, DateRange range) throws SQLException {
        List<Alert> out = new ArrayList<>();
        SalesAnalytics.DataQuality q = SalesAnalytics.dataQuality(c, range);
        if (q.linesWithoutCost() > 0)
            out.add(new Alert(q.linesWithoutCost() + " of " + q.lines() + " sold items in this period have no cost price recorded, so gross profit and margin are overstated. Set a cost price on those products.", Drills.linesWithoutCost(range)));
        if (q.salesWithoutLines() > 0)
            out.add(new Alert(q.salesWithoutLines() + (q.salesWithoutLines() == 1 ? " sale has" : " sales have") + " no item lines, so " + (q.salesWithoutLines() == 1 ? "it counts" : "they count")
                + " in net sales but not in units, products or profit.", Drills.salesWithoutLines(range)));
        return out;
    }

    private static List<Alert> alerts(Connection c, Positions pos, LocalDate today) throws SQLException {
        List<Alert> out = new ArrayList<>();
        if (pos.lowStock() > 0)
            out.add(new Alert(pos.lowStock() + (pos.lowStock() == 1 ? " product is" : " products are") + " at or below the minimum stock level", Drills.lowStock()));
        double[] pay = overdue(c, "SELECT COUNT(*), COALESCE(SUM(balance),0) FROM purchases WHERE payment_status != 'paid' AND balance > 0 AND due_date IS NOT NULL AND due_date < ?", today);
        if (pay[0] > 0) out.add(new Alert((int) pay[0] + (pay[0] == 1 ? " supplier payment is" : " supplier payments are") + " overdue: " + KESFormatter.formatShort(pay[1]), Drills.payables(today)));
        double[] rec = overdue(c, "SELECT COUNT(*), COALESCE(SUM(amount - paid),0) FROM deni_entries WHERE voided_at IS NULL AND status IN ('unpaid','partial') AND due_date IS NOT NULL AND due_date < ?", today);
        double[] sales = com.kaziflow.services.Receivables.creditSalesOwed(c);
        rec[0] += sales[1];
        rec[1] += sales[2];
        if (rec[0] > 0) out.add(new Alert((int) rec[0] + (rec[0] == 1 ? " credit balance is" : " credit balances are") + " overdue: " + KESFormatter.formatShort(rec[1]), Drills.receivables(today)));
        return out;
    }

    private static double[] overdue(Connection c, String sql, LocalDate today) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, today.toString());
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? new double[]{rs.getInt(1), rs.getDouble(2)} : new double[]{0, 0}; }
        } catch (SQLException e) { if (String.valueOf(e.getMessage()).contains("no such table")) return new double[]{0, 0}; throw e; }
    }
}
