package com.kaziflow.views;

import com.kaziflow.dao.PurchaseDAO;
import com.kaziflow.models.Purchase;
import com.kaziflow.services.PurchaseDraft;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.*;

import java.util.List;

/**
 * The purchase order desk: what we owe suppliers and how many orders are still waiting for delivery, the full order form
 * ({@link NewPurchaseView}) and the most recent orders underneath, so a buyer sees what is already ordered before ordering again.
 * After an order is saved the form starts afresh and the list and totals update.
 */
public class PurchaseOrderView extends VBox {
    public static final int RECENT = 15;

    private final PurchaseDAO purchaseDAO = new PurchaseDAO();
    private final Runnable onChange;
    private final VBox formHolder = new VBox();
    private final VBox history = new VBox(6);
    private final Label owed = new Label(), waiting = new Label();
    private NewPurchaseView form;

    public PurchaseOrderView() { this(null); }

    public PurchaseOrderView(Runnable onChange) {
        super(16);
        this.onChange = onChange;
        setStyle("-fx-background-color:-c-page;"); setPadding(new Insets(0));
        owed.setId("pov-owed"); waiting.setId("pov-waiting");
        for (Label l : new Label[]{owed, waiting}) l.setStyle("-fx-font-size:15px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        Label owedCap = new Label("We owe suppliers"), waitCap = new Label("Orders waiting for delivery");
        owedCap.setStyle("-fx-text-fill:-c-muted;"); waitCap.setStyle("-fx-text-fill:-c-muted;");
        HBox chips = new HBox(16, chip(owedCap, owed), chip(waitCap, waiting)); chips.setPadding(new Insets(16, 20, 0, 20));
        Label h = new Label("Recent purchase orders"); h.setStyle("-fx-font-size:15px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        VBox histCard = new VBox(8, h, history); histCard.setPadding(new Insets(16));
        histCard.setStyle("-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;");
        VBox.setMargin(histCard, new Insets(0, 20, 20, 20));
        getChildren().addAll(chips, formHolder, histCard);
        newForm(); refreshHistory();
    }

    private static VBox chip(Label cap, Label value) {
        VBox b = new VBox(2, cap, value); b.setPadding(new Insets(12, 18, 12, 18));
        b.setStyle("-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;"); return b;
    }

    private void newForm() {
        form = new NewPurchaseView(NewPurchaseView.Mode.ORDER, () -> { refreshHistory(); newForm(); if (onChange != null) onChange.run(); });
        formHolder.getChildren().setAll(form.getRoot());
    }

    /** The page itself (every screen exposes its root; the empty-database smoke check builds each one through it). */
    public VBox getRoot() { return this; }

    /** The form currently on the page. */
    public NewPurchaseView form() { return form; }

    public final int historyRows() { return (int) history.getChildren().stream().filter(n -> n.getId() != null && n.getId().startsWith("pov-order-")).count(); }
    public final String owedText() { return owed.getText(); }
    public final String waitingText() { return waiting.getText(); }

    public final void refreshHistory() {
        history.getChildren().clear();
        List<Purchase> all = purchaseDAO.findAll();
        Double outstanding = purchaseDAO.getTotalOutstanding();
        owed.setText(PurchaseDraft.money(outstanding == null ? 0 : outstanding));
        waiting.setText(String.valueOf(all.stream().filter(p -> !"received".equals(p.getStatus())).count()));
        if (all.isEmpty()) { Label l = new Label("No purchase orders yet."); l.setId("pov-none"); l.setStyle("-fx-text-fill:-c-faint;"); history.getChildren().add(l); return; }
        for (Purchase p : all.stream().limit(RECENT).toList()) history.getChildren().add(row(p));
    }

    private HBox row(Purchase p) {
        Label num = new Label(p.getPurchaseNumber()); num.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-text;"); num.setMinWidth(Region.USE_PREF_SIZE);
        String detail = (p.getSupplierName() == null ? "" : p.getSupplierName()) + (p.getSupplierInvoiceNo() == null ? "" : "  ·  invoice " + p.getSupplierInvoiceNo())
                + (p.getDueDate() != null && p.getBalance() > 0 ? "  ·  pay by " + p.getDueDate() : "");
        Label d = new Label(detail); d.setStyle("-fx-text-fill:-c-muted;-fx-font-size:11px;"); d.setWrapText(true);
        VBox text = new VBox(2, num, d); HBox.setHgrow(text, Priority.ALWAYS); text.setMinWidth(0);
        Label total = new Label(PurchaseDraft.money(p.getTotalAmount())); total.setStyle("-fx-font-weight:bold;"); total.setMinWidth(Region.USE_PREF_SIZE);
        Label st = new Label(PurchaseDraft.statusLabel(p.getStatus()) + " · " + p.getPaymentStatus()); st.setMinWidth(Region.USE_PREF_SIZE);
        st.setStyle("-fx-text-fill:" + ("received".equals(p.getStatus()) ? "-c-ok-ink" : "-c-warn-ink") + ";-fx-font-weight:bold;");
        HBox r = new HBox(14, text, total, st); r.setAlignment(Pos.CENTER_LEFT); r.setId("pov-order-" + p.getId());
        r.setStyle("-fx-background-color:-c-page;-fx-background-radius:8;-fx-padding:8 12;");
        return r;
    }
}
