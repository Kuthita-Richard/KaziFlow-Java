import com.kaziflow.dao.DeniDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.Receivables;
import com.kaziflow.services.Receivables.Allocation;
import com.kaziflow.utils.SessionManager;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/** Design example A (ageing, receipt, reversal) against real SQLite, plus refusals, Deni and voiding. Money in cents. */
public class ReceivablesCheck {
    static int passed, failed;
    static void check(String n, boolean ok) { if (ok) passed++; else failed++; System.out.println((ok ? "PASS " : "FAIL ") + n); }
    static void sql(String s) throws Exception { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) { st.execute(s); } }
    static String one(String q) throws Exception { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement(); ResultSet r = st.executeQuery(q)) { return r.next() ? r.getString(1) : null; } }
    static com.kaziflow.models.Sale creditSale(Integer customer, double total) {
        var s = new com.kaziflow.models.Sale();
        s.setCustomerId(customer);
        s.setSubtotal(total);
        s.setTotalAmount(total);
        s.setAmountPaid(total);      // the till sends the total; a credit sale must still record nothing paid
        s.setPaymentMethod("credit");
        s.setItems(new ArrayList<>());
        s.setServedBy(SessionManager.getInstance().getCurrentUser().getId());
        return s;
    }
    static void grant(String action) throws Exception {
        sql("INSERT OR REPLACE INTO special_permissions(group_id,action_key,granted) SELECT id,'" + action + "',1 FROM permission_groups");
        sql("INSERT OR IGNORE INTO user_permission_groups(user_id,group_id) SELECT u.id, (SELECT group_id FROM special_permissions WHERE action_key='" + action
                + "' AND group_id NOT IN (SELECT group_id FROM user_permission_groups) LIMIT 1) FROM users u WHERE u.email='till@x'");
        com.kaziflow.services.PermissionService.getInstance().setRevalidateMillis(0);
    }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static final LocalDate TODAY = LocalDate.now();
    static final String X = "c:1";

    static void sale(String number, int customer, double total, int dueInDays) throws Exception {
        sql("INSERT INTO sales (sale_number, customer_id, subtotal, total_amount, amount_paid, payment_method, status, due_date, created_at) VALUES ('"
                + number + "'," + customer + "," + total + "," + total + ",0,'credit','completed','" + TODAY.plusDays(dueInDays) + "', datetime('now','-90 days'))");
    }
    static String table(LocalDate asAt) {
        var a = Receivables.ageing(asAt);
        return Arrays.toString(a.totals()) + " " + a.total();
    }
    static Receivables.Received pay(long cents, List<Allocation> a) { return Receivables.receive(X, cents, "cash", "", TODAY, a); }

    public static void main(String[] args) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry registry = ModuleRegistry.getInstance();
        registry.init();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            com.kaziflow.services.PermissionGroupSetup.seed(c, registry.getAllAvailableModules().stream().map(com.kaziflow.modules.Module::getId).toList());
        }
        login(Integer.parseInt(one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'")));
        sql("INSERT INTO customers (id, name) VALUES (1,'X Hardware'), (2,'Y Stores')");
        sale("INV-1", 1, 1000, -11);
        sale("INV-2", 1, 2500, -46);
        sale("INV-3", 1, 700, 10);
        // 500 already paid on invoice 2
        sql("INSERT INTO customer_receipts (receipt_number,customer_id,customer_name,amount,payment_method,received_on) VALUES ('OLD-1',1,'X Hardware',500,'cash','" + TODAY.minusDays(20) + "')");
        sql("INSERT INTO receipt_allocations (receipt_id,target_type,target_id,amount) VALUES (1,'sale',(SELECT id FROM sales WHERE sale_number='INV-2'),500)");
        sql("INSERT INTO sales (sale_number, customer_id, subtotal, total_amount, amount_paid, payment_method, status) VALUES ('CASH-1',1,9999,9999,9999,'cash','completed')");

        var a = Receivables.ageing(TODAY);
        check("labels", a.labels().equals(List.of("Current", "1 to 30 days", "31 to 60 days", "61 to 90 days", "Over 90 days")));
        check("example A: " + table(TODAY), table(TODAY).equals("[70000, 100000, 200000, 0, 0] 370000"));
        check("a cash sale is not owed", Receivables.openDocuments(TODAY).size() == 3);
        check("oldest due first", Receivables.openDocuments(TODAY).get(0).number().equals("INV-2"));
        check("as at 25 days ago the 500 was not yet paid (" + table(TODAY.minusDays(25)) + ")", table(TODAY.minusDays(25)).endsWith(" 420000"));

        var r = pay(120_000, null);
        check("receipt saved: " + r, r.ok() && r.receiptNumber().equals("RCT-0001") && r.unallocated() == 0);
        check("oldest first: " + table(TODAY), table(TODAY).equals("[70000, 100000, 80000, 0, 0] 250000"));
        int id = Integer.parseInt(one("SELECT id FROM customer_receipts WHERE receipt_number='RCT-0001'"));
        check("reverse needs a reason", "Say why the receipt is reversed.".equals(Receivables.reverse(id, " ")));
        check("reversed", Receivables.reverse(id, "cheque bounced") == null);
        check("back to the first state", table(TODAY).equals("[70000, 100000, 200000, 0, 0] 370000"));
        check("cannot reverse twice", "That receipt is not there, or is already reversed.".equals(Receivables.reverse(id, "again")));
        check("the reversed receipt stays on record", Receivables.receipts(10).stream().anyMatch(x -> x.number().equals("RCT-0001") && x.reversed()));

        int inv1 = Integer.parseInt(one("SELECT id FROM sales WHERE sale_number='INV-1'"));
        check("refuse: more than owed", "More than is owed on INV-1.".equals(pay(200_000, List.of(new Allocation("sale", inv1, 100_001))).error()));
        check("refuse: allocations above the receipt", "The allocations add up to more than the amount received.".equals(pay(50_000, List.of(new Allocation("sale", inv1, 60_000))).error()));
        check("refuse: same document twice", "INV-1 is listed twice.".equals(pay(90_000, List.of(new Allocation("sale", inv1, 40_000), new Allocation("sale", inv1, 40_000))).error()));
        check("refuse: not this customer's", "That document is not owed by this customer.".equals(pay(10, List.of(new Allocation("sale", 9999, 10))).error()));
        check("refuse: zero", "Enter an amount above zero.".equals(pay(0, null).error()));
        check("refuse: credit is not money", "Choose how the money was paid.".equals(Receivables.receive(X, 100, "credit", "", TODAY, null).error()));
        check("refuse: future date", "The date cannot be empty or in the future.".equals(Receivables.receive(X, 100, "cash", "", TODAY.plusDays(1), null).error()));
        check("refusals used no number and wrote nothing", table(TODAY).endsWith(" 370000") && "2".equals(one("SELECT COUNT(*) FROM customer_receipts")));
        var over = pay(400_000, null);
        check("overpayment is kept as credit: " + over, over.receiptNumber().equals("RCT-0002") && over.unallocated() == 30_000 && table(TODAY).endsWith(" 0"));
        check("settled customer", "This customer owes nothing.".equals(pay(100, null).error()));

        // Deni entries join the same ageing and receipts.
        DeniDAO deni = new DeniDAO();
        int d = deni.addEntry("Mzee Juma", "0700", "Nails", 300.10, TODAY.minusDays(95).toString(), 1);
        sql("UPDATE deni_entries SET created_at = datetime('now','-100 days') WHERE id=" + d);
        String key = Receivables.key(null, "Mzee Juma");
        check("deni is aged (" + table(TODAY) + ")", table(TODAY).equals("[0, 0, 0, 0, 30010] 30010"));
        var dr = Receivables.receive(key, 10_005, "cash", "", TODAY, null);
        check("deni part payment", dr.ok() && table(TODAY).endsWith(" 20005"));
        check("deni screen figures follow", "100.05|partial".equals(one("SELECT printf('%.2f',paid)||'|'||status FROM deni_entries WHERE id=" + d)));
        Receivables.reverse(Integer.parseInt(one("SELECT id FROM customer_receipts WHERE receipt_number='" + dr.receiptNumber() + "'")), "wrong person");
        check("deni reversal restores", table(TODAY).endsWith(" 30010") && "0.00|unpaid".equals(one("SELECT printf('%.2f',paid)||'|'||status FROM deni_entries WHERE id=" + d)));
        check("void", deni.delete(d) && table(TODAY).endsWith(" 0") && deni.getTotalOutstanding() == 0 && deni.findAll(null).isEmpty() && deni.search("Juma").isEmpty());
        check("void keeps the record and its history", "1".equals(one("SELECT COUNT(*) FROM deni_entries WHERE id=" + d)) && !deni.getPaymentHistory(d).isEmpty());

        // Two tills pay the same 500 at once: one pays it, the other is told nothing is owed.
        for (int round = 0; round < 5; round++) {
            sale("RACE-" + round, 2, 500, 5);
            var results = new ArrayList<Receivables.Received>();
            var go = new java.util.concurrent.CountDownLatch(1);
            Thread[] tills = new Thread[2];
            for (int i = 0; i < 2; i++) (tills[i] = new Thread(() -> {
                try { go.await(); } catch (InterruptedException e) { return; }
                var res = Receivables.receive("c:2", 50_000, "cash", "", TODAY, null);
                synchronized (results) { results.add(res); }
            })).start();
            go.countDown();
            for (Thread t : tills) t.join();
            check("race " + round + ": exactly one payment", results.stream().filter(Receivables.Received::ok).count() == 1
                    && results.stream().anyMatch(x -> "This customer owes nothing.".equals(x.error())));
        }
        check("receipt numbers have no gaps", "1".equals(one("SELECT MAX(CAST(substr(receipt_number,5) AS INTEGER)) = COUNT(*) FROM customer_receipts WHERE receipt_number LIKE 'RCT-%'")));

        // Bucket edges: due today is Current; 30 days late is "1 to 30"; 31 is the next bucket.
        sale("EDGE-0", 2, 1, 0);
        sale("EDGE-30", 2, 2, -30);
        sale("EDGE-31", 2, 4, -31);
        sale("EDGE-91", 2, 8, -91);
        check("bucket edges: " + table(TODAY), table(TODAY).equals("[100, 200, 400, 0, 800] 1500"));

        check("bands must rise", "Each band must be higher than the one before.".equals(Receivables.saveSettings("30", "30,30")));
        check("bands must be numbers", Receivables.saveSettings("30", "thirty").startsWith("Use whole numbers"));
        check("terms in range", "Payment terms must be between 0 and 3650 days.".equals(Receivables.saveSettings("-1", "30")));
        check("settings saved", Receivables.saveSettings("14", "7, 45") == null && Receivables.termsDays() == 14);
        var bands = Receivables.ageing(TODAY);
        check("bands follow the setting: " + bands.labels(), bands.labels().equals(List.of("Current", "1 to 7 days", "8 to 45 days", "Over 45 days")) && table(TODAY).equals("[100, 0, 600, 800] 1500"));

        // Selling on credit through the same code the till uses.
        sql("INSERT INTO customers (id, name) VALUES (7,'Limit Ltd')");
        check("limit saved", Receivables.saveCustomerCredit(7, "1,000", "14") == null);
        com.kaziflow.dao.SaleDAO sales = new com.kaziflow.dao.SaleDAO();
        var s1 = sales.save(creditSale(7, 600));
        check("credit sale saved: " + sales.lastError(), s1 != null && s1.getAmountPaid() == 0 && TODAY.plusDays(14).toString().equals(s1.getDueDate()));
        check("nothing recorded as paid", "0.0|" .concat(TODAY.plusDays(14).toString()).equals(one("SELECT amount_paid||'|'||due_date FROM sales WHERE id=" + s1.getId())));
        String before = one("SELECT COUNT(*) FROM sales");
        check("same rows for admin override", Receivables.position(7).balance() == 60_000);
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Till','till@x','h',3,'active')");
        int till = Integer.parseInt(one("SELECT id FROM users WHERE email='till@x'"));
        login(till);
        check("no permission to sell on credit", sales.save(creditSale(7, 1)) == null && "You do not have permission to sell on credit.".equals(sales.lastError()));
        grant("sell_on_credit");
        login(till);
        check("no customer", sales.save(creditSale(null, 1)) == null && "Choose a customer for a credit sale.".equals(sales.lastError()));
        check("over the limit: " + sales.lastError(), sales.save(creditSale(7, 401)) == null && sales.lastError().equals("Over the credit limit: owes 600.00, this sale 401.00, limit 1,000.00."));
        check("refusals saved no sale", before.equals(one("SELECT COUNT(*) FROM sales")));
        check("exactly the limit is allowed", sales.save(creditSale(7, 400)) != null);
        login(Integer.parseInt(one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'")));
        int named = new DeniDAO().addEntry("limit ltd", "", "Cement", 100, null, 1);
        login(till);
        Receivables.saveCustomerCredit(7, "1,000", "14");
        check("a Deni debt under the same name counts to the limit", Receivables.position(7).balance() == 110_000);
        login(Integer.parseInt(one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'")));
        new DeniDAO().delete(named);
        login(till);
        var returns = new com.kaziflow.dao.SaleReturnDAO();
        String cash = one("SELECT COUNT(*) FROM transactions");
        check("a credit sale cannot be returned for cash", com.kaziflow.dao.SaleReturnDAO.CREDIT_SALE.equals(returns.refusal(s1.getId()))
                && returns.processReturn(s1.getId(), s1.getSaleNumber(), 1, "x", 1, 10, "r", 1) == null && cash.equals(one("SELECT COUNT(*) FROM transactions")));
        check("limit saving needs permission", "You do not have permission to set credit limits.".equals(Receivables.saveCustomerCredit(7, "9", "")));
        login(Integer.parseInt(one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'")));
        check("override may pass the limit", sales.save(creditSale(7, 50)) != null);
        var drill = com.kaziflow.analytics.Drills.receivables().query().run(100);
        check("drill-down lists credit sales", drill.toString().contains("Limit Ltd"));
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            check("owed on credit sales = 1,050.00", Math.abs(Receivables.creditSalesOwed(c)[0] - Receivables.openDocuments(TODAY).stream().filter(x -> x.target().equals("sale")).mapToLong(x -> x.balance()).sum() / 100.0) < 0.001
                    && Receivables.position(7).balance() == 105_000);
        }
        check("overdue rule is off by default", !Receivables.blocksOverdue());
        sql("UPDATE sales SET due_date = date('now','localtime','-3 days') WHERE id=" + s1.getId());
        Receivables.saveCustomerCredit(7, "", "14");
        check("overdue rule saved", Receivables.saveBlockOverdue(true) == null);
        login(till);
        check("overdue stops new credit: " + sales.lastError(), sales.save(creditSale(7, 1)) == null && "This customer has 600.00 overdue.".equals(sales.lastError()));
        login(Integer.parseInt(one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'")));
        Receivables.saveBlockOverdue(false);

        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('N','n@x','h',3,'active')");
        login(Integer.parseInt(one("SELECT id FROM users WHERE email='n@x'")));
        check("no permission: receive", "You do not have permission to receive customer payments.".equals(pay(100, null).error()));
        check("no permission: reverse", "You do not have permission to reverse receipts.".equals(Receivables.reverse(2, "x")));

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
