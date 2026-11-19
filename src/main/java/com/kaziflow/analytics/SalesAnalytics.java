package com.kaziflow.analytics;

import com.kaziflow.services.PaymentMethods;
import com.kaziflow.utils.DateRange;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The aggregation engine behind the analytics pages: every figure is computed here, from the sales, their lines and the returns,
 * for any {@link DateRange}, with the definitions in {@link Metric}. Pure queries on a connection — no UI, no hidden state.
 *
 * <p>Only COMPLETED sales count. Returns count in the period they were RECORDED (not the period of the original sale). Prices are
 * VAT-exclusive on the till, so {@code subtotal} is already before VAT; the loyalty discount is taken off the VAT-inclusive total,
 * so it is converted to its VAT-free value with the sale's own VAT ratio.
 */
public final class SalesAnalytics {
    private SalesAnalytics() {}

    public enum Granularity { DAY, WEEK, MONTH }

    public record Point(LocalDate start, String label, double value) {}
    public record ProductRow(int productId, String name, double qty, double revenue, double cost, double profit, Double marginPct) {}
    public record TenderRow(String code, String label, int orders, double total, double sharePct) {}

    // ── period summary ──

    public static SalesSummary summary(Connection c, DateRange r) throws SQLException {
        int orders = 0; double gross = 0, disc = 0, vat = 0, deliv = 0, total = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*), COALESCE(SUM(subtotal),0), "
              + "COALESCE(SUM(discount_amount / (1.0 + CASE WHEN subtotal > 0 THEN vat_amount / subtotal ELSE 0 END)),0), "
              + "COALESCE(SUM(vat_amount),0), COALESCE(SUM(delivery_charge),0), COALESCE(SUM(total_amount),0) "
              + "FROM sales WHERE status = 'completed'" + r.whereClauseUtc("created_at"))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { orders = rs.getInt(1); gross = rs.getDouble(2); disc = rs.getDouble(3); vat = rs.getDouble(4); deliv = rs.getDouble(5); total = rs.getDouble(6); } }
        }
        double units = 0, cogs = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(SUM(si.quantity),0), COALESCE(SUM(si.quantity * si.cost_price),0) "
              + "FROM sale_items si JOIN sales s ON s.id = si.sale_id WHERE s.status = 'completed'" + r.whereClauseUtc("s.created_at"))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { units = rs.getDouble(1); cogs = rs.getDouble(2); } }
        }
        double cash = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(SUM(s.total_amount),0) FROM sales s JOIN payment_methods pm ON pm.code = s.payment_method "
              + "WHERE s.status = 'completed' AND pm.kind = 'cash'" + r.whereClauseUtc("s.created_at"))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) cash = rs.getDouble(1); }
        }
        double ret = 0, retUnits = 0, retCost = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(SUM(r.refund_amount),0), COALESCE(SUM(r.quantity),0), "
              + "COALESCE(SUM(r.quantity * COALESCE((SELECT SUM(si.cost_price * si.quantity) / NULLIF(SUM(si.quantity),0) "
              + "FROM sale_items si WHERE si.sale_id = r.sale_id AND si.product_id = r.product_id),0)),0) "
              + "FROM sale_returns r WHERE 1=1" + r.whereClauseUtc("r.created_at"))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { ret = rs.getDouble(1); retUnits = rs.getDouble(2); retCost = rs.getDouble(3); } }
        }
        return new SalesSummary(orders, gross, disc, ret, vat, deliv, total, cash, cogs, retCost, units, retUnits);
    }

    // ── data quality ──

    /** Sold items counted, and how many cannot support a profit figure: no cost price recorded, or a sale with no item lines at all. */
    public record DataQuality(int lines, int linesWithoutCost, int salesWithoutLines) {
        public boolean clean() { return linesWithoutCost == 0 && salesWithoutLines == 0; }
    }

    public static DataQuality dataQuality(Connection c, DateRange r) throws SQLException {
        int lines = 0, noCost = 0, noLines = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*), COALESCE(SUM(CASE WHEN si.cost_price IS NULL OR si.cost_price <= 0 THEN 1 ELSE 0 END),0) "
              + "FROM sale_items si JOIN sales s ON s.id = si.sale_id WHERE s.status = 'completed'" + r.whereClauseUtc("s.created_at"))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { lines = rs.getInt(1); noCost = rs.getInt(2); } }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM sales s WHERE s.status = 'completed' AND NOT EXISTS (SELECT 1 FROM sale_items si WHERE si.sale_id = s.id)" + r.whereClauseUtc("s.created_at"))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) noLines = rs.getInt(1); }
        }
        return new DataQuality(lines, noCost, noLines);
    }

    // ── time series ──

    /** Fills the open ends of a range: from = the first completed sale (or the end date), to = today. */
    public static DateRange resolve(Connection c, DateRange r, LocalDate today) throws SQLException {
        if (r.from() != null && r.to() != null) return r;
        LocalDate to = r.to() != null ? r.to() : today;
        LocalDate from = r.from();
        if (from == null) {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT MIN(date(created_at,'localtime')) FROM sales WHERE status = 'completed'")) {
                String s = rs.next() ? rs.getString(1) : null;
                from = s == null ? to : LocalDate.parse(s);
            }
        }
        if (from.isAfter(to)) from = to;
        return new DateRange(from, to);
    }

    public static Granularity autoGranularity(DateRange resolved) {
        long days = ChronoUnit.DAYS.between(resolved.from(), resolved.to()) + 1;
        return days <= 62 ? Granularity.DAY : days <= 370 ? Granularity.WEEK : Granularity.MONTH;
    }

    /** Net sales per bucket across a fully resolved range, zero-filled so a quiet day is a point at zero, not a gap. */
    public static List<Point> netSalesSeries(Connection c, DateRange resolved, Granularity g) throws SQLException {
        Map<LocalDate, Double> sales = grouped(c, resolved, g,
            "SELECT %s, COALESCE(SUM(subtotal - COALESCE(discount_amount,0) / (1.0 + CASE WHEN subtotal > 0 THEN vat_amount / subtotal ELSE 0 END)),0) "
          + "FROM sales WHERE status = 'completed'%s GROUP BY 1", "created_at");
        Map<LocalDate, Double> returns = grouped(c, resolved, g, "SELECT %s, COALESCE(SUM(refund_amount),0) FROM sale_returns WHERE 1=1%s GROUP BY 1", "created_at");
        List<Point> out = new ArrayList<>();
        for (LocalDate d = bucketStart(resolved.from(), g); !d.isAfter(resolved.to()); d = next(d, g))
            out.add(new Point(d, label(d, g), sales.getOrDefault(d, 0.0) - returns.getOrDefault(d, 0.0)));
        return out;
    }

    private static Map<LocalDate, Double> grouped(Connection c, DateRange r, Granularity g, String sqlTemplate, String col) throws SQLException {
        String key = switch (g) {
            case DAY -> "date(" + col + ",'localtime')";
            case WEEK -> "date(" + col + ",'localtime', 'weekday 0', '-6 days')";            // the Monday of that week (local)
            case MONTH -> "strftime('%Y-%m-01', " + col + ",'localtime')";
        };
        Map<LocalDate, Double> m = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(String.format(sqlTemplate, key, r.whereClauseUtc(col)))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) m.put(LocalDate.parse(rs.getString(1)), rs.getDouble(2)); }
        }
        return m;
    }

    static LocalDate bucketStart(LocalDate d, Granularity g) {
        return switch (g) { case DAY -> d; case WEEK -> d.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)); case MONTH -> d.withDayOfMonth(1); };
    }

    static LocalDate next(LocalDate d, Granularity g) {
        return switch (g) { case DAY -> d.plusDays(1); case WEEK -> d.plusWeeks(1); case MONTH -> d.plusMonths(1); };
    }

    static String label(LocalDate d, Granularity g) {
        return g == Granularity.MONTH
            ? d.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + String.format("%02d", d.getYear() % 100)
            : d.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH));
    }

    // ── rankings and mixes ──

    /** Products by revenue (best first, or worst first). Revenue is the line totals before any loyalty discount, which is not allocated to products. */
    public static List<ProductRow> topProducts(Connection c, DateRange r, int limit, boolean best) throws SQLException {
        List<ProductRow> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT si.product_id, MAX(si.product_name), SUM(si.quantity), SUM(si.line_total), SUM(si.quantity * si.cost_price) "
              + "FROM sale_items si JOIN sales s ON s.id = si.sale_id WHERE s.status = 'completed'" + r.whereClauseUtc("s.created_at")
              + " GROUP BY si.product_id ORDER BY SUM(si.line_total) " + (best ? "DESC" : "ASC") + ", MAX(si.product_name) LIMIT " + Math.max(1, limit))) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    double rev = rs.getDouble(4), cost = rs.getDouble(5);
                    out.add(new ProductRow(rs.getInt(1), rs.getString(2), rs.getDouble(3), rev, cost, rev - cost, rev > 0 ? (rev - cost) / rev * 100.0 : null));
                }
            }
        }
        return out;
    }

    /** How customers paid: orders and money (VAT included) per payment method, with each method's share of the money. */
    public static List<TenderRow> paymentMix(Connection c, DateRange r) throws SQLException {
        List<Object[]> raw = new ArrayList<>(); double grand = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT payment_method, COUNT(*), COALESCE(SUM(total_amount),0) FROM sales WHERE status = 'completed'" + r.whereClauseUtc("created_at")
              + " GROUP BY payment_method ORDER BY SUM(total_amount) DESC, payment_method")) {
            r.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) { raw.add(new Object[]{rs.getString(1), rs.getInt(2), rs.getDouble(3)}); grand += rs.getDouble(3); } }
        }
        List<TenderRow> out = new ArrayList<>();
        for (Object[] o : raw) {
            String code = (String) o[0] == null ? "cash" : (String) o[0];
            out.add(new TenderRow(code, PaymentMethods.label(code), (Integer) o[1], (Double) o[2], grand > 0 ? (Double) o[2] / grand * 100.0 : 0));
        }
        return out;
    }
}
