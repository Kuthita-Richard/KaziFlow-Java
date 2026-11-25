// The approval gates on real data: receiving a purchase and applying a stock count. Expected stock and money worked out by hand.
import com.kaziflow.dao.PurchaseDAO;
import com.kaziflow.dao.StockTakeDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.Purchase;
import com.kaziflow.models.PurchaseItem;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.Approvals.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.util.*;

public class ApprovalGatesCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static double num(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getDouble(1) : -1; } }
    static String str(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getString(1) : null; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static double stock(String sku) throws Exception { return num("SELECT stock_quantity FROM products WHERE sku='" + sku + "'"); }
    static int pid(String sku) throws Exception { return (int) num("SELECT id FROM products WHERE sku='" + sku + "'"); }
    static int supplier, adminU;
    static PurchaseDAO pdao = new PurchaseDAO();

    /** qty x unit = total; status as asked. */
    static Purchase buy(String sku, double qty, double unit, String status) {
        try {
            Purchase p = new Purchase();
            p.setSupplierId(supplier); p.setSubtotal(qty * unit); p.setTotalAmount(qty * unit); p.setStatus(status);
            p.setPaymentMethod("credit"); p.setPaymentStatus("unpaid"); p.setCreatedBy(adminU); p.setReceivedBy(adminU);
            p.setItems(new ArrayList<>(List.of(new PurchaseItem(pid(sku), sku, qty, unit))));
            Purchase saved = pdao.save(p);
            if (saved == null) throw new IllegalStateException("save failed");
            return saved;
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    static String status(int id) throws Exception { return str("SELECT status FROM purchases WHERE id=" + id); }
    static void approve(Subject s, long record, double amount, int requester, int approver) {
        login(requester);
        Result r = Approvals.request(s, record, amount, "gate check");
        if (!r.ok()) throw new IllegalStateException("request refused: " + r.error());
        login(approver);
        String err = Approvals.decide(r.id(), true, null);
        if (err != null) throw new IllegalStateException("decide refused: " + err);
    }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        new StockTakeDAO().ensureTables();
        adminU = (int) num("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Clerk','clerk@x','h',3,'active'),('Manager','mgr@x','h',3,'active')");
        int clerk = (int) num("SELECT id FROM users WHERE email='clerk@x'"), mgr = (int) num("SELECT id FROM users WHERE email='mgr@x'");
        ModuleGrant rw = new ModuleGrant(true, true, true, false);
        admin.saveUserAccess(clerk, Set.of(admin.savePosition(null, "Clerk", "", Map.of("purchases", rw, "inventory", rw), Set.of(), Set.of())), null);
        admin.saveUserAccess(mgr, Set.of(admin.savePosition(null, "Manager", "", Map.of("purchases", rw, "inventory", rw), Set.of(), Set.of("approve_purchase_receive", "approve_stock_count"))), null);
        sql("INSERT INTO suppliers (code,name) VALUES ('SUP-1','S1')"); supplier = (int) num("SELECT id FROM suppliers LIMIT 1");
        sql("INSERT INTO products (sku, name, selling_price, cost_price, stock_quantity, status) VALUES ('P1','P1',200,100,10,'active'),('P2','P2',100,50,20,'active')");

        login(adminU);
        check("setup: rule for purchases from 10,000 (no self-approval), stock counts from 1,000", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "Large purchases", 10000, "approve_purchase_receive", false, true) == null
                && Approvals.saveRule(null, Subject.STOCK_COUNT, "Large adjustments", 1000, "approve_stock_count", false, true) == null);
        check("start: P1 = 10, P2 = 20", stock("P1") == 10 && stock("P2") == 20);

        // ---- 1. a small purchase is received freely: 3 x 3,333 = 9,999 -> P1 = 13
        Purchase a1 = buy("P1", 3, 3333, "pending");
        check("9,999 pending: receive gate is NOT_REQUIRED", pdao.receiveGate(a1.getId()).outcome() == Outcome.NOT_REQUIRED);
        check("9,999 is received without approval; P1 = 13", pdao.markReceived(a1.getId(), adminU) && stock("P1") == 13 && "received".equals(status(a1.getId())));

        // ---- 2. a small purchase saved as received keeps its status and adds stock at once: 2 x 4,500 = 9,000 -> P2 = 22
        Purchase d1 = buy("P2", 2, 4500, "received");
        check("9,000 saved as received stays received and adds stock immediately; P2 = 22", "received".equals(status(d1.getId())) && stock("P2") == 22);

        // ---- 3. 4 x 2,500 = 10,000 exactly: blocked until approved
        Purchase b = buy("P1", 4, 2500, "pending");
        check("10,000 (the threshold itself) needs approval: gate NEEDED", pdao.receiveGate(b.getId()).outcome() == Outcome.NEEDED);
        check("receiving it is refused; stock and status unchanged", !pdao.markReceived(b.getId(), adminU) && stock("P1") == 13 && "pending".equals(status(b.getId())));
        login(clerk);
        Result rb = Approvals.request(Subject.PURCHASE_RECEIVE, b.getId(), 10000, "Cement");
        check("clerk asks for approval", rb.ok());
        check("while waiting it is still refused", !pdao.markReceived(b.getId(), adminU) && stock("P1") == 13 && pdao.receiveGate(b.getId()).outcome() == Outcome.PENDING);
        login(mgr);
        check("manager approves", Approvals.decide(rb.id(), true, null) == null && pdao.receiveGate(b.getId()).outcome() == Outcome.APPROVED);
        check("now it is received: P1 = 13 + 4 = 17", pdao.markReceived(b.getId(), adminU) && stock("P1") == 17 && "received".equals(status(b.getId())));
        check("receiving twice does nothing (P1 stays 17)", !pdao.markReceived(b.getId(), adminU) && stock("P1") == 17);

        // ---- 4. saved as received but big: saved as pending, no stock; 5 x 3,000 = 15,000
        Purchase c1 = buy("P2", 5, 3000, "received");
        check("15,000 saved as received is stored as PENDING (the object says so too)", "pending".equals(status(c1.getId())) && "pending".equals(c1.getStatus()));
        check("...and adds no stock: P2 still 22", stock("P2") == 22);
        check("...it cannot be received without approval", !pdao.markReceived(c1.getId(), adminU) && stock("P2") == 22);
        approve(Subject.PURCHASE_RECEIVE, c1.getId(), 15000, clerk, mgr);
        login(adminU);
        check("after approval it is received: P2 = 22 + 5 = 27", pdao.markReceived(c1.getId(), adminU) && stock("P2") == 27);

        // ---- 5. the approval stops covering it when the total rises; and a lower total needs none
        Purchase e1 = buy("P1", 1, 10000, "pending");
        approve(Subject.PURCHASE_RECEIVE, e1.getId(), 10000, clerk, mgr);
        sql("UPDATE purchases SET total_amount = 12000 WHERE id = " + e1.getId());
        login(adminU);
        check("total raised to 12,000 after approval at 10,000: refused again", pdao.receiveGate(e1.getId()).outcome() == Outcome.NEEDED && !pdao.markReceived(e1.getId(), adminU) && stock("P1") == 17);
        sql("UPDATE purchases SET total_amount = 9000 WHERE id = " + e1.getId());
        check("total lowered to 9,000 (below the threshold): received, P1 = 18", pdao.markReceived(e1.getId(), adminU) && stock("P1") == 18);

        // ---- 6. a switched-off rule gates nothing; a save as received then keeps its status
        Purchase h = buy("P2", 1, 20000, "pending");
        check("20,000 is gated while the rule is on", pdao.receiveGate(h.getId()).outcome() == Outcome.NEEDED);
        int ruleId = (int) num("SELECT id FROM approval_rules WHERE name='Large purchases'");
        check("rule switched off", Approvals.saveRule(ruleId, Subject.PURCHASE_RECEIVE, "Large purchases", 10000, "approve_purchase_receive", false, false) == null);
        check("with the rule off the same purchase is received freely: P2 = 28", pdao.receiveGate(h.getId()).outcome() == Outcome.NOT_REQUIRED && pdao.markReceived(h.getId(), adminU) && stock("P2") == 28);
        Purchase h2 = buy("P2", 1, 30000, "received");
        check("with the rule off a big purchase saved as received stays received (stock at once): P2 = 29", "received".equals(status(h2.getId())) && stock("P2") == 29);
        check("rule switched back on", Approvals.saveRule(ruleId, Subject.PURCHASE_RECEIVE, "Large purchases", 10000, "approve_purchase_receive", false, true) == null);

        // ---- 7. a purchase that does not exist
        check("receiveGate of a missing purchase is null and markReceived is false", pdao.receiveGate(99999) == null && !pdao.markReceived(99999, adminU));

        // ---- stock counts. Reset: P1 = 10 (cost 100), P2 = 20 (cost 50)
        sql("UPDATE products SET stock_quantity = 10 WHERE sku='P1'"); sql("UPDATE products SET stock_quantity = 20 WHERE sku='P2'");
        StockTakeDAO sdao = new StockTakeDAO();
        login(adminU);
        int st1 = sdao.startNewCount("count 1");
        count(st1, "P1", 7); count(st1, "P2", 26);
        check("count 1 value: |7-10|x100 + |26-20|x50 = 300 + 300 = 600", sdao.adjustmentValue(st1) == 600.0);
        check("600 is below 1,000: gate NOT_REQUIRED", sdao.countGate(st1).outcome() == Outcome.NOT_REQUIRED);
        check("count 1 applies (2 products adjusted); P1 = 7, P2 = 26", sdao.completeStockTake(st1) == 2 && stock("P1") == 7 && stock("P2") == 26);
        check("status completed and two adjustment movements (-3 and +6)", "completed".equals(str("SELECT status FROM stock_takes WHERE id=" + st1))
                && num("SELECT COUNT(*) FROM stock_movements WHERE reference='Stock take #" + st1 + "'") == 2 && num("SELECT SUM(quantity) FROM stock_movements WHERE reference='Stock take #" + st1 + "'") == 3.0);

        sql("UPDATE products SET stock_quantity = 99 WHERE sku='P1'");
        check("a count that was already applied cannot be applied again (-2); the stock someone set afterwards (99) is not overwritten", sdao.completeStockTake(st1) == -2 && stock("P1") == 99
                && num("SELECT COUNT(*) FROM stock_movements WHERE reference='Stock take #" + st1 + "'") == 2);
        check("a count that does not exist returns -2", sdao.completeStockTake(99999) == -2);
        sql("UPDATE products SET stock_quantity = 7 WHERE sku='P1'");

        int st2 = sdao.startNewCount("count 2");
        count(st2, "P1", 0); count(st2, "P2", 20);
        check("count 2 value: |0-7|x100 + |20-26|x50 = 700 + 300 = 1,000", sdao.adjustmentValue(st2) == 1000.0);
        check("exactly 1,000 needs approval", sdao.countGate(st2).outcome() == Outcome.NEEDED);
        check("applying it is refused (-1); stock, status and movements untouched", sdao.completeStockTake(st2) == -1 && stock("P1") == 7 && stock("P2") == 26
                && "draft".equals(str("SELECT status FROM stock_takes WHERE id=" + st2)) && num("SELECT COUNT(*) FROM stock_movements WHERE reference='Stock take #" + st2 + "'") == 0);
        approve(Subject.STOCK_COUNT, st2, 1000, clerk, mgr);
        login(adminU);
        check("after approval it applies (2 adjusted): P1 = 0, P2 = 20", sdao.completeStockTake(st2) == 2 && stock("P1") == 0 && stock("P2") == 20);

        int st3 = sdao.startNewCount("count 3");
        count(st3, "P2", 19);   // P1 left uncounted
        check("uncounted items are left out of the value: only |19-20|x50 = 50", sdao.adjustmentValue(st3) == 50.0 && sdao.countGate(st3).outcome() == Outcome.NOT_REQUIRED);
        check("count 3 applies 1 product; P1 untouched (0), P2 = 19", sdao.completeStockTake(st3) == 1 && stock("P1") == 0 && stock("P2") == 19);

        int st4 = sdao.startNewCount("count 4");
        count(st4, "P1", 0); count(st4, "P2", 19);
        check("a count with no differences is worth 0 and applies 0 products", sdao.adjustmentValue(st4) == 0.0 && sdao.completeStockTake(st4) == 0);

        // approval stops covering the count when the value rises
        sql("UPDATE products SET stock_quantity = 40 WHERE sku='P2'"); sql("UPDATE products SET stock_quantity = 10 WHERE sku='P1'");
        int st5 = sdao.startNewCount("count 5");   // system P1 = 10, P2 = 40
        count(st5, "P1", 0); count(st5, "P2", 40); // value = 10 x 100 = 1,000
        check("count 5 value = 1,000", sdao.adjustmentValue(st5) == 1000.0);
        approve(Subject.STOCK_COUNT, st5, 1000, clerk, mgr);
        login(adminU);
        count(st5, "P2", 30);                      // + |30-40| x 50 = 500 -> 1,500
        check("a recount that raises the value to 1,500 voids the approval at 1,000", sdao.adjustmentValue(st5) == 1500.0 && sdao.countGate(st5).outcome() == Outcome.NEEDED && sdao.completeStockTake(st5) == -1 && stock("P1") == 10 && stock("P2") == 40);
        count(st5, "P2", 40);                      // back to 1,000: the approval covers it again
        check("back to 1,000 the old approval covers it again; it applies (1 product): P1 = 0", sdao.countGate(st5).outcome() == Outcome.APPROVED && sdao.completeStockTake(st5) == 1 && stock("P1") == 0);

        // ---- under audit-write pressure: the audit log is written by another connection on its own thread; a transaction that read first and wrote later used to fail at once when that writer committed in between
        java.util.concurrent.atomic.AtomicBoolean run = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread spam = new Thread(() -> { while (run.get()) { AuditLog.log("SPAM", "x"); try { Thread.sleep(1); } catch (InterruptedException e) { return; } } });
        spam.start();
        int bad = 0;
        for (int k = 0; k < 30; k++) {
            sql("UPDATE products SET stock_quantity = 10 WHERE sku='P1'");
            int stx = sdao.startNewCount("stress " + k);
            count(stx, "P1", 11);   // value 1 x 100 = 100: no approval needed
            int rr = sdao.completeStockTake(stx);
            if (rr != 1 || stock("P1") != 11) bad++;
        }
        run.set(false); spam.join(); AuditLog.flush();
        check("30 counts applied while the audit log is being written non-stop: every one applied (0 failures)", bad == 0);

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
    static void count(int stockTake, String sku, double qty) throws Exception {
        int item = (int) num("SELECT id FROM stock_take_items WHERE stock_take_id=" + stockTake + " AND product_id=" + pid(sku));
        if (!new StockTakeDAO().saveCountedQty(item, qty)) throw new IllegalStateException("saveCountedQty failed");
    }
}
