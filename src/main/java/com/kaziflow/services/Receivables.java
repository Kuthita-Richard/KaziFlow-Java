package com.kaziflow.services;

import com.kaziflow.database.DatabaseManager;
import com.kaziflow.utils.BusinessInfo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * What customers owe, from two sources: credit sales (a sale with a due date) and Deni entries. A balance is always worked
 * out from the records, never stored. Money is added in cents. Design: docs/design/design-credit-sales-and-credit-notes.md.
 */
public final class Receivables {
    private Receivables() {}

    public static final String RECEIVE = "receive_customer_payments", REVERSE = "reverse_customer_receipts";

    /** One thing owed. target is "sale" or "deni". */
    public record Doc(String target, int id, String number, Integer customerId, String customer, LocalDate date, LocalDate due,
                      long total, long balance) {
        /** One customer, whether recorded by id or only by name (older Deni entries). */
        public String customerKey() { return Receivables.key(customerId, customer); }
    }
    public record Row(String customerKey, Integer customerId, String customer, long[] buckets, long total) {}
    public record Ageing(List<String> labels, List<Row> rows, long[] totals, long total) {}
    public record Allocation(String target, int id, long amount) {}
    public record Received(String receiptNumber, long unallocated, String error) {
        public boolean ok() { return error == null; }
    }
    public record Receipt(int id, String number, String customer, long amount, long allocated, String method, String reference,
                          LocalDate receivedOn, boolean reversed, String reversalReason) {}

    public static long cents(double v) { return BigDecimal.valueOf(v).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact(); }
    private static double money(long cents) { return BigDecimal.valueOf(cents, 2).doubleValue(); }
    public static String key(Integer id, String name) { return id != null ? "c:" + id : "n:" + name.trim().toLowerCase(Locale.ROOT); }

    public static void ensureTables() {
        ensureSchema();
        try {
            SpecialPermissions.register(SELL, "Sell on credit", "Let a customer take goods now and pay later.");
            SpecialPermissions.register(OVERRIDE, "Exceed credit limits", "Set customers' credit limits and sell past them.");
            SpecialPermissions.register(RECEIVE, "Receive customer payments", "Record money a customer pays against what they owe.");
            SpecialPermissions.register(REVERSE, "Reverse customer receipts", "Cancel a recorded payment, with a reason.");
        } catch (SQLException e) {
            System.err.println("[Receivables] permissions not registered: " + e.getMessage());
        }
    }

    /** Tables and columns only; safe to call while the database is first being opened. */
    public static void ensureSchema() {
        new com.kaziflow.dao.DeniDAO().ensureTables();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement s = c.createStatement()) {
            addColumn(c, "sales", "due_date", "TEXT");
            addColumn(c, "customers", "credit_limit", "REAL");
            addColumn(c, "customers", "terms_days", "INTEGER");
            s.execute("CREATE TABLE IF NOT EXISTS customer_receipts (id INTEGER PRIMARY KEY AUTOINCREMENT, receipt_number TEXT NOT NULL UNIQUE, "
                    + "customer_id INTEGER, customer_name TEXT NOT NULL, amount REAL NOT NULL CHECK(amount > 0), payment_method TEXT NOT NULL, "
                    + "reference TEXT, received_on TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'posted' CHECK(status IN ('posted','reversed')), "
                    + "reversal_reason TEXT, reversed_by INTEGER, reversed_at TIMESTAMP, received_by INTEGER, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            s.execute("CREATE TABLE IF NOT EXISTS receipt_allocations (id INTEGER PRIMARY KEY AUTOINCREMENT, receipt_id INTEGER NOT NULL, "
                    + "target_type TEXT NOT NULL CHECK(target_type IN ('sale','deni')), target_id INTEGER NOT NULL, amount REAL NOT NULL CHECK(amount > 0), "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        } catch (SQLException e) {
            System.err.println("[Receivables] setup failed: " + e.getMessage());
        }
    }

    private static void addColumn(Connection c, String table, String column, String type) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (r.next()) if (column.equalsIgnoreCase(r.getString("name"))) return;
        }
        try (Statement s = c.createStatement()) { s.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type); }
    }

    public static int termsDays() { return intSetting("credit_terms_days", 30); }

    private static int intSetting(String key, int fallback) {
        try { return Math.max(0, Integer.parseInt(BusinessInfo.get(key, String.valueOf(fallback)).trim())); }
        catch (NumberFormatException e) { return fallback; }
    }

    public static String bucketText() {
        return Arrays.stream(bucketLimits()).mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(", "));
    }

    /** Saves the default payment terms and the ageing bands. Null on success. */
    public static String saveSettings(String terms, String buckets) {
        if (!PermissionService.getInstance().canPerform(REVERSE)) return "You do not have permission to change credit settings.";
        int days;
        int[] limits;
        try {
            days = Integer.parseInt(terms.trim());
            limits = Arrays.stream(buckets.split(",")).map(String::trim).mapToInt(Integer::parseInt).toArray();
        } catch (NumberFormatException e) {
            return "Use whole numbers, with commas between the bands (for example 30, 60, 90).";
        }
        if (days < 0 || days > 3650) return "Payment terms must be between 0 and 3650 days.";
        if (limits.length == 0) return "Give at least one band.";
        for (int i = 0; i < limits.length; i++)
            if (limits[i] <= (i == 0 ? 0 : limits[i - 1])) return "Each band must be higher than the one before.";
        try (Connection c = DatabaseManager.getInstance().getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
            for (String[] kv : new String[][]{{"credit_terms_days", String.valueOf(days)},
                    {"ageing_buckets", Arrays.stream(limits).mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(","))}}) {
                ps.setString(1, kv[0]);
                ps.setString(2, kv[1]);
                ps.executeUpdate();
            }
            return null;
        } catch (SQLException e) {
            return "Could not save: " + e.getMessage();
        }
    }

    public static String saveBlockOverdue(boolean block) {
        if (!PermissionService.getInstance().canPerform(REVERSE)) return "You do not have permission to change credit settings.";
        try (Connection c = DatabaseManager.getInstance().getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO settings(key,value) VALUES('credit_block_overdue',?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
            ps.setString(1, String.valueOf(block));
            ps.executeUpdate();
            return null;
        } catch (SQLException e) {
            return "Could not save: " + e.getMessage();
        }
    }

    /** Upper day limits of the overdue buckets, from the setting "ageing_buckets" (default 30,60,90). */
    static int[] bucketLimits() {
        try {
            int[] v = Arrays.stream(BusinessInfo.get("ageing_buckets", "30,60,90").split(",")).map(String::trim).mapToInt(Integer::parseInt).toArray();
            for (int i = 0; i < v.length; i++) if (v[i] <= (i == 0 ? 0 : v[i - 1])) throw new NumberFormatException();
            return v;
        } catch (NumberFormatException e) { return new int[]{30, 60, 90}; }
    }

    // ── what is owed ────────────────────────────────────────────────────────
    public static List<Doc> openDocuments(LocalDate asAt) {
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            return openDocuments(c, asAt);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read what customers owe: " + e.getMessage(), e);
        }
    }

    /** Oldest due date first. Only documents dated on or before asAt, less what had been paid by then. */
    static List<Doc> openDocuments(Connection c, LocalDate asAt) throws SQLException {
        List<Doc> out = new ArrayList<>();
        int terms = termsDays();
        String sales = "SELECT s.id, s.sale_number, s.customer_id, COALESCE(cu.name, 'Unknown customer') AS who, date(s.created_at,'localtime') AS d, "
                + "s.due_date, s.total_amount, COALESCE(s.amount_paid,0) AS deposit, "
                + "(SELECT COALESCE(SUM(a.amount),0) FROM receipt_allocations a JOIN customer_receipts r ON r.id=a.receipt_id "
                + " WHERE a.target_type='sale' AND a.target_id=s.id AND r.status='posted' AND r.received_on <= ?) AS paid "
                + "FROM sales s LEFT JOIN customers cu ON cu.id=s.customer_id "
                + "WHERE s.due_date IS NOT NULL AND s.status='completed' AND date(s.created_at,'localtime') <= ?";
        try (PreparedStatement ps = c.prepareStatement(sales)) {
            ps.setString(1, asAt.toString());
            ps.setString(2, asAt.toString());
            ResultSet r = ps.executeQuery();
            while (r.next()) {
                long total = cents(r.getDouble("total_amount"));
                long balance = total - cents(r.getDouble("deposit")) - cents(r.getDouble("paid"));
                Object customer = r.getObject("customer_id");
                if (balance > 0) out.add(new Doc("sale", r.getInt("id"), r.getString("sale_number"), customer == null ? null : ((Number) customer).intValue(),
                        r.getString("who"), LocalDate.parse(r.getString("d")), LocalDate.parse(r.getString("due_date")), total, balance));
            }
        }
        // deni_entries.paid is today's figure, so payments made after asAt are added back.
        String deni = "SELECT e.id, e.customer_id, e.name, e.amount, e.paid, date(e.created_at,'localtime') AS d, e.due_date, "
                + "(SELECT COALESCE(SUM(p.amount),0) FROM deni_payments p WHERE p.deni_id=e.id AND date(p.paid_at,'localtime') > ?) AS later "
                + "FROM deni_entries e WHERE e.voided_at IS NULL AND date(e.created_at,'localtime') <= ?";
        try (PreparedStatement ps = c.prepareStatement(deni)) {
            ps.setString(1, asAt.toString());
            ps.setString(2, asAt.toString());
            ResultSet r = ps.executeQuery();
            while (r.next()) {
                long total = cents(r.getDouble("amount"));
                long balance = total - cents(r.getDouble("paid")) + cents(r.getDouble("later"));
                LocalDate date = LocalDate.parse(r.getString("d"));
                String due = r.getString("due_date");
                LocalDate dueDate = due != null && due.matches("\\d{4}-\\d{2}-\\d{2}.*") ? LocalDate.parse(due.substring(0, 10)) : date.plusDays(terms);
                Object customer = r.getObject("customer_id");
                if (balance > 0) out.add(new Doc("deni", r.getInt("id"), "DENI-" + r.getInt("id"), customer == null ? null : ((Number) customer).intValue(),
                        r.getString("name"), date, dueDate, total, balance));
            }
        }
        out.sort(Comparator.comparing(Doc::due).thenComparing(Doc::date).thenComparing(Doc::target).thenComparingInt(Doc::id));
        return out;
    }

    /** Column 0 is "Current" (not yet due, or due on asAt); the rest are days past due. */
    public static Ageing ageing(LocalDate asAt) {
        int[] limits = bucketLimits();
        List<String> labels = new ArrayList<>(List.of("Current"));
        for (int i = 0; i < limits.length; i++) labels.add((i == 0 ? 1 : limits[i - 1] + 1) + " to " + limits[i] + " days");
        labels.add("Over " + limits[limits.length - 1] + " days");
        Map<String, List<Doc>> byCustomer = new LinkedHashMap<>();
        for (Doc d : openDocuments(asAt)) byCustomer.computeIfAbsent(d.customerKey(), k -> new ArrayList<>()).add(d);
        List<Row> rows = new ArrayList<>();
        long[] totals = new long[labels.size()];
        for (var e : byCustomer.entrySet()) {
            long[] b = new long[labels.size()];
            for (Doc d : e.getValue()) {
                long days = ChronoUnit.DAYS.between(d.due(), asAt);
                int i = 0;
                if (days > 0) { i = 1; while (i <= limits.length && days > limits[i - 1]) i++; }
                b[i] += d.balance();
                totals[i] += d.balance();
            }
            Doc first = e.getValue().get(0);
            rows.add(new Row(e.getKey(), first.customerId(), first.customer(), b, Arrays.stream(b).sum()));
        }
        rows.sort(Comparator.comparingLong(Row::total).reversed().thenComparing(Row::customer));
        return new Ageing(labels, rows, totals, Arrays.stream(totals).sum());
    }

    // ── selling on credit ───────────────────────────────────────────────────
    public static final String SELL = "sell_on_credit", OVERRIDE = "override_credit_limit";

    /** limit is null when none is set; 0 means no credit. */
    public record Position(long balance, long overdue, Long limit, int terms) {}

    /** A customer's debts: those recorded against their id, and Deni entries written only under their name. */
    static Position position(Connection c, int customerId) throws SQLException {
        String name;
        Long limit;
        int terms;
        try (PreparedStatement ps = c.prepareStatement("SELECT name, credit_limit, terms_days FROM customers WHERE id=?")) {
            ps.setInt(1, customerId);
            ResultSet r = ps.executeQuery();
            if (!r.next()) throw new SQLException("customer " + customerId + " not found");
            name = r.getString(1);
            double l = r.getDouble(2);
            limit = r.wasNull() ? null : cents(l);
            int t = r.getInt(3);
            terms = r.wasNull() ? termsDays() : t;
        }
        long balance = 0, overdue = 0;
        LocalDate today = LocalDate.now();
        for (Doc d : openDocuments(c, today)) {
            if (!d.customerKey().equals(key(customerId, name)) && !d.customerKey().equals(key(null, name))) continue;
            balance += d.balance();
            if (d.due().isBefore(today)) overdue += d.balance();
        }
        return new Position(balance, overdue, limit, terms);
    }

    public static Position position(int customerId) {
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            return position(c, customerId);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read the customer's balance: " + e.getMessage(), e);
        }
    }

    public static int termsFor(Connection c, int customerId) throws SQLException { return position(c, customerId).terms(); }

    public static boolean blocksOverdue() { return "true".equals(BusinessInfo.get("credit_block_overdue", "false")); }

    private static String kes(long cents) { return String.format(Locale.ROOT, "%,.2f", cents / 100.0); }

    /**
     * Null when a credit sale of this size may go ahead. Someone with the override permission may pass the limit and
     * overdue rules, never the need for a customer or the permission to sell on credit.
     */
    public static String creditRefusal(Connection c, Integer customerId, long total) throws SQLException {
        PermissionService may = PermissionService.getInstance();
        if (!may.canPerform(SELL)) return "You do not have permission to sell on credit.";
        if (customerId == null) return "Choose a customer for a credit sale.";
        Position p = position(c, customerId);
        if (may.canPerform(OVERRIDE)) return null;
        if (p.limit() != null && p.balance() + total > p.limit())
            return "Over the credit limit: owes " + kes(p.balance()) + ", this sale " + kes(total) + ", limit " + kes(p.limit()) + ".";
        if (blocksOverdue() && p.overdue() > 0) return "This customer has " + kes(p.overdue()) + " overdue.";
        return null;
    }

    public static String creditRefusal(Integer customerId, long total) {
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            return creditRefusal(c, customerId, total);
        } catch (SQLException e) {
            return "Could not check the customer's credit: " + e.getMessage();
        }
    }

    /** Blank limit = no limit; blank days = the default terms. Null on success. */
    public static String saveCustomerCredit(int customerId, String limit, String terms) {
        if (!PermissionService.getInstance().canPerform(OVERRIDE)) return "You do not have permission to set credit limits.";
        Double amount = null;
        Integer days = null;
        try {
            if (limit != null && !limit.isBlank()) amount = new BigDecimal(limit.replace(",", "").trim()).doubleValue();
            if (terms != null && !terms.isBlank()) days = Integer.parseInt(terms.trim());
        } catch (NumberFormatException e) {
            return "Enter figures only.";
        }
        if (amount != null && amount < 0 || days != null && (days < 0 || days > 3650)) return "The limit and days cannot be negative.";
        try (Connection c = DatabaseManager.getInstance().getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE customers SET credit_limit=?, terms_days=? WHERE id=?")) {
            ps.setObject(1, amount);
            ps.setObject(2, days);
            ps.setInt(3, customerId);
            return ps.executeUpdate() == 1 ? null : "That customer is not there.";
        } catch (SQLException e) {
            return "Could not save: " + e.getMessage();
        }
    }

    /** What is still owed on credit sales (not Deni) today, and how much of it is overdue with how many sales. */
    public static double[] creditSalesOwed(Connection c) throws SQLException {
        LocalDate today = LocalDate.now();
        double[] out = {0, 0, 0};   // owed, overdue count, overdue amount
        for (Doc d : openDocuments(c, today)) {
            if (!d.target().equals("sale")) continue;
            out[0] += money(d.balance());
            if (d.due().isBefore(today)) { out[1]++; out[2] += money(d.balance()); }
        }
        return out;
    }

    // ── money received ──────────────────────────────────────────────────────
    /** Oldest first; what is left over stays as the customer's credit. */
    public static List<Allocation> suggest(List<Doc> open, long amount) {
        List<Allocation> out = new ArrayList<>();
        for (Doc d : open) {
            if (amount <= 0) break;
            long take = Math.min(amount, d.balance());
            out.add(new Allocation(d.target(), d.id(), take));
            amount -= take;
        }
        return out;
    }

    private static Received refuse(String why) { return new Received(null, 0, why); }

    /**
     * Records a payment from one customer. A null allocation list means oldest first. Everything happens under one write
     * lock, so two tills cannot both pay off the same balance.
     */
    public static Received receive(String customerKey, long amount, String method, String reference, LocalDate on, List<Allocation> chosen) {
        if (!PermissionService.getInstance().canPerform(RECEIVE)) return refuse("You do not have permission to receive customer payments.");
        if (amount <= 0) return refuse("Enter an amount above zero.");
        if (on == null || on.isAfter(LocalDate.now())) return refuse("The date cannot be empty or in the future.");
        PaymentMethods.Method m = PaymentMethods.find(method);
        if (m == null || m.kind() == PaymentMethods.Kind.CREDIT) return refuse("Choose how the money was paid.");
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            exec(c, "BEGIN IMMEDIATE");
            try {
                List<Doc> open = openDocuments(c, LocalDate.now()).stream().filter(d -> d.customerKey().equals(customerKey)).toList();
                if (open.isEmpty()) { exec(c, "ROLLBACK"); return refuse("This customer owes nothing."); }
                List<Allocation> allocations = chosen == null ? suggest(open, amount) : chosen.stream().filter(a -> a.amount() != 0).toList();
                long used = 0;
                Set<String> seen = new HashSet<>();
                for (Allocation a : allocations) {
                    Doc d = open.stream().filter(x -> x.target().equals(a.target()) && x.id() == a.id()).findFirst().orElse(null);
                    String problem = d == null ? "That document is not owed by this customer."
                            : !seen.add(a.target() + a.id()) ? d.number() + " is listed twice."
                            : a.amount() < 0 ? "An allocation cannot be negative."
                            : a.amount() > d.balance() ? "More than is owed on " + d.number() + "." : null;
                    if (problem != null) { exec(c, "ROLLBACK"); return refuse(problem); }
                    used += a.amount();
                }
                if (used > amount) { exec(c, "ROLLBACK"); return refuse("The allocations add up to more than the amount received."); }
                String number = NumberSequence.next(c, NumberSequence.DocType.CUSTOMER_RECEIPT);
                int receipt;
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO customer_receipts(receipt_number,customer_id,customer_name,amount,payment_method,reference,received_on,received_by) VALUES(?,?,?,?,?,?,?,?)")) {
                    ps.setString(1, number);
                    ps.setObject(2, open.get(0).customerId());
                    ps.setString(3, open.get(0).customer());
                    ps.setDouble(4, money(amount));
                    ps.setString(5, m.code());
                    ps.setString(6, reference == null || reference.isBlank() ? null : reference.trim());
                    ps.setString(7, on.toString());
                    ps.setObject(8, userId());
                    ps.executeUpdate();
                }
                try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT last_insert_rowid()")) { r.next(); receipt = r.getInt(1); }
                for (Allocation a : allocations) {
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO receipt_allocations(receipt_id,target_type,target_id,amount) VALUES(?,?,?,?)")) {
                        ps.setInt(1, receipt);
                        ps.setString(2, a.target());
                        ps.setInt(3, a.id());
                        ps.setDouble(4, money(a.amount()));
                        ps.executeUpdate();
                    }
                    if (a.target().equals("deni")) adjustDeni(c, a.id(), a.amount(), number);
                }
                exec(c, "COMMIT");
                return new Received(number, amount - used, null);
            } catch (SQLException e) {
                exec(c, "ROLLBACK");
                throw e;
            }
        } catch (SQLException e) {
            return refuse("Could not save the payment: " + e.getMessage());
        }
    }

    /** The Deni screen reads deni_entries.paid, so it is kept in step, with a history line. */
    private static void adjustDeni(Connection c, int deniId, long delta, String note) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO deni_payments(deni_id,amount,note) VALUES(?,?,?)")) {
            ps.setInt(1, deniId);
            ps.setDouble(2, money(delta));
            ps.setString(3, note);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE deni_entries SET paid = round(paid + ?, 2), "
                + "status = CASE WHEN round(paid + ?, 2) >= amount THEN 'paid' WHEN round(paid + ?, 2) > 0 THEN 'partial' ELSE 'unpaid' END, "
                + "updated_at = CURRENT_TIMESTAMP WHERE id = ?")) {
            ps.setDouble(1, money(delta));
            ps.setDouble(2, money(delta));
            ps.setDouble(3, money(delta));
            ps.setInt(4, deniId);
            ps.executeUpdate();
        }
    }

    /** Cancels a receipt: it stays on record, its allocations stop counting. Null on success. */
    public static String reverse(int receiptId, String reason) {
        if (!PermissionService.getInstance().canPerform(REVERSE)) return "You do not have permission to reverse receipts.";
        if (reason == null || reason.isBlank()) return "Say why the receipt is reversed.";
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            exec(c, "BEGIN IMMEDIATE");
            try {
                String number;
                try (PreparedStatement ps = c.prepareStatement("SELECT receipt_number FROM customer_receipts WHERE id=? AND status='posted'")) {
                    ps.setInt(1, receiptId);
                    ResultSet r = ps.executeQuery();
                    number = r.next() ? r.getString(1) : null;
                }
                if (number == null) { exec(c, "ROLLBACK"); return "That receipt is not there, or is already reversed."; }
                List<Allocation> deni = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT target_id, amount FROM receipt_allocations WHERE receipt_id=? AND target_type='deni'")) {
                    ps.setInt(1, receiptId);
                    ResultSet r = ps.executeQuery();
                    while (r.next()) deni.add(new Allocation("deni", r.getInt(1), cents(r.getDouble(2))));
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE customer_receipts SET status='reversed', reversal_reason=?, reversed_by=?, reversed_at=CURRENT_TIMESTAMP WHERE id=?")) {
                    ps.setString(1, reason.trim());
                    ps.setObject(2, userId());
                    ps.setInt(3, receiptId);
                    ps.executeUpdate();
                }
                for (Allocation a : deni) adjustDeni(c, a.id(), -a.amount(), "Reversed " + number);
                exec(c, "COMMIT");
                return null;
            } catch (SQLException e) {
                exec(c, "ROLLBACK");
                throw e;
            }
        } catch (SQLException e) {
            return "Could not reverse the receipt: " + e.getMessage();
        }
    }

    public static List<Receipt> receipts(int limit) {
        List<Receipt> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(
                "SELECT r.*, (SELECT COALESCE(SUM(amount),0) FROM receipt_allocations a WHERE a.receipt_id=r.id) AS used "
                + "FROM customer_receipts r ORDER BY r.id DESC LIMIT ?")) {
            ps.setInt(1, limit);
            ResultSet r = ps.executeQuery();
            while (r.next()) out.add(new Receipt(r.getInt("id"), r.getString("receipt_number"), r.getString("customer_name"),
                    cents(r.getDouble("amount")), cents(r.getDouble("used")), r.getString("payment_method"), r.getString("reference"),
                    LocalDate.parse(r.getString("received_on")), "reversed".equals(r.getString("status")), r.getString("reversal_reason")));
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read receipts: " + e.getMessage(), e);
        }
        return out;
    }

    private static Integer userId() {
        var u = com.kaziflow.utils.SessionManager.getInstance().getCurrentUser();
        return u == null ? null : u.getId();
    }

    private static void exec(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) { s.execute(sql); }
    }
}
