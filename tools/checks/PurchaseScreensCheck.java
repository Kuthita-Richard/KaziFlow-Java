// The finished purchasing screens: full order form (both modes), record-goods-received dialog, order desk, and the buttons in PurchasesView.
import com.kaziflow.dao.ProductDAO;
import com.kaziflow.dao.PurchaseDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.Product;
import com.kaziflow.models.Purchase;
import com.kaziflow.models.Supplier;
import com.kaziflow.models.User;
import com.kaziflow.services.*;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.views.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

public class PurchaseScreensCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static <T> T onFx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> { try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); } });
        return f.get(40, TimeUnit.SECONDS);
    }
    static Node find(Node n, String id) { if (id.equals(n.getId())) return n; if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) { Node r = find(c, id); if (r != null) return r; } return null; }
    static List<Node> all(Node n) { List<Node> out = new ArrayList<>(); walk(n, out); return out; }
    static void walk(Node n, List<Node> out) { out.add(n); if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) walk(c, out); }
    static boolean hasText(Node root, String frag) { return all(root).stream().anyMatch(n -> n instanceof Labeled l && l.getText() != null && l.getText().contains(frag)); }
    static String text(Node root, String id) { Node n = find(root, id); return n instanceof Labeled l ? l.getText() : null; }
    static boolean shown(Node n) { return n != null && n.isVisible() && n.isManaged(); }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static double num(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getDouble(1) : -1; } }
    static String str(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getString(1) : null; } }
    static double stock(String sku) throws Exception { return num("SELECT stock_quantity FROM products WHERE sku='" + sku + "'"); }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        Platform.startup(() -> {});
        VATConfig.getInstance().save(16, true);
        int adminU = (int) num("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        User u = new User(); u.setId(adminU); u.setName("Admin"); SessionManager.getInstance().login(u);
        sql("INSERT INTO suppliers (code,name,phone,email,payment_terms,outstanding_balance) VALUES ('SUP-1','Bamburi Dealers','0722 000111','sales@bamburi.test',30,5000),('SUP-2','Corner Shop',NULL,NULL,0,0)");
        sql("INSERT INTO products (sku, name, selling_price, cost_price, stock_quantity, status) VALUES ('P1','Cement 50kg',900,700,10,'active'),('P2','Nails 3in',150,100,20,'active')");
        List<Supplier> sups = new com.kaziflow.dao.SupplierDAO().findAll();
        Supplier s1 = sups.stream().filter(s -> s.getName().startsWith("Bamburi")).findFirst().get(), s2 = sups.stream().filter(s -> s.getName().startsWith("Corner")).findFirst().get();
        List<Product> prods = new ProductDAO().findAll();
        Product p1 = prods.stream().filter(p -> p.getSku().equals("P1")).findFirst().get(), p2 = prods.stream().filter(p -> p.getSku().equals("P2")).findFirst().get();
        PurchaseDAO pdao = new PurchaseDAO();

        // ================= the order desk on an EMPTY database =================
        int[] changed = {0};
        PurchaseOrderView desk = onFx(() -> new PurchaseOrderView(() -> changed[0]++));
        check("desk, nothing ordered yet: honest empty message, owed KES 0, 0 waiting", onFx(() -> find(desk, "pov-none") != null && desk.historyRows() == 0 && desk.owedText().equals("KES 0") && desk.waitingText().equals("0")));

        // ================= full order form, ORDER mode =================
        NewPurchaseView f = onFx(() -> new NewPurchaseView(NewPurchaseView.Mode.ORDER, null));
        Node root = f.getRoot();
        check("fresh form: title, empty lines message, save disabled, VAT box follows Settings (on)", onFx(() -> hasText(root, "New Purchase Order") && find(root, "po-empty") != null && ((Button) find(root, "po-save")).isDisabled() && ((CheckBox) find(root, "po-vat-applies")).isSelected()));
        check("ORDER mode shows the status choice and the expected-delivery date", onFx(() -> find(root, "po-status") != null && find(root, "po-delivery") != null));
        check("(status choices)", onFx(() -> ((ComboBox<?>) find(root, "po-status")).getItems().size() == 2 && ((ComboBox<?>) find(root, "po-status")).getItems().get(0).equals("Waiting for delivery")));
        onFx(() -> { f.chooseSupplier(s1); return null; });
        check("choosing a supplier fills the terms with ITS terms (30 days) and shows contact, terms and what we owe", onFx(() -> ((TextField) find(root, "po-terms")).getText().equals("30") && hasText(root, "0722 000111") && hasText(root, "Usual terms: 30 days") && text(root, "po-supplier-card").contains("We owe them: KES 5,000")));
        check("another supplier brings its own terms (0 days)", onFx(() -> { f.chooseSupplier(s2); return ((TextField) find(root, "po-terms")).getText().equals("0"); }));
        onFx(() -> { f.chooseSupplier(s1); return null; });
        check("add line P1: 3 x 1,111.11 -> subtotal 3,333.33, VAT 16% = 533.33, total 3,866.66", onFx(() -> f.addLine(p1, 3, 1111.11)) == null && onFx(() -> text(root, "po-subtotal").equals("KES 3,333.33") && text(root, "po-vat").equals("KES 533.33") && text(root, "po-total").equals("KES 3,866.66")));
        check("the line is shown with its total, save is enabled", onFx(() -> text(root, "po-line-total-0").equals("KES 3,333.33") && !((Button) find(root, "po-save")).isDisabled() && find(root, "po-empty") == null));
        check("change the quantity to 5: 5,555.55 / VAT 888.89 / total 6,444.44", onFx(() -> f.setQuantity(0, 5)) == null && onFx(() -> text(root, "po-subtotal").equals("KES 5,555.55") && text(root, "po-vat").equals("KES 888.89") && text(root, "po-total").equals("KES 6,444.44")));
        check("a bad quantity is refused and shown; totals unchanged", onFx(() -> f.setQuantity(0, 0)) != null && f.message() != null && onFx(() -> text(root, "po-total").equals("KES 6,444.44")));
        check("typing a new quantity in the line and pressing Enter changes it (2 -> 2,222.22; VAT 355.56; total 2,577.78)", onFx(() -> { TextField q = (TextField) find(root, "po-qty-0"); q.setText("2"); q.fireEvent(new javafx.event.ActionEvent()); return text(root, "po-total"); }).equals("KES 2,577.78"));
        onFx(() -> { ((CheckBox) find(root, "po-vat-applies")).fire(); return null; });
        check("VAT unticked (supplier not registered): VAT KES 0, total = subtotal 2,222.22", onFx(() -> text(root, "po-vat").equals("KES 0") && text(root, "po-total").equals("KES 2,222.22")));
        onFx(() -> { ((CheckBox) find(root, "po-vat-applies")).fire(); return null; });
        check("remove the line: back to the empty state and save disabled", onFx(() -> { f.removeLine(0); return find(root, "po-empty") != null && ((Button) find(root, "po-save")).isDisabled() && text(root, "po-total").equals("KES 0"); }));
        // product search and add through the controls
        onFx(() -> { ((TextField) find(root, "po-search")).setText("nails"); return null; });
        check("typing in the search narrows the product list (name or SKU)", onFx(() -> ((ComboBox<?>) find(root, "po-product")).getItems().size() == 1));
        onFx(() -> { ((TextField) find(root, "po-search")).setText("p1"); return null; });
        check("search by SKU", onFx(() -> ((ComboBox<?>) find(root, "po-product")).getItems().size() == 1));
        onFx(() -> { ((TextField) find(root, "po-search")).setText("NAILS"); return null; });
        check("search ignores capital letters", onFx(() -> ((ComboBox<?>) find(root, "po-product")).getItems().size() == 1));
        onFx(() -> { ((TextField) find(root, "po-search")).setText(""); return null; });
        check("empty search lists both products", onFx(() -> ((ComboBox<?>) find(root, "po-product")).getItems().size() == 2));
        @SuppressWarnings("unchecked") ComboBox<Product> pc = (ComboBox<Product>) onFx(() -> find(root, "po-product"));
        onFx(() -> { pc.getSelectionModel().select(0); pc.getOnAction().handle(new javafx.event.ActionEvent()); return null; });
        check("choosing a product fills the unit cost with its cost price", onFx(() -> ((TextField) find(root, "po-cost")).getText().equals(pc.getValue().getSku().equals("P1") ? "700" : "100")));
        onFx(() -> { pc.setValue(null); ((Button) find(root, "po-add")).fire(); return null; });
        check("the Add button with no product chosen says so and adds nothing", f.message() != null && f.message().contains("Choose a product") && f.draft().lines().isEmpty());
        onFx(() -> { pc.getSelectionModel().select(0); ((TextField) find(root, "po-qty")).setText("2"); ((TextField) find(root, "po-cost")).setText("xyz"); ((Button) find(root, "po-add")).fire(); return null; });
        check("the Add button with a cost that is not a number says so and adds nothing", f.message() != null && f.message().contains("unit cost") && f.draft().lines().isEmpty());
        onFx(() -> { ((TextField) find(root, "po-qty")).setText("abc"); ((Button) find(root, "po-add")).fire(); return null; });
        check("the Add button with a non-number quantity says so and adds nothing", f.message() != null && f.message().contains("quantity") && f.draft().lines().isEmpty());
        onFx(() -> { ((TextField) find(root, "po-qty")).setText("1,000"); ((TextField) find(root, "po-cost")).setText("1,250.50"); ((Button) find(root, "po-add")).fire(); return null; });
        check("typed amounts follow KES conventions: '1,000' x '1,250.50' is one line of 1,250,500.00", f.draft().lines().size() == 1 && f.draft().lines().get(0).quantity() == 1000 && f.draft().lines().get(0).unitCost() == 1250.50 && f.message() == null);
        onFx(() -> { f.removeLine(0); return null; });

        check("adding a line with quantity 0 straight through the form is refused and the reason shown", onFx(() -> f.addLine(p1, 0, 100)) != null && f.message() != null && f.message().contains("quantity") && f.draft().lines().isEmpty());
        VATConfig.getInstance().save(16, false);
        NewPurchaseView noVat = onFx(() -> new NewPurchaseView(NewPurchaseView.Mode.ORDER, null));
        onFx(() -> { noVat.addLine(p1, 1, 1000); return null; });
        check("with VAT switched off in Settings a new form starts with 'VAT applies' unticked and adds no VAT (total = 1,000)", onFx(() -> !((CheckBox) find(noVat.getRoot(), "po-vat-applies")).isSelected() && text(noVat.getRoot(), "po-vat").equals("KES 0") && text(noVat.getRoot(), "po-total").equals("KES 1,000")));
        VATConfig.getInstance().save(16, true);
        NewPurchaseView ghost = onFx(() -> new NewPurchaseView(NewPurchaseView.Mode.ORDER, null));
        Supplier nobody = new Supplier(); nobody.setId(987654); nobody.setName("Ghost Ltd");
        onFx(() -> { ghost.chooseSupplier(nobody); ghost.addLine(p1, 1, 100); return null; });
        check("a save the database refuses (unknown supplier) says nothing was recorded, and records nothing", onFx(() -> ghost.save()) == null && ghost.message() != null && ghost.message().contains("nothing was recorded") && num("SELECT COUNT(*) FROM purchases") == 0);

        NewPurchaseView noSup = onFx(() -> new NewPurchaseView(NewPurchaseView.Mode.ORDER, null));
        onFx(() -> { noSup.addLine(p1, 1, 100); return null; });
        check("products added but no supplier chosen: Save stays disabled", onFx(() -> ((Button) find(noSup.getRoot(), "po-save")).isDisabled()));
        // ---- validation on Save
        onFx(() -> { f.chooseSupplier(null); return null; });
        check("Save with no supplier and no products: refused, both problems named, nothing saved", onFx(() -> f.save()) == null && f.message().contains("supplier") && f.message().contains("product") && num("SELECT COUNT(*) FROM purchases") == 0);
        onFx(() -> { f.chooseSupplier(s1); f.addLine(p1, 3, 1111.11); ((TextField) find(root, "po-paid")).setText("abc"); return null; });
        check("a paid amount that is not a number is refused with a clear message", onFx(() -> f.save()) == null && f.message().contains("must be a number") && num("SELECT COUNT(*) FROM purchases") == 0);
        onFx(() -> { ((TextField) find(root, "po-paid")).setText(""); ((TextField) find(root, "po-terms")).setText("30 days"); return null; });
        check("terms that are not whole days are refused", onFx(() -> f.save()) == null && f.message().contains("whole number of days"));
        onFx(() -> { ((TextField) find(root, "po-terms")).setText("30"); ((TextField) find(root, "po-paid")).setText("9,999"); return null; });
        check("paying more than the total is refused naming both amounts", onFx(() -> f.save()) == null && f.message().contains("9,999") && f.message().contains("3,866.66"));
        onFx(() -> { ((TextField) find(root, "po-paid")).setText(""); return null; });

        // ---- a real save: order ahead
        List<String> notices = new ArrayList<>(); int[] saved1 = {0};
        String chosenMethod = onFx(() -> { @SuppressWarnings("unchecked") ComboBox<String> pm = (ComboBox<String>) find(root, "po-payment"); String other = pm.getItems().stream().filter(x -> !x.equals("credit")).findFirst().get(); pm.setValue(other); return other; });
        onFx(() -> { f.savedNotice = p -> notices.add(p.getPurchaseNumber()); ((DatePicker) find(root, "po-delivery")).setValue(LocalDate.now().plusDays(9)); ((TextField) find(root, "po-invoice")).setText(" INV-884 "); ((TextField) find(root, "po-etims")).setText(""); ((TextArea) find(root, "po-notes")).setText(" back gate "); return null; });
        Purchase saved = onFx(() -> f.save());
        check("save: an order for 3,866.66 is saved, the person is told, no error left", saved != null && notices.size() == 1 && notices.get(0).equals(saved.getPurchaseNumber()) && f.message() == null);
        Purchase back = pdao.findAll().stream().filter(p -> p.getId() == saved.getId()).findFirst().get();
        check("stored: pending, unpaid, total 3,866.66, VAT 533.33, terms 30, due = today + 30, expected delivery = today + 9 (a different date)", back.getStatus().equals("pending") && back.getPaymentStatus().equals("unpaid") && Math.abs(back.getTotalAmount() - 3866.66) < 1e-9 && Math.abs(back.getVatAmount() - 533.33) < 1e-9
                && back.getPaymentTermsDays() == 30 && LocalDate.now().plusDays(30).equals(back.getDueDate()) && LocalDate.now().plusDays(9).equals(back.getExpectedDate()));
        check("stored: invoice number trimmed, blank eTIMS number is none, notes trimmed", "INV-884".equals(back.getSupplierInvoiceNo()) && back.getSupplierEtimsNo() == null && "back gate".equals(back.getNotes()));
        check("an order made ahead adds no stock (P1 still 10)", stock("P1") == 10);
        check("the payment method that was chosen (not the default 'credit') is the one stored", chosenMethod != null && chosenMethod.equals(str("SELECT payment_method FROM purchases WHERE id=" + saved.getId())));
        check("the order records who made it (the signed-in user) and no receiver yet", num("SELECT created_by FROM purchases WHERE id=" + saved.getId()) == adminU && num("SELECT COUNT(*) FROM purchases WHERE id=" + saved.getId() + " AND received_by IS NULL") == 1);
        AuditLog.flush();
        check("saving wrote exactly one PURCHASE_ORDER_CREATED audit entry naming the order and its total", num("SELECT COUNT(*) FROM audit_log WHERE action='PURCHASE_ORDER_CREATED' AND module='purchases' AND record_id=" + saved.getId()
                + " AND description LIKE '%" + saved.getPurchaseNumber() + "%' AND description LIKE '%3866.66%'") == 1);

        // ---- held for approval
        sql("INSERT INTO approval_rules (subject, name, min_amount, approver_action) VALUES ('PURCHASE_RECEIVE','Large',3000,'approve_purchase_receive')");
        NewPurchaseView g = onFx(() -> new NewPurchaseView(NewPurchaseView.Mode.ORDER, null));
        Node groot = g.getRoot();
        onFx(() -> { g.chooseSupplier(s1); g.addLine(p1, 3, 1111.11); return null; });
        check("a big order asked for as 'pending' shows no notice", onFx(() -> !shown(find(groot, "po-notice")) && g.noticeText() == null));
        onFx(() -> { ((ComboBox<?>) find(groot, "po-status")).getSelectionModel().select(1); return null; });
        check("choosing 'Received — goods are here' for a big order shows the notice at once, naming the total and PENDING", onFx(() -> shown(find(groot, "po-notice")) && g.noticeText().contains("3,866.66") && g.noticeText().contains("PENDING")));
        List<String> asked = new ArrayList<>();
        onFx(() -> { g.confirmHeld = msg -> { asked.add(msg); return false; }; return null; });
        double before = num("SELECT COUNT(*) FROM purchases");
        check("Save, person declines the 'held for approval' question: nothing saved, no error shown", onFx(() -> g.save()) == null && asked.size() == 1 && num("SELECT COUNT(*) FROM purchases") == before && g.message() == null);
        onFx(() -> { g.confirmHeld = msg -> { asked.add(msg); return true; }; return null; });
        Purchase held = onFx(() -> g.save());
        check("Save, person agrees: saved as PENDING (not received), no stock added (P1 still 10), no receiver", held != null && "pending".equals(str("SELECT status FROM purchases WHERE id=" + held.getId())) && stock("P1") == 10 && num("SELECT COUNT(*) FROM purchases WHERE id=" + held.getId() + " AND received_by IS NULL") == 1);
        sql("DELETE FROM approval_rules");

        // ================= record goods received (the dialog, RECEIVED mode) =================
        int[] okCalls = {0};
        AddPurchaseDialog dlg = new AddPurchaseDialog(() -> okCalls[0]++);
        Dialog<ButtonType> d = onFx(dlg::dialog);
        NewPurchaseView r = dlg.form(); Node rroot = r.getRoot();
        check("the dialog is titled 'Record Goods Received' and holds the form in RECEIVED mode", d.getTitle().equals("Record Goods Received") && r.mode() == NewPurchaseView.Mode.RECEIVED && onFx(() -> hasText(rroot, "Record Goods Received") && text(rroot, "po-subtitle").contains("already here")));
        check("RECEIVED mode has no status choice and no expected-delivery date", onFx(() -> find(rroot, "po-status") == null && find(rroot, "po-delivery") == null));
        onFx(() -> { r.chooseSupplier(s2); r.addLine(p2, 4, 25); ((TextField) find(rroot, "po-paid")).setText("116"); ((TextField) find(rroot, "po-etims")).setText("ETIMS-77-5521"); return null; });
        check("4 x 25 = 100 + VAT 16 = 116; paid 116 -> nothing still to pay", onFx(() -> text(rroot, "po-total").equals("KES 116") && text(rroot, "po-balance").equals("KES 0")));
        r.savedNotice = p -> { };
        Purchase rec = onFx(() -> r.save());
        check("saved as received: stock added (P2 20 -> 24), paid, no due date (nothing owed), eTIMS number kept, the dialog's callback fired", rec != null && stock("P2") == 24
                && "received".equals(str("SELECT status FROM purchases WHERE id=" + rec.getId())) && "paid".equals(str("SELECT payment_status FROM purchases WHERE id=" + rec.getId())) && num("SELECT COUNT(*) FROM purchases WHERE id=" + rec.getId() + " AND due_date IS NULL") == 1
                && "ETIMS-77-5521".equals(str("SELECT supplier_etims_no FROM purchases WHERE id=" + rec.getId())) && okCalls[0] == 1);
        check("the receiver is the signed-in user", num("SELECT received_by FROM purchases WHERE id=" + rec.getId()) == adminU);

        sql("INSERT INTO purchases (purchase_number, supplier_id, total_amount, balance, status, payment_status, due_date) VALUES ('PO-SETTLED', " + s1.getId() + ", 10, 0, 'received', 'paid', '2030-01-01')");
        // ================= the desk after orders exist =================
        PurchaseOrderView desk2 = onFx(() -> new PurchaseOrderView(null));
        double orders = num("SELECT COUNT(*) FROM purchases"), waiting = num("SELECT COUNT(*) FROM purchases WHERE status != 'received'");
        check("desk: shows the orders, 'waiting for delivery' counts the unreceived ones, owed = unpaid balances", onFx(() -> desk2.historyRows() == (int) Math.min(15, orders) && desk2.waitingText().equals(String.valueOf((long) waiting)) && desk2.owedText().equals(PurchaseDraft.money(pdao.getTotalOutstanding()))));
        check("a row names the order, the supplier, the invoice number and when to pay", onFx(() -> hasText(desk2, saved.getPurchaseNumber()) && hasText(desk2, "Bamburi Dealers") && hasText(desk2, "invoice INV-884") && hasText(desk2, "pay by " + LocalDate.now().plusDays(30))));
        int settledId = (int) num("SELECT id FROM purchases WHERE purchase_number='PO-SETTLED'");
        check("an order that still has a due date but nothing left to pay does not say 'pay by'", onFx(() -> all(desk2).stream().filter(n -> n.getId() != null && n.getId().equals("pov-order-" + settledId)).findFirst().map(n -> !hasText(n, "pay by") && hasText(n, "PO-SETTLED")).orElse(false)));
        check("a received, fully paid order does not say 'pay by'", onFx(() -> all(desk2).stream().filter(n -> n.getId() != null && n.getId().equals("pov-order-" + rec.getId())).findFirst().map(n -> !hasText(n, "pay by")).orElse(false)));
        // saving through the desk's own form updates the list and starts a fresh form
        NewPurchaseView before2 = desk2.form();
        onFx(() -> { desk2.form().chooseSupplier(s1); desk2.form().addLine(p2, 2, 100); desk2.form().savedNotice = p -> { }; return desk2.form().save(); });
        check("saving through the desk: the list grows by one, the totals refresh, and the form starts afresh", onFx(() -> desk2.historyRows() == (int) Math.min(15, orders + 1) && desk2.form() != before2 && desk2.form().draft().lines().isEmpty() && desk2.owedText().equals(PurchaseDraft.money(pdao.getTotalOutstanding()))));
        int newest = (int) num("SELECT MAX(id) FROM purchases");
        check("the newest order is listed first even when several were saved within the same second", onFx(() -> all(desk2).stream().filter(n -> n.getId() != null && n.getId().startsWith("pov-order-")).map(Node::getId).findFirst().orElse("").equals("pov-order-" + newest)));
        int[] deskChanged = {0};
        PurchaseOrderView desk3 = onFx(() -> new PurchaseOrderView(() -> deskChanged[0]++));
        onFx(() -> { desk3.form().chooseSupplier(s1); desk3.form().addLine(p2, 1, 10); desk3.form().savedNotice = p -> { }; return desk3.form().save(); });
        check("the desk tells its host (the purchases list) when an order was saved", deskChanged[0] == 1);
        // limited to the most recent 15
        for (int i = 0; i < 20; i++) sql("INSERT INTO purchases (purchase_number, supplier_id, total_amount, balance, status) VALUES ('PO-X" + i + "', " + s1.getId() + ", 1, 1, 'pending')");
        check("the desk lists at most the 15 most recent orders", onFx(() -> { desk2.refreshHistory(); return desk2.historyRows() == 15; }));

        // ================= PurchasesView: the buttons, and the page opening and closing =================
        PurchasesView pv = onFx(PurchasesView::new);
        Node pvRoot = pv.getRoot();
        onFx(() -> { ((Button) all(pvRoot).stream().filter(n -> n instanceof Button b && "Purchase Orders".equals(b.getText())).findFirst().get()).fire(); return null; });
        boolean haveAll = onFx(() -> { Set<String> t = new HashSet<>(); for (Node n : all(pvRoot)) if (n instanceof Button b) t.add(b.getText()); return t.containsAll(Set.of("+ New Purchase Order", "📥 Record Goods Received", "⚡ Quick Order")); });
        check("Purchase Orders tab has: + New Purchase Order, 📥 Record Goods Received, ⚡ Quick Order", haveAll);
        onFx(() -> { ((Button) all(pvRoot).stream().filter(n -> n instanceof Button b && "+ New Purchase Order".equals(b.getText())).findFirst().get()).fire(); return null; });
        check("'+ New Purchase Order' opens the order desk page with a way back", onFx(() -> all(pvRoot).stream().anyMatch(n -> n instanceof Button b && "← Back to purchase orders".equals(b.getText())) && all(pvRoot).stream().noneMatch(n -> n instanceof Button b && "⚡ Quick Order".equals(b.getText()))));
        onFx(() -> { ((Button) all(pvRoot).stream().filter(n -> n instanceof Button b && "← Back to purchase orders".equals(b.getText())).findFirst().get()).fire(); return null; });
        check("Back returns to the purchase orders list", onFx(() -> all(pvRoot).stream().anyMatch(n -> n instanceof Button b && "⚡ Quick Order".equals(b.getText())) && all(pvRoot).stream().noneMatch(n -> n instanceof Button b && "← Back to purchase orders".equals(b.getText()))));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
