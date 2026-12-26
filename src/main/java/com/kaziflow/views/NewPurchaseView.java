package com.kaziflow.views;

import com.kaziflow.dao.PurchaseDAO;
import com.kaziflow.dao.ProductDAO;
import com.kaziflow.dao.SupplierDAO;
import com.kaziflow.models.Product;
import com.kaziflow.models.Purchase;
import com.kaziflow.models.Supplier;
import com.kaziflow.services.Approvals;
import com.kaziflow.services.AuditLog;
import com.kaziflow.services.PaymentMethods;
import com.kaziflow.services.PurchaseDraft;
import com.kaziflow.utils.Amounts;
import com.kaziflow.utils.PaymentMethodCombo;
import com.kaziflow.utils.SessionManager;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

/**
 * The full purchase order form. All the arithmetic, validation and rules live in {@link PurchaseDraft}; this screen collects
 * the fields, shows what the draft says, and saves through {@link PurchaseDAO}.
 *
 * <p>Two modes of the same form: {@link Mode#ORDER} (goods are ordered, not here yet: saved as "waiting for delivery", no stock
 * added; has an expected-delivery date) and {@link Mode#RECEIVED} (goods are already here: stock is added when saved). An
 * order big enough to need an approval to be received is saved as waiting even in received mode, and the person is told first.
 *
 * <p>The root is a plain VBox (no ScrollPane): the page that hosts it adds scrolling. Everything a person does is also a public
 * method, and every control has an id, so the checks drive the same code a click does.
 */
public class NewPurchaseView {

    public enum Mode { ORDER, RECEIVED }

    private final Mode mode;
    private final Runnable onSaved;
    private final PurchaseDraft draft = new PurchaseDraft();
    private final PurchaseDAO purchaseDAO = new PurchaseDAO();
    private final List<Product> allProducts = new ProductDAO().findAll();
    private final List<Supplier> suppliers = new SupplierDAO().findAll();
    private Supplier supplier;

    /** Asks whether to go ahead when the order will be held for approval; replaced by the checks. */
    public Function<String, Boolean> confirmHeld = msg -> {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, msg, ButtonType.OK, ButtonType.CANCEL);
        a.setHeaderText("Save as waiting for approval?");
        return a.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    };
    /** Tells the person the order was saved; replaced by the checks. */
    public java.util.function.Consumer<Purchase> savedNotice = p -> {
        javafx.stage.Stage st = com.kaziflow.utils.SceneManager.getInstance().getStage();
        if (st != null) com.kaziflow.utils.Toast.success(st, "Purchase order " + p.getPurchaseNumber() + " saved", PurchaseDraft.money(p.getTotalAmount()) + " · " + PurchaseDraft.statusLabel(p.getStatus()));
    };

    private final VBox root = new VBox(16);
    private final VBox linesBox = new VBox(6);
    private final Label message = new Label(), notice = new Label(), supplierInfo = new Label();
    private final Label subtotalL = new Label(), vatL = new Label(), totalL = new Label(), balanceL = new Label();
    private ComboBox<Supplier> supplierCombo;
    private ComboBox<Product> productCombo;
    private TextField productSearch, qtyField, costField, termsField, paidField, invoiceField, etimsField;
    private ComboBox<String> statusCombo, payCombo;
    private DatePicker deliveryPicker;
    private TextArea notesArea;
    private CheckBox vatBox;
    private Button saveBtn;

    public NewPurchaseView() { this(Mode.ORDER, null); }

    public NewPurchaseView(Runnable onSaved) { this(Mode.ORDER, onSaved); }

    public NewPurchaseView(Mode mode, Runnable onSaved) {
        this.mode = mode; this.onSaved = onSaved;
        root.setPadding(new Insets(20)); root.setStyle("-fx-background-color:-c-page;");
        VBox left = new VBox(16, supplierCard(), itemEntryCard(), itemsCard());
        VBox right = new VBox(16, summaryCard(), detailsCard());
        HBox.setHgrow(left, Priority.ALWAYS); right.setPrefWidth(340); right.setMinWidth(320);
        HBox cols = new HBox(16, left, right);
        message.setId("po-error"); message.setWrapText(true); message.setStyle("-fx-text-fill:-c-bad-ink;-fx-font-weight:bold;"); message.setManaged(false); message.setVisible(false);
        root.getChildren().addAll(header(), cols, message);
        refresh();
    }

    public VBox getRoot() { return root; }
    public PurchaseDraft draft() { return draft; }
    public Mode mode() { return mode; }
    public String message() { return message.isVisible() ? message.getText() : null; }
    public String noticeText() { return notice.isVisible() ? notice.getText() : null; }

    // ── what a person does (also the test API) ───────────────────────────────────────────────────────────────────

    public void chooseSupplier(Supplier s) {
        supplier = s; supplierCombo.setValue(s);
        if (s != null) {
            termsField.setText(String.valueOf(s.getPaymentTerms()));   // the supplier's usual terms, in days: a starting point, editable
            supplierInfo.setText((s.getPhone() == null ? "" : s.getPhone()) + (s.getEmail() == null || s.getEmail().isBlank() ? "" : "  ·  " + s.getEmail())
                    + "\nUsual terms: " + s.getPaymentTerms() + " days  ·  We owe them: " + PurchaseDraft.money(s.getOutstandingBalance()));
        } else supplierInfo.setText("No supplier selected");
        refresh();
    }

    /** @return null when added, else why not. */
    public String addLine(Product p, double qty, double unitCost) {
        String err = draft.addLine(p.getId(), p.getName(), p.getSku(), qty, unitCost);
        if (err != null) { say(err); return err; }
        say(null); refresh(); return null;
    }

    public String setQuantity(int index, double qty) {
        String err = draft.setQuantity(index, qty);
        if (err != null) say(err); else say(null);
        refresh(); return err;
    }

    public void removeLine(int index) { draft.removeLine(index); refresh(); }

    /** @return the saved purchase, or null (then {@link #message()} says why, unless the person declined the held-for-approval question). */
    public Purchase save() {
        String err = sync();
        if (err != null) { say(err); return null; }
        List<String> problems = draft.problems();
        if (!problems.isEmpty()) { say(String.join(" ", problems)); return null; }
        String held = draft.statusNotice();
        if (held != null && !confirmHeld.apply(held)) return null;
        Integer uid = null;
        try { uid = SessionManager.getInstance().getCurrentUser() == null ? null : SessionManager.getInstance().getCurrentUser().getId(); } catch (Exception ignored) { }
        Purchase saved = purchaseDAO.save(draft.toPurchase(LocalDate.now(), uid));
        if (saved == null) { say("The order could not be saved, so nothing was recorded."); return null; }
        AuditLog.logPurchaseOrder(saved.getId(), saved.getPurchaseNumber(), saved.getTotalAmount());
        say(null); savedNotice.accept(saved);
        if (onSaved != null) onSaved.run();
        return saved;
    }

    // ── fields -> draft ──────────────────────────────────────────────────────────────────────────────────────────

    /** Copies what is typed into the draft; @return a plain-words problem with the typing itself, or null. */
    String sync() {
        draft.supplier(supplier == null ? 0 : supplier.getId(), supplier == null ? null : supplier.getName());
        draft.status(mode == Mode.RECEIVED || statusCombo.getSelectionModel().getSelectedIndex() == 1 ? PurchaseDraft.RECEIVED : PurchaseDraft.PENDING);
        draft.paymentMethod(payCombo.getValue());
        draft.vatApplies(vatBox.isSelected());
        draft.notes(notesArea.getText()); draft.supplierInvoiceNo(invoiceField.getText()); draft.supplierEtimsNo(etimsField.getText());
        draft.expectedDate(mode == Mode.ORDER ? deliveryPicker.getValue() : null);
        String paid = paidField.getText() == null ? "" : paidField.getText().trim();
        if (paid.isEmpty()) draft.amountPaid(0);
        else { Double v = Amounts.parse(paid); if (v == null) return "The amount paid must be a number, for example 5000 or 5,000."; draft.amountPaid(v); }
        String t = termsField.getText() == null ? "" : termsField.getText().trim();
        if (t.isEmpty()) draft.termsDays(null);
        else { if (!t.matches("\\d{1,4}")) return "Payment terms are a whole number of days, for example 30."; draft.termsDays(Integer.parseInt(t)); }
        return null;
    }

    // ── drawing ──────────────────────────────────────────────────────────────────────────────────────────────────

    private void refresh() {
        sync();   // a typing problem is reported on Save; while typing the totals simply use what is valid so far
        linesBox.getChildren().clear();
        List<PurchaseDraft.Line> lines = draft.lines();
        if (lines.isEmpty()) { Label l = new Label("No products yet. Search above and add them."); l.setId("po-empty"); l.setStyle("-fx-text-fill:-c-faint;"); linesBox.getChildren().add(l); }
        for (int i = 0; i < lines.size(); i++) linesBox.getChildren().add(lineRow(i, lines.get(i)));
        subtotalL.setText(PurchaseDraft.money(draft.subtotal())); vatL.setText(PurchaseDraft.money(draft.vat()));
        totalL.setText(PurchaseDraft.money(draft.total())); balanceL.setText(PurchaseDraft.money(Math.max(0, draft.balance())));
        String n = draft.statusNotice();
        notice.setText(n == null ? "" : n); notice.setVisible(n != null); notice.setManaged(n != null);
        saveBtn.setDisable(supplier == null || lines.isEmpty());
    }

    private HBox lineRow(int i, PurchaseDraft.Line l) {
        Label name = new Label(l.name() + (l.sku() == null ? "" : "  [" + l.sku() + "]")); name.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-text;"); HBox.setHgrow(name, Priority.ALWAYS); name.setMaxWidth(Double.MAX_VALUE);
        TextField q = new TextField(trim(l.quantity())); q.setId("po-qty-" + i); q.setPrefWidth(70);
        q.setOnAction(e -> { Double v = Amounts.parse(q.getText()); if (v == null) say("The quantity must be a number."); else setQuantity(i, v); });
        Label cost = new Label("× " + PurchaseDraft.money(l.unitCost())); cost.setStyle("-fx-text-fill:-c-muted;"); cost.setMinWidth(130); cost.setAlignment(Pos.CENTER_RIGHT);
        Label tot = new Label(PurchaseDraft.money(l.total())); tot.setId("po-line-total-" + i); tot.setStyle("-fx-font-weight:bold;"); tot.setMinWidth(120); tot.setAlignment(Pos.CENTER_RIGHT);
        Button x = new Button("✕"); x.setId("po-remove-" + i); x.setStyle("-fx-text-fill:-c-bad-ink;-fx-background-color:transparent;"); x.setOnAction(e -> removeLine(i));
        HBox row = new HBox(10, name, q, cost, tot, x); row.setAlignment(Pos.CENTER_LEFT); row.setId("po-line-" + i);
        row.setStyle("-fx-background-color:-c-page;-fx-background-radius:8;-fx-padding:6 10;");
        return row;
    }

    private HBox header() {
        Label title = new Label(mode == Mode.RECEIVED ? "Record Goods Received" : "New Purchase Order"); title.setStyle("-fx-font-size:22px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        Label sub = new Label(mode == Mode.RECEIVED ? "Goods are already here: saving adds them to stock." : "Order ahead: stock is added when you receive the goods.");
        sub.setStyle("-fx-text-fill:-c-muted;"); sub.setId("po-subtitle");
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        saveBtn = new Button(mode == Mode.RECEIVED ? "✓ Save and add to stock" : "✓ Save Purchase Order"); saveBtn.setId("po-save");
        saveBtn.setStyle("-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;-fx-pref-height:38px;-fx-padding:0 18;");
        saveBtn.setOnAction(e -> save());
        HBox h = new HBox(12, new VBox(2, title, sub), sp, saveBtn); h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private VBox supplierCard() {
        supplierCombo = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(suppliers)); supplierCombo.setId("po-supplier");
        supplierCombo.setPromptText("Choose a supplier…"); supplierCombo.setPrefWidth(360);
        supplierCombo.setConverter(new StringConverter<>() { @Override public String toString(Supplier s) { return s == null ? "" : s.getName(); } @Override public Supplier fromString(String t) { return null; } });
        supplierCombo.setOnAction(e -> { if (supplierCombo.getValue() != supplier) chooseSupplier(supplierCombo.getValue()); });
        supplierInfo.setId("po-supplier-card"); supplierInfo.setText("No supplier selected"); supplierInfo.setStyle("-fx-text-fill:-c-muted;"); supplierInfo.setWrapText(true);
        return card("Supplier", supplierCombo, supplierInfo);
    }

    private VBox itemEntryCard() {
        productSearch = new TextField(); productSearch.setId("po-search"); productSearch.setPromptText("Search a product by name or SKU");
        productCombo = new ComboBox<>(); productCombo.setId("po-product"); productCombo.setPrefWidth(420); productCombo.setPromptText("Choose a product…");
        productCombo.setConverter(new StringConverter<>() { @Override public String toString(Product p) { return p == null ? "" : p.getName() + " [" + p.getSku() + "]"; } @Override public Product fromString(String t) { return null; } });
        filterProducts("");
        productSearch.textProperty().addListener((o, a, b) -> filterProducts(b));
        qtyField = new TextField("1"); qtyField.setId("po-qty"); qtyField.setPrefWidth(80);
        costField = new TextField("0"); costField.setId("po-cost"); costField.setPrefWidth(110); costField.setPromptText("Unit cost, no VAT");
        productCombo.setOnAction(e -> { Product p = productCombo.getValue(); if (p != null) costField.setText(trim(p.getCostPrice())); });
        Button add = new Button("+ Add to order"); add.setId("po-add"); add.setStyle("-fx-background-color:#0f766e;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;");
        add.setOnAction(e -> {
            Product p = productCombo.getValue(); Double q = Amounts.parse(qtyField.getText()), c = Amounts.parse(costField.getText());
            if (p == null) { say("Choose a product first."); return; }
            if (q == null) { say("The quantity must be a number."); return; }
            if (c == null) { say("The unit cost must be a number, for example 1250 or 1,250.50."); return; }
            if (addLine(p, q, c) == null) { productCombo.setValue(null); qtyField.setText("1"); costField.setText("0"); }
        });
        productCombo.setPrefWidth(300);
        Label qtyL = new Label("Qty"), costL = new Label("Cost");
        for (Label l : new Label[]{qtyL, costL}) l.setMinWidth(Region.USE_PREF_SIZE);
        add.setMinWidth(Region.USE_PREF_SIZE);
        HBox row = new HBox(10, productCombo, qtyL, qtyField, costL, costField, add); row.setAlignment(Pos.CENTER_LEFT);
        return card("Add products", productSearch, row);
    }

    private void filterProducts(String q) {
        String f = q == null ? "" : q.trim().toLowerCase();
        productCombo.getItems().setAll(allProducts.stream().filter(p -> f.isEmpty() || p.getName().toLowerCase().contains(f) || (p.getSku() != null && p.getSku().toLowerCase().contains(f))).limit(100).toList());
    }

    private VBox itemsCard() { return card("Order lines", linesBox); }

    private VBox summaryCard() {
        subtotalL.setId("po-subtotal"); vatL.setId("po-vat"); totalL.setId("po-total"); balanceL.setId("po-balance");
        totalL.setStyle("-fx-font-size:20px;-fx-font-weight:bold;-fx-text-fill:-c-primary-ink;");
        vatBox = new CheckBox("VAT applies to this order"); vatBox.setId("po-vat-applies"); vatBox.setSelected(draft.vatApplies());
        vatBox.setOnAction(e -> refresh());
        notice.setId("po-notice"); notice.setWrapText(true); notice.setStyle("-fx-text-fill:-c-warn-ink;-fx-background-color:-c-warn-soft;-fx-background-radius:8;-fx-padding:8 10;"); notice.setManaged(false); notice.setVisible(false);
        return card("Summary", line("Subtotal (no VAT)", subtotalL), vatBox, line("VAT", vatL), line("Total", totalL), line("Still to pay", balanceL), notice);
    }

    private VBox detailsCard() {
        statusCombo = new ComboBox<>(javafx.collections.FXCollections.observableArrayList("Waiting for delivery", "Received — goods are here")); statusCombo.setId("po-status"); statusCombo.getSelectionModel().selectFirst();
        statusCombo.valueProperty().addListener((o, a, b) -> refresh());   // the value, not a click: keyboard and code changes count too
        deliveryPicker = new DatePicker(); deliveryPicker.setId("po-delivery"); com.kaziflow.utils.DateRangePicker.dayFirst(deliveryPicker); deliveryPicker.setPromptText("Expected delivery date");
        termsField = new TextField(); termsField.setId("po-terms"); termsField.setPromptText("Days to pay, e.g. 30");
        payCombo = PaymentMethodCombo.create(PaymentMethods.Scope.PURCHASES, "credit"); payCombo.setId("po-payment");
        paidField = new TextField(); paidField.setId("po-paid"); paidField.setPromptText("Paid now (leave empty if none)");
        paidField.textProperty().addListener((o, a, b) -> refresh());
        termsField.textProperty().addListener((o, a, b) -> refresh());
        invoiceField = new TextField(); invoiceField.setId("po-invoice"); invoiceField.setPromptText("Supplier's invoice number");
        etimsField = new TextField(); etimsField.setId("po-etims"); etimsField.setPromptText("eTIMS invoice no. printed on it");
        notesArea = new TextArea(); notesArea.setId("po-notes"); notesArea.setPromptText("Notes"); notesArea.setPrefRowCount(3);
        VBox c = card("Details");
        if (mode == Mode.ORDER) { c.getChildren().addAll(new Label("Status"), statusCombo, new Label("Expected delivery"), deliveryPicker); }
        c.getChildren().addAll(new Label("Days allowed to pay"), termsField, new Label("How it is paid"), payCombo, new Label("Paid so far (KES)"), paidField,
                new Label("Supplier's invoice number"), invoiceField, new Label("Supplier's eTIMS number"), etimsField, new Label("Notes"), notesArea);
        return c;
    }

    // ── small helpers ────────────────────────────────────────────────────────────────────────────────────────────

    private void say(String s) { message.setText(s == null ? "" : s); message.setVisible(s != null); message.setManaged(s != null); }
    private static HBox line(String k, Label v) { Label l = new Label(k); l.setStyle("-fx-text-fill:-c-muted;"); Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS); return new HBox(8, l, sp, v); }
    private static VBox card(String title, javafx.scene.Node... nodes) {
        Label t = new Label(title); t.setStyle("-fx-font-size:15px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        VBox b = new VBox(8, t); b.getChildren().addAll(nodes); b.setPadding(new Insets(16));
        b.setStyle("-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;");
        return b;
    }
    private static String trim(double d) { return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d); }
}
