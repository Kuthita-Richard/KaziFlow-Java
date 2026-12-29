package com.kaziflow.analytics;

import com.kaziflow.analytics.TableData.Fmt;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.utils.DateRange;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** The rows behind each number: one {@link Drill} per question. Each opens its own connection, so a drill can outlive the page that made it. */
public final class Drills {
    private Drills() {}

    private interface Binder { void bind(PreparedStatement ps) throws SQLException; }

    private static final String DISCOUNT_EX_VAT = "ROUND(COALESCE(s.discount_amount,0) / (1.0 + CASE WHEN s.subtotal > 0 THEN s.vat_amount / s.subtotal ELSE 0 END), 2)";

    public static Drill sales(DateRange r) {
        return new Drill("Sales", limit -> run("Sales", List.of("Sale", "Date", "Customer", "Paid with", "Before VAT", "Discount (no VAT)", "VAT", "Delivery", "Total", "Cashier"),
            List.of(Fmt.TEXT, Fmt.DATE, Fmt.TEXT, Fmt.TEXT, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.TEXT),
            "SELECT s.sale_number, strftime('%Y-%m-%d %H:%M', s.created_at,'localtime'), COALESCE(s.customer_name,''), COALESCE(pm.label, s.payment_method), s.subtotal, " + DISCOUNT_EX_VAT
          + ", s.vat_amount, COALESCE(s.delivery_charge,0), s.total_amount, COALESCE(u.name,'') FROM sales s LEFT JOIN users u ON u.id = s.served_by "
          + "LEFT JOIN payment_methods pm ON pm.code = s.payment_method WHERE s.status = 'completed'" + r.whereClauseUtc("s.created_at") + " ORDER BY s.created_at DESC, s.id DESC",
            ps -> r.bind(ps, 1), limit));
    }

    public static Drill lines(DateRange r) {
        return new Drill("Sold items", limit -> run("Sold items", List.of("Sale", "Date", "Product", "Quantity", "Unit price", "Line total", "Unit cost", "Cost", "Profit"),
            List.of(Fmt.TEXT, Fmt.DATE, Fmt.TEXT, Fmt.QTY, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY),
            "SELECT s.sale_number, strftime('%Y-%m-%d %H:%M', s.created_at,'localtime'), si.product_name, si.quantity, si.unit_price, si.line_total, si.cost_price, "
          + "si.quantity * si.cost_price, si.line_total - si.quantity * si.cost_price FROM sale_items si JOIN sales s ON s.id = si.sale_id "
          + "WHERE s.status = 'completed'" + r.whereClauseUtc("s.created_at") + " ORDER BY s.created_at DESC, s.id DESC, si.id",
            ps -> r.bind(ps, 1), limit));
    }

    /** The sold items that have no cost price, which is what makes gross profit look better than it is. */
    public static Drill linesWithoutCost(DateRange r) {
        return new Drill("Sold items without a cost price", limit -> run("Sold items without a cost price", List.of("Sale", "Date", "Product", "Quantity", "Unit price", "Line total"),
            List.of(Fmt.TEXT, Fmt.DATE, Fmt.TEXT, Fmt.QTY, Fmt.MONEY, Fmt.MONEY),
            "SELECT s.sale_number, strftime('%Y-%m-%d %H:%M', s.created_at,'localtime'), si.product_name, si.quantity, si.unit_price, si.line_total FROM sale_items si JOIN sales s ON s.id = si.sale_id "
          + "WHERE s.status = 'completed' AND (si.cost_price IS NULL OR si.cost_price <= 0)" + r.whereClauseUtc("s.created_at") + " ORDER BY s.created_at DESC, s.id DESC, si.id",
            ps -> r.bind(ps, 1), limit));
    }

    /** Completed sales that have no item lines (they add to net sales but to nothing that is computed from lines). */
    public static Drill salesWithoutLines(DateRange r) {
        return new Drill("Sales without item lines", limit -> run("Sales without item lines", List.of("Sale", "Date", "Customer", "Before VAT", "Total", "Cashier"),
            List.of(Fmt.TEXT, Fmt.DATE, Fmt.TEXT, Fmt.MONEY, Fmt.MONEY, Fmt.TEXT),
            "SELECT s.sale_number, strftime('%Y-%m-%d %H:%M', s.created_at,'localtime'), COALESCE(s.customer_name,''), s.subtotal, s.total_amount, COALESCE(u.name,'') FROM sales s LEFT JOIN users u ON u.id = s.served_by "
          + "WHERE s.status = 'completed' AND NOT EXISTS (SELECT 1 FROM sale_items si WHERE si.sale_id = s.id)" + r.whereClauseUtc("s.created_at") + " ORDER BY s.created_at DESC, s.id DESC",
            ps -> r.bind(ps, 1), limit));
    }

    public static Drill returns(DateRange r) {
        return new Drill("Refunds", limit -> run("Refunds", List.of("Return", "Date", "Sale", "Product", "Quantity", "Refund", "Reason", "Processed by"),
            List.of(Fmt.TEXT, Fmt.DATE, Fmt.TEXT, Fmt.TEXT, Fmt.QTY, Fmt.MONEY, Fmt.TEXT, Fmt.TEXT),
            "SELECT r.return_number, strftime('%Y-%m-%d %H:%M', r.created_at,'localtime'), r.sale_number, r.product_name, r.quantity, r.refund_amount, COALESCE(r.reason,''), COALESCE(u.name,'') "
          + "FROM sale_returns r LEFT JOIN users u ON u.id = r.processed_by WHERE 1=1" + r.whereClauseUtc("r.created_at") + " ORDER BY r.created_at DESC, r.id DESC",
            ps -> r.bind(ps, 1), limit));
    }

    public static Drill discounts(DateRange r) {
        return new Drill("Discounts given", limit -> run("Discounts given", List.of("Sale", "Date", "Customer", "Discount (no VAT)", "Sale total", "Cashier"),
            List.of(Fmt.TEXT, Fmt.DATE, Fmt.TEXT, Fmt.MONEY, Fmt.MONEY, Fmt.TEXT),
            "SELECT s.sale_number, strftime('%Y-%m-%d %H:%M', s.created_at,'localtime'), COALESCE(s.customer_name,''), " + DISCOUNT_EX_VAT + ", s.total_amount, COALESCE(u.name,'') "
          + "FROM sales s LEFT JOIN users u ON u.id = s.served_by WHERE s.status = 'completed' AND COALESCE(s.discount_amount,0) > 0" + r.whereClauseUtc("s.created_at")
          + " ORDER BY s.created_at DESC, s.id DESC", ps -> r.bind(ps, 1), limit));
    }

    public static Drill lowStock() {
        return new Drill("Low-stock products", limit -> run("Low-stock products", List.of("SKU", "Product", "In stock", "Minimum", "Unit"),
            List.of(Fmt.TEXT, Fmt.TEXT, Fmt.QTY, Fmt.QTY, Fmt.TEXT),
            "SELECT p.sku, p.name, p.stock_quantity, p.min_stock_level, COALESCE(p.unit,'') FROM products p WHERE p.status = 'active' AND p.stock_quantity <= p.min_stock_level "
          + "ORDER BY p.stock_quantity - p.min_stock_level, p.name", null, limit));
    }

    public static Drill stock() {
        return new Drill("Stock value", limit -> run("Stock value", List.of("SKU", "Product", "In stock", "Unit cost", "Value at cost", "Selling price", "Value at selling price"),
            List.of(Fmt.TEXT, Fmt.TEXT, Fmt.QTY, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY),
            "SELECT p.sku, p.name, p.stock_quantity, p.cost_price, p.stock_quantity * p.cost_price, p.selling_price, p.stock_quantity * p.selling_price FROM products p "
          + "WHERE p.status = 'active' ORDER BY p.stock_quantity * p.cost_price DESC, p.name", null, limit));
    }

    public static Drill payables() { return payables(null); }

    /** Purchase orders still owing; with {@code overdueBefore}, only those past their due date. */
    public static Drill payables(LocalDate overdueBefore) {
        String title = overdueBefore == null ? "Payables due" : "Overdue supplier payments";
        return new Drill(title, limit -> run(title, List.of("Order", "Supplier", "Due date", "Total", "Paid", "Balance", "Status"),
            List.of(Fmt.TEXT, Fmt.TEXT, Fmt.DATE, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.TEXT),
            "SELECT p.purchase_number, COALESCE(sp.name,''), COALESCE(p.due_date,''), p.total_amount, p.amount_paid, p.balance, p.payment_status FROM purchases p "
          + "LEFT JOIN suppliers sp ON sp.id = p.supplier_id WHERE p.payment_status != 'paid'"
          + (overdueBefore == null ? "" : " AND p.balance > 0 AND p.due_date IS NOT NULL AND p.due_date < ?") + " ORDER BY p.due_date IS NULL, p.due_date, p.id",
            overdueBefore == null ? null : ps -> ps.setString(1, overdueBefore.toString()), limit));
    }

    public static Drill receivables() { return receivables(null); }

    public static Drill receivables(LocalDate overdueBefore) {
        String title = overdueBefore == null ? "Receivables outstanding" : "Overdue credit balances";
        return new Drill(title, limit -> run(title, List.of("Customer", "Phone", "For", "Amount", "Paid", "Balance", "Due date", "Status"),
            List.of(Fmt.TEXT, Fmt.TEXT, Fmt.TEXT, Fmt.MONEY, Fmt.MONEY, Fmt.MONEY, Fmt.DATE, Fmt.TEXT),
            "SELECT * FROM (SELECT d.name AS who, COALESCE(d.phone,'') AS phone, COALESCE(d.description,'') AS what, d.amount AS amount, d.paid AS paid, "
          + "d.amount - d.paid AS balance, COALESCE(d.due_date,'') AS due, d.status AS state FROM deni_entries d "
          + "WHERE d.voided_at IS NULL AND d.status IN ('unpaid','partial') UNION ALL "
          // credit sales: what has been paid is the posted receipt allocations
          + "SELECT COALESCE(cu.name,'Unknown customer'), COALESCE(cu.phone,''), s.sale_number, s.total_amount, p.paid, s.total_amount - p.paid, s.due_date, "
          + "CASE WHEN p.paid > 0 THEN 'partial' ELSE 'unpaid' END FROM sales s LEFT JOIN customers cu ON cu.id = s.customer_id "
          + "JOIN (SELECT x.id AS sid, COALESCE(x.amount_paid,0) + (SELECT COALESCE(SUM(a.amount),0) FROM receipt_allocations a JOIN customer_receipts r ON r.id=a.receipt_id "
          + "WHERE a.target_type='sale' AND a.target_id=x.id AND r.status='posted') AS paid FROM sales x WHERE x.due_date IS NOT NULL) p ON p.sid = s.id "
          + "WHERE s.status='completed' AND s.total_amount - p.paid > 0.005)"
          + (overdueBefore == null ? "" : " WHERE due <> '' AND due < ?")
          + " ORDER BY balance DESC, who",
            overdueBefore == null ? null : ps -> ps.setString(1, overdueBefore.toString()), limit));
    }

    private static TableData run(String title, List<String> cols, List<Fmt> fmts, String sql, Binder binder, int limit) throws SQLException {
        String q = sql + (limit > 0 ? " LIMIT " + (limit + 1) : "");
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(q)) {
            if (binder != null) binder.bind(ps);
            List<List<Object>> rows = new ArrayList<>(); boolean truncated = false;
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (limit > 0 && rows.size() == limit) { truncated = true; break; }
                    List<Object> row = new ArrayList<>(cols.size());
                    for (int i = 1; i <= cols.size(); i++) row.add(rs.getObject(i));
                    rows.add(row);
                }
            } catch (SQLException e) {
                if (String.valueOf(e.getMessage()).contains("no such table")) return new TableData(title, cols, fmts, List.of(), false);   // e.g. the credit book was never used
                throw e;
            }
            return new TableData(title, cols, fmts, rows, truncated);
        }
    }
}
