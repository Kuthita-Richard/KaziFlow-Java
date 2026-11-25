package com.kaziflow.dao;

import com.kaziflow.database.DatabaseManager;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * StockTakeDAO — physical inventory count workflow (Phase 10E).
 *
 * Flow: startNewCount() snapshots every product's current system quantity into
 * a new stock_takes/stock_take_items pair (status='draft'). The counter fills in
 * counted_qty per item (saveCount()). completeStockTake() then applies the
 * variance to each product's live stock via ProductDAO.updateStock() and logs
 * an 'adjustment' stock_movements row per changed product, then marks the
 * stock take 'completed' so it can't be double-applied.
 *
 * Uses ensureTables() rather than being wired into DatabaseManager directly —
 * same lazy-creation pattern already used by DeniDAO, QuotationDAO, etc.
 */
public class StockTakeDAO {

    private Connection conn() throws SQLException {
        return DatabaseManager.getInstance().getConnection();
    }

    public void ensureTables() {
        try (Connection c = conn(); Statement s = c.createStatement()) {
            s.execute("""
                CREATE TABLE IF NOT EXISTS stock_takes (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    reference TEXT NOT NULL UNIQUE,
                    status TEXT NOT NULL DEFAULT 'draft' CHECK(status IN ('draft','completed')),
                    notes TEXT,
                    created_by INTEGER REFERENCES users(id),
                    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
                    completed_at DATETIME
                )
            """);
            s.execute("""
                CREATE TABLE IF NOT EXISTS stock_take_items (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    stock_take_id INTEGER NOT NULL REFERENCES stock_takes(id) ON DELETE CASCADE,
                    product_id INTEGER NOT NULL REFERENCES products(id),
                    product_name TEXT NOT NULL,
                    system_qty REAL NOT NULL,
                    counted_qty REAL,
                    unit_cost REAL NOT NULL DEFAULT 0
                )
            """);
        } catch (SQLException e) { e.printStackTrace(); }
    }

    /**
     * The money value of applying this count: for every counted item whose count differs from the system quantity,
     * |counted − system| × the cost recorded when the count started. Losses and gains both count (both need a second pair of eyes).
     */
    public double adjustmentValue(int stockTakeId) {
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(SUM(ABS(counted_qty - system_qty) * unit_cost), 0) FROM stock_take_items WHERE stock_take_id=? AND counted_qty IS NOT NULL")) {
            ps.setInt(1, stockTakeId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getDouble(1) : 0; }
        } catch (SQLException e) { e.printStackTrace(); return 0; }
    }

    /** Whether this count may be applied now. */
    public com.kaziflow.services.Approvals.Gate countGate(int stockTakeId) {
        return com.kaziflow.services.Approvals.check(com.kaziflow.services.Approvals.Subject.STOCK_COUNT, stockTakeId, adjustmentValue(stockTakeId));
    }

    private static void exec(Connection c, String sql) throws SQLException { try (Statement st = c.createStatement()) { st.execute(sql); } }

    /** Starts a new draft count, snapshotting every product's current stock level. */
    public int startNewCount(String notes) {
        try (Connection c = conn()) {
            c.setAutoCommit(false);
            String reference = "ST-" + System.currentTimeMillis();
            int stockTakeId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO stock_takes (reference, status, notes, created_by) VALUES (?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, reference);
                ps.setString(2, "draft");
                ps.setString(3, notes);
                int userId = 1;
                try { userId = SessionManager.getInstance().getCurrentUser().getId(); } catch (Exception ignored) {}
                ps.setInt(4, userId);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                stockTakeId = keys.getInt(1);
            }

            try (PreparedStatement itemPs = c.prepareStatement("""
                    INSERT INTO stock_take_items (stock_take_id, product_id, product_name, system_qty, unit_cost)
                    SELECT ?, id, name, stock_quantity, cost_price FROM products WHERE status != 'inactive'
                """)) {
                itemPs.setInt(1, stockTakeId);
                itemPs.executeUpdate();
            }
            c.commit();
            return stockTakeId;
        } catch (SQLException e) { e.printStackTrace(); return -1; }
    }

    public List<Object[]> getItems(int stockTakeId) {
        List<Object[]> list = new ArrayList<>();
        String sql = "SELECT id, product_id, product_name, system_qty, counted_qty, unit_cost FROM stock_take_items WHERE stock_take_id=? ORDER BY product_name";
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, stockTakeId);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                list.add(new Object[]{
                    rs.getInt("id"), rs.getInt("product_id"), rs.getString("product_name"),
                    rs.getDouble("system_qty"),
                    rs.getObject("counted_qty") != null ? rs.getDouble("counted_qty") : null,
                    rs.getDouble("unit_cost")
                });
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return list;
    }

    /** Saves the counted quantity for a single item — called as the user fills in each row, so nothing is lost mid-count. */
    public boolean saveCountedQty(int itemId, double countedQty) {
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(
                "UPDATE stock_take_items SET counted_qty=? WHERE id=?")) {
            ps.setDouble(1, countedQty);
            ps.setInt(2, itemId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) { e.printStackTrace(); return false; }
    }

    /**
     * Applies every counted variance to live product stock, logs one 'adjustment'
     * stock_movements row per changed product, then marks the stock take completed.
     * Items left uncounted (counted_qty IS NULL) are skipped — no adjustment made.
     * Returns the number of products actually adjusted; -1 if the adjustment needs an approval it does not have, -2 if the count
     * does not exist or was already applied, -3 if it could not be saved (nothing was changed).
     */
    public int completeStockTake(int stockTakeId) {
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement("SELECT status FROM stock_takes WHERE id=?")) {
            ps.setInt(1, stockTakeId);
            try (ResultSet rs = ps.executeQuery()) { if (!rs.next() || !"draft".equals(rs.getString(1))) return -2; }   // missing, or already applied
        } catch (SQLException e) { e.printStackTrace(); return -2; }
        if (!countGate(stockTakeId).cleared()) return -1;   // the adjustment is big enough to need an approval it does not have
        int adjustedCount = 0;
        try (Connection c = conn()) {
            // BEGIN IMMEDIATE: take the write lock up front. A deferred transaction that reads first and writes later fails at once
            // (SQLITE_BUSY_SNAPSHOT, busy_timeout does not help) if ANY other connection commits in between — in practice the
            // asynchronous audit-log writer. Waiting for the lock here uses busy_timeout instead.
            exec(c, "BEGIN IMMEDIATE");
            try {
                // Everything on THIS connection (stock change, movement, status): a second connection writing the product
                // while this one held an open read made SQLite refuse the movement/status write (SQLITE_BUSY_SNAPSHOT),
                // leaving stock changed with no movement logged and the count still a draft.
                List<Object[]> rows = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT product_id, product_name, system_qty, counted_qty FROM stock_take_items WHERE stock_take_id=? AND counted_qty IS NOT NULL")) {
                    ps.setInt(1, stockTakeId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) rows.add(new Object[]{rs.getInt("product_id"), rs.getString("product_name"), rs.getDouble("system_qty"), rs.getDouble("counted_qty")});
                    }
                }
                for (Object[] r : rows) {
                    int productId = (Integer) r[0]; double systemQty = (Double) r[2], countedQty = (Double) r[3];
                    double variance = countedQty - systemQty;
                    if (variance == 0) continue; // no discrepancy — nothing to adjust or log
                    try (PreparedStatement up = c.prepareStatement("UPDATE products SET stock_quantity=?, updated_at=CURRENT_TIMESTAMP WHERE id=?")) {
                        up.setDouble(1, countedQty); up.setInt(2, productId); up.executeUpdate();
                    }
                    try (PreparedStatement movePs = c.prepareStatement(
                            "INSERT INTO stock_movements (product_id, movement_type, quantity, reference, notes) VALUES (?,?,?,?,?)")) {
                        movePs.setInt(1, productId);
                        movePs.setString(2, "adjustment");
                        movePs.setDouble(3, variance);
                        movePs.setString(4, "Stock take #" + stockTakeId);
                        movePs.setString(5, r[1] + ": system " + systemQty + " → counted " + countedQty);
                        movePs.executeUpdate();
                    }
                    adjustedCount++;
                }
                try (PreparedStatement completePs = c.prepareStatement(
                        "UPDATE stock_takes SET status='completed', completed_at=CURRENT_TIMESTAMP WHERE id=? AND status='draft'")) {
                    completePs.setInt(1, stockTakeId);
                    if (completePs.executeUpdate() == 0) { exec(c, "ROLLBACK"); return -2; }
                }
                exec(c, "COMMIT");
            } catch (SQLException e) { try { exec(c, "ROLLBACK"); } catch (SQLException ignored) { } throw e; }
        } catch (SQLException e) { e.printStackTrace(); return -3; }
        return adjustedCount;
    }

    public List<String[]> findAll() {
        List<String[]> list = new ArrayList<>();
        String sql = """
            SELECT st.id, st.reference, st.status, st.created_at, st.completed_at,
                   (SELECT COUNT(*) FROM stock_take_items WHERE stock_take_id = st.id) as item_count
            FROM stock_takes st ORDER BY st.created_at DESC
        """;
        try (Connection c = conn(); Statement s = c.createStatement()) {
            ResultSet rs = s.executeQuery(sql);
            while (rs.next()) {
                list.add(new String[]{
                    String.valueOf(rs.getInt("id")), rs.getString("reference"), rs.getString("status"),
                    com.kaziflow.utils.DbTime.display(rs.getString("created_at")), com.kaziflow.utils.DbTime.display(rs.getString("completed_at")), String.valueOf(rs.getInt("item_count"))
                });
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return list;
    }
}
