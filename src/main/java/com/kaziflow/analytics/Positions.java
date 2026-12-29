package com.kaziflow.analytics;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** What the business holds right now (not a period figure): stock, what customers owe, what is owed to suppliers. */
public record Positions(double stockValueCost, double stockValueRetail, int lowStock, int activeProducts, double receivables, double payables) {

    public static Positions now(Connection c) throws SQLException {
        double cost = 0, retail = 0; int low = 0, active = 0;
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT COALESCE(SUM(stock_quantity * cost_price),0), COALESCE(SUM(stock_quantity * selling_price),0), "
              + "COALESCE(SUM(CASE WHEN stock_quantity <= min_stock_level THEN 1 ELSE 0 END),0), COUNT(*) FROM products WHERE status = 'active'")) {
            if (rs.next()) { cost = rs.getDouble(1); retail = rs.getDouble(2); low = rs.getInt(3); active = rs.getInt(4); }
        }
        return new Positions(cost, retail, low, active,
            scalar(c, "SELECT COALESCE(SUM(amount - paid),0) FROM deni_entries WHERE voided_at IS NULL AND status IN ('unpaid','partial')") + com.kaziflow.services.Receivables.creditSalesOwed(c)[0],
            scalar(c, "SELECT COALESCE(SUM(balance),0) FROM purchases WHERE payment_status != 'paid'"));
    }

    public Double value(Metric m) {
        return switch (m) {
            case STOCK_VALUE -> stockValueCost;
            case LOW_STOCK -> (double) lowStock;
            case RECEIVABLES -> receivables;
            case PAYABLES -> payables;
            default -> throw new IllegalArgumentException(m + " is a period figure");
        };
    }

    /** A table that may not exist yet on this database (the Deni module creates its own) counts as nothing owed. */
    static double scalar(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) { return rs.next() ? rs.getDouble(1) : 0; }
        catch (SQLException e) { if (String.valueOf(e.getMessage()).contains("no such table")) return 0; throw e; }
    }
}
