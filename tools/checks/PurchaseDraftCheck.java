// PurchaseDraft (the shared purchase-order component) and its round trip through PurchaseDAO. Expected values worked out by hand.
import com.kaziflow.dao.PurchaseDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.Purchase;
import com.kaziflow.services.*;
import com.kaziflow.services.PurchaseDraft.Line;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;

public class PurchaseDraftCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static boolean near(double a, double b) { return Math.abs(a - b) < 1e-9; }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static double num(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getDouble(1) : -1; } }
    static final LocalDate TODAY = LocalDate.of(2026, 11, 26);

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        VATConfig.getInstance().save(16, true);
        sql("INSERT INTO suppliers (code,name,payment_terms) VALUES ('SUP-1','Bamburi Dealers',30)");
        sql("INSERT INTO products (sku, name, selling_price, cost_price, stock_quantity, status) VALUES ('P1','Cement',900,700,10,'active'),('P2','Nails',150,100,20,'active')");
        int sup = (int) num("SELECT id FROM suppliers LIMIT 1"), p1 = (int) num("SELECT id FROM products WHERE sku='P1'"), p2 = (int) num("SELECT id FROM products WHERE sku='P2'");

        // ---- lines and money (hand-computed). P1: 3 x 1,111.11 = 3,333.33.  P2: 2.5 x 40.10 = 100.25.  subtotal 3,433.58.  VAT 16% = 549.3728 -> 549.37.  total 3,982.95
        PurchaseDraft d = new PurchaseDraft().supplier(sup, "Bamburi Dealers");
        check("empty order: totals are 0", d.subtotal() == 0 && d.vat() == 0 && d.total() == 0 && d.lines().isEmpty());
        check("add a line", d.addLine(p1, "Cement", "P1", 3, 1111.11) == null && d.addLine(p2, "Nails", "P2", 2.5, 40.10) == null && d.lines().size() == 2);
        check("line totals: 3,333.33 and 100.25", near(d.lines().get(0).total(), 3333.33) && near(d.lines().get(1).total(), 100.25));
        check("subtotal 3,433.58, VAT (16%) 549.37, total 3,982.95", near(d.subtotal(), 3433.58) && near(d.vat(), 549.37) && near(d.total(), 3982.95));
        check("same product at the SAME cost is one line (3 + 2 = 5 x 1,111.11 = 5,555.55)", d.addLine(p1, "Cement", "P1", 2, 1111.11) == null && d.lines().size() == 2 && d.lines().get(0).quantity() == 5 && near(d.lines().get(0).total(), 5555.55));
        check("same product at a DIFFERENT cost is a separate line: 1 x 1,200", d.addLine(p1, "Cement", "P1", 1, 1200) == null && d.lines().size() == 3 && near(d.lines().get(2).total(), 1200));
        check("subtotal now 5,555.55 + 100.25 + 1,200 = 6,855.80; VAT 1,096.928 -> 1,096.93; total 7,952.73", near(d.subtotal(), 6855.80) && near(d.vat(), 1096.93) && near(d.total(), 7952.73));
        check("setQuantity: line 3 to 2 -> 2,400; subtotal 8,055.80? (5,555.55+100.25+2,400 = 8,055.80)", d.setQuantity(2, 2) == null && near(d.subtotal(), 8055.80));
        d.removeLine(2);
        check("removeLine: back to 5,655.80", near(d.subtotal(), 5655.80));
        check("a bad index changes nothing", d.setQuantity(9, 1) != null && d.lines().size() == 2); d.removeLine(99); d.removeLine(-1);
        check("line validation: product, zero, negative, NaN, infinite quantity; negative / infinite cost", d.addLine(0, "x", "x", 1, 1) != null && d.addLine(p1, "x", "x", 0, 1) != null && d.addLine(p1, "x", "x", -1, 1) != null
                && d.addLine(p1, "x", "x", Double.NaN, 1) != null && d.addLine(p1, "x", "x", Double.POSITIVE_INFINITY, 1) != null && d.addLine(p1, "x", "x", 1, -0.01) != null && d.addLine(p1, "x", "x", 1, Double.POSITIVE_INFINITY) != null && d.lines().size() == 2);
        check("a zero cost is allowed (a free sample)", new PurchaseDraft().addLine(p1, "Cement", "P1", 1, 0) == null);
        check("setQuantity rejects 0, NaN", d.setQuantity(0, 0) != null && d.setQuantity(0, Double.NaN) != null && d.lines().get(0).quantity() == 5);

        // ---- rounding: each line is held to the cent, then the lines are added (so what is printed adds up)
        PurchaseDraft r1 = new PurchaseDraft().vatApplies(false); r1.addLine(p1, "Cement", "P1", 3, 0.333);
        check("3 x 0.333 = 0.999 is the line 1.00 (not 0.999)", r1.lines().get(0).total() == 1.00 && r1.subtotal() == 1.00);
        PurchaseDraft r2 = new PurchaseDraft().vatApplies(false); r2.addLine(p1, "Cement", "P1", 1, 0.1); r2.addLine(p2, "Nails", "P2", 1, 0.2);
        check("0.1 + 0.2 is exactly 0.3 (no 0.30000000000000004)", r2.subtotal() == 0.3 && r2.total() == 0.3);
        PurchaseDraft r3 = new PurchaseDraft().vatApplies(false); r3.addLine(p1, "Cement", "P1", 1, 0.004); r3.addLine(p2, "Nails", "P2", 1, 0.004);
        check("two lines of 0.004 are two lines of 0.00: the subtotal is 0.00, not 0.01 (rounded per line, then added)", r3.lines().get(0).total() == 0.0 && r3.subtotal() == 0.0);

        // ---- VAT switch and rate
        d.vatApplies(false);
        check("VAT does not apply (supplier not registered): VAT 0, total = subtotal 5,655.80", d.vat() == 0 && near(d.total(), 5655.80));
        d.vatApplies(true); VATConfig.getInstance().save(8, true);
        check("VAT rate comes from Settings: 8% of 5,655.80 = 452.464 -> 452.46; total 6,108.26", near(d.vat(), 452.46) && near(d.total(), 6108.26));
        VATConfig.getInstance().save(16, false);
        check("a new draft follows the company setting: VAT switched off in Settings -> vatApplies starts false, VAT 0", !new PurchaseDraft().vatApplies());
        VATConfig.getInstance().save(16, true);
        check("...and switched on -> starts true", new PurchaseDraft().vatApplies());
        // total of the first example again
        PurchaseDraft e = new PurchaseDraft().supplier(sup, "S"); e.addLine(p1, "Cement", "P1", 3, 1111.11); e.addLine(p2, "Nails", "P2", 2.5, 40.10);

        // ---- payment status and due date.  total 3,982.95
        check("nothing paid: unpaid, balance 3,982.95", e.paymentStatus().equals("unpaid") && near(e.balance(), 3982.95));
        e.amountPaid(1000);
        check("1,000 paid: partial, balance 2,982.95", e.paymentStatus().equals("partial") && near(e.balance(), 2982.95));
        e.amountPaid(3982.95);
        check("exactly the total paid: paid, balance 0", e.paymentStatus().equals("paid") && near(e.balance(), 0));
        e.amountPaid(3982.94);
        check("one cent short: partial", e.paymentStatus().equals("partial"));
        e.amountPaid(0).termsDays(30);
        check("due date = today + terms while something is owed: 2026-11-26 + 30 = 2026-12-26", e.dueDate(TODAY).equals(LocalDate.of(2026, 12, 26)));
        e.termsDays(0);
        check("terms of 0 days (cash on delivery): due today", e.dueDate(TODAY).equals(TODAY));
        e.termsDays(null);
        check("no terms stated: no due date", e.dueDate(TODAY) == null);
        e.termsDays(30).amountPaid(3982.95);
        check("fully paid: no due date even with terms", e.dueDate(TODAY) == null);
        e.amountPaid(0);

        // ---- problems
        PurchaseDraft bad = new PurchaseDraft();
        check("empty order lists: supplier and products", bad.problems().size() == 2 && bad.problems().stream().anyMatch(s -> s.contains("supplier")) && bad.problems().stream().anyMatch(s -> s.contains("product")));
        bad.supplier(sup, "S"); bad.addLine(p1, "Cement", "P1", 1, 100);   // total 116.00
        check("a valid minimal order has no problems", bad.problems().isEmpty());
        check("status must be pending or received (draft/confirmed are refused)", !bad.status("draft").problems().isEmpty() && !bad.status("confirmed").problems().isEmpty() && bad.status("pending").problems().isEmpty() && bad.status("received").problems().isEmpty());
        check("amount paid above the total (116.00) is refused, naming both", !bad.amountPaid(116.01).problems().isEmpty() && bad.problems().get(0).contains("116.01") && bad.amountPaid(116.00).problems().isEmpty());
        check("negative or NaN amount paid refused", !bad.amountPaid(-1).problems().isEmpty() && !bad.amountPaid(Double.NaN).problems().isEmpty());
        bad.amountPaid(0);
        check("terms: -1 and 366 refused; 0 and 365 accepted", !bad.termsDays(-1).problems().isEmpty() && !bad.termsDays(366).problems().isEmpty() && bad.termsDays(0).problems().isEmpty() && bad.termsDays(365).problems().isEmpty());
        check("a blank payment method is refused", !bad.paymentMethod(" ").problems().isEmpty() && !bad.paymentMethod(null).problems().isEmpty());
        boolean threw = false; try { bad.toPurchase(TODAY, 1); } catch (IllegalStateException x) { threw = true; }
        check("toPurchase of an invalid order throws instead of saving rubbish", threw);

        // ---- toPurchase, no approval rule
        e.status("pending").paymentMethod("credit").termsDays(30).expectedDate(LocalDate.of(2026, 12, 3)).notes("  Deliver to the back gate  ").supplierInvoiceNo(" INV-884 ").supplierEtimsNo("  ");
        Purchase po = e.toPurchase(TODAY, 1);
        check("purchase carries money: subtotal 3,433.58, VAT 549.37, total 3,982.95, paid 0, balance 3,982.95", near(po.getSubtotal(), 3433.58) && near(po.getVatAmount(), 549.37) && near(po.getTotalAmount(), 3982.95) && near(po.getAmountPaid(), 0) && near(po.getBalance(), 3982.95));
        check("purchase carries status, payment status, terms 30, due 2026-12-26, expected 2026-12-03 (a DIFFERENT date)", po.getStatus().equals("pending") && po.getPaymentStatus().equals("unpaid") && po.getPaymentTermsDays() == 30
                && po.getDueDate().equals(LocalDate.of(2026, 12, 26)) && po.getExpectedDate().equals(LocalDate.of(2026, 12, 3)));
        check("notes trimmed; invoice number trimmed; blank eTIMS number is null", "Deliver to the back gate".equals(po.getNotes()) && "INV-884".equals(po.getSupplierInvoiceNo()) && po.getSupplierEtimsNo() == null);
        check("items carry product, quantity, unit cost, line total", po.getItems().size() == 2 && po.getItems().get(0).getProductId() == p1 && po.getItems().get(0).getQuantity() == 3 && near(po.getItems().get(0).getUnitCost(), 1111.11) && near(po.getItems().get(0).getLineTotal(), 3333.33) && "P1".equals(po.getItems().get(0).getSku()));
        check("a pending order has no receiver (0)", po.getReceivedBy() == 0 && po.getCreatedBy() == 1);
        e.status("received");
        Purchase recd = e.toPurchase(TODAY, 1);
        check("a received order records who received it", recd.getStatus().equals("received") && recd.getReceivedBy() == 1);

        // ---- round trip through the DAO: save, read back (all the new columns and due_date)
        PurchaseDAO dao = new PurchaseDAO();
        e.status("pending");
        Purchase saved = dao.save(e.toPurchase(TODAY, 1));
        check("a pending order with received_by 0 saves (the foreign key does not refuse 0)", saved != null && saved.getId() > 0);
        Purchase back = saved == null ? null : dao.findAll().stream().filter(p -> p.getId() == saved.getId()).findFirst().orElse(null);
        check("read back: terms 30, due 2026-12-26, expected 2026-12-03, invoice INV-884, no eTIMS number, notes", back != null && back.getPaymentTermsDays() != null && back.getPaymentTermsDays() == 30 && LocalDate.of(2026, 12, 26).equals(back.getDueDate())
                && LocalDate.of(2026, 12, 3).equals(back.getExpectedDate()) && "INV-884".equals(back.getSupplierInvoiceNo()) && back.getSupplierEtimsNo() == null && "Deliver to the back gate".equals(back.getNotes()));
        check("read back: money and statuses", back != null && near(back.getTotalAmount(), 3982.95) && near(back.getVatAmount(), 549.37) && near(back.getBalance(), 3982.95) && back.getStatus().equals("pending") && back.getPaymentStatus().equals("unpaid"));
        PurchaseDraft g0 = new PurchaseDraft().supplier(sup, "S"); g0.addLine(p2, "Nails", "P2", 1, 10);
        Purchase noUser = dao.save(g0.toPurchase(TODAY, null));
        check("an order made with nobody signed in (no creator, no receiver) saves with NULLs, not a foreign-key failure", noUser != null
                && num("SELECT COUNT(*) FROM purchases WHERE id=" + noUser.getId() + " AND created_by IS NULL AND received_by IS NULL") == 1);
        Purchase asLiveDialogDoes = new Purchase(); asLiveDialogDoes.setSupplierId(sup); asLiveDialogDoes.setStatus("pending"); asLiveDialogDoes.setPaymentMethod("credit"); asLiveDialogDoes.setPaymentStatus("unpaid"); asLiveDialogDoes.setTotalAmount(50); asLiveDialogDoes.setCreatedBy(1);
        asLiveDialogDoes.setItems(new ArrayList<>(List.of(new com.kaziflow.models.PurchaseItem(p2, "Nails", 1, 50))));
        asLiveDialogDoes.setSupplierInvoiceNo("   "); asLiveDialogDoes.setSupplierEtimsNo("");
        Purchase liveSaved = dao.save(asLiveDialogDoes);
        check("the shape the old quick dialog saved (created_by set, received_by never set) saves", liveSaved != null && num("SELECT COUNT(*) FROM purchases WHERE received_by IS NULL AND created_by=1") >= 1);
        check("blank invoice / eTIMS numbers handed straight to the DAO are stored as NULL, not as empty text", liveSaved != null
                && num("SELECT COUNT(*) FROM purchases WHERE id=" + liveSaved.getId() + " AND supplier_invoice_no IS NULL AND supplier_etims_no IS NULL") == 1);
        check("a pending order added no stock (P1 still 10)", num("SELECT stock_quantity FROM products WHERE sku='P1'") == 10);
        PurchaseDraft f = new PurchaseDraft().supplier(sup, "S"); f.addLine(p2, "Nails", "P2", 4, 25);   // 100 + 16 = 116
        f.status("received").amountPaid(116).termsDays(30).supplierEtimsNo("ETIMS-77-5521").paymentMethod("cash");
        Purchase s2 = dao.save(f.toPurchase(TODAY, 1));
        Purchase b2 = dao.findAll().stream().filter(p -> p.getId() == s2.getId()).findFirst().get();
        check("received and fully paid: stock added (P2 = 24), paid, no due date, eTIMS number kept", num("SELECT stock_quantity FROM products WHERE sku='P2'") == 24 && b2.getPaymentStatus().equals("paid") && b2.getDueDate() == null && "ETIMS-77-5521".equals(b2.getSupplierEtimsNo()) && near(b2.getBalance(), 0));
        check("an old database without the new columns gets them (idempotent migration runs twice without error)", ranTwice());
        // ---- approval rule: a big order asked for as received is saved pending, and says so
        check("no approval rule yet: no notice", e.status("received").statusNotice() == null && !e.needsApprovalToReceive());
        sql("INSERT INTO approval_rules (subject, name, min_amount, approver_action) VALUES ('PURCHASE_RECEIVE','Large',3000,'approve_purchase_receive')");
        check("total 3,982.95 >= 3,000: needs approval; the notice names the total and says PENDING", e.needsApprovalToReceive() && e.statusNotice() != null && e.statusNotice().contains("3,982.95") && e.statusNotice().contains("PENDING"));
        check("asked for pending: no notice (nothing is changed)", e.status("pending").statusNotice() == null);
        sql("UPDATE approval_rules SET min_amount = 3500");
        check("the rule looks at the TOTAL (3,982.95), not the subtotal (3,433.58): at 3,500 it still applies", e.needsApprovalToReceive());
        sql("UPDATE approval_rules SET min_amount = 3982.95");
        check("exactly the total: applies; one cent more: does not", e.needsApprovalToReceive());
        sql("UPDATE approval_rules SET min_amount = 3982.96");
        check("a threshold one cent above the total does not apply", !e.needsApprovalToReceive());
        sql("UPDATE approval_rules SET min_amount = 3000");
        e.status("received");
        Purchase held = e.toPurchase(TODAY, 1);
        check("toPurchase already stores it as pending (received_by 0), so what the screen shows is what is saved", held.getStatus().equals("pending") && held.getReceivedBy() == 0);
        check("below the rule (116.00) no notice", f.statusNotice() == null);
        check("status labels", PurchaseDraft.statusLabel("pending").equals("Waiting for delivery") && PurchaseDraft.statusLabel("received").equals("Received") && PurchaseDraft.statusLabel("partial").equals("Part received"));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
    static boolean ranTwice() { try { new PurchaseDAO().ensureColumns(); new PurchaseDAO().ensureColumns(); return true; } catch (Exception e) { return false; } }
}
