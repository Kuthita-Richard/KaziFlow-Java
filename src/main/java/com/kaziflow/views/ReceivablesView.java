package com.kaziflow.views;

import com.kaziflow.services.PaymentMethods;
import com.kaziflow.services.PermissionService;
import com.kaziflow.services.Receivables;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

/** Who owes what and for how long, money received, and reversals. All rules live in {@link Receivables}. */
public class ReceivablesView {
    private final VBox root = new VBox(10);
    private final VBox content = new VBox(8);
    private final DatePicker asAt = new DatePicker(LocalDate.now());
    private final Label message = new Label();

    /** Asks why a receipt is reversed; null = leave it. Replaced by the checks. */
    public Function<Receivables.Receipt, String> askReason = r -> {
        TextInputDialog d = new TextInputDialog();
        d.setTitle("Reverse receipt");
        d.setHeaderText("Why is " + r.number() + " reversed?");
        return d.showAndWait().orElse(null);
    };

    public ReceivablesView() {
        Receivables.ensureTables();
        root.setPadding(new Insets(16));
        root.setStyle("-fx-background-color:-c-page;");
        message.setId("ar-message");
        message.setWrapText(true);
        asAt.setId("ar-asat");
        asAt.valueProperty().addListener((o, a, b) -> { if (b != null) refresh(); });
        Button receive = button("ar-receive", "Receive payment", () -> receiveDialog().showAndWait());
        receive.setStyle("-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;");
        receive.setDisable(!PermissionService.getInstance().canPerform(Receivables.RECEIVE));
        Button settings = button("ar-settings", "Credit settings", () -> settingsDialog().showAndWait());
        settings.setDisable(!PermissionService.getInstance().canPerform(Receivables.REVERSE));
        Button limits = button("ar-limits", "Customer limits", () -> limitDialog().showAndWait());
        limits.setDisable(!PermissionService.getInstance().canPerform(Receivables.OVERRIDE));
        com.kaziflow.utils.WrapRow bar = new com.kaziflow.utils.WrapRow(8, new Label("Owed as at"), asAt, receive, limits, settings);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background:-c-page;-fx-background-color:-c-page;");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        root.getChildren().addAll(bar, message, scroll);
        refresh();
    }

    public VBox getRoot() { return root; }
    public String messageText() { return message.getText(); }

    private static Button button(String id, String text, Runnable action) {
        Button b = new Button(text);
        b.setId(id);
        b.setOnAction(e -> action.run());
        return b;
    }

    private static String money(long cents) { return String.format(java.util.Locale.ROOT, "%,.2f", cents / 100.0); }

    private void say(String error, String ok) {
        message.setText(error != null ? error : ok == null ? "" : ok);
        message.setStyle("-fx-font-weight:bold;-fx-text-fill:" + (error != null ? "-c-bad-ink" : "-c-ok-ink") + ";");
    }

    private static Label cell(String text, boolean bold, boolean right) {
        Label l = new Label(text);
        l.setStyle("-fx-text-fill:-c-text;" + (bold ? "-fx-font-weight:bold;" : ""));
        l.setMinWidth(Region.USE_PREF_SIZE);
        GridPane.setHalignment(l, right ? javafx.geometry.HPos.RIGHT : javafx.geometry.HPos.LEFT);
        return l;
    }

    private static GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(18);
        g.setVgap(6);
        g.setStyle("-fx-background-color:-c-card;-fx-background-radius:10;-fx-padding:14;");
        return g;
    }

    public void refresh() {
        LocalDate day = asAt.getValue();
        Receivables.Ageing a = Receivables.ageing(day);
        content.getChildren().clear();
        GridPane table = grid();
        table.setId("ar-ageing");
        table.add(cell("Customer", true, false), 0, 0);
        for (int i = 0; i < a.labels().size(); i++) table.add(cell(a.labels().get(i), true, true), i + 1, 0);
        table.add(cell("Total", true, true), a.labels().size() + 1, 0);
        int row = 1;
        for (Receivables.Row r : a.rows()) {
            table.add(cell(r.customer(), false, false), 0, row);
            for (int i = 0; i < r.buckets().length; i++) table.add(cell(money(r.buckets()[i]), false, true), i + 1, row);
            table.add(cell(money(r.total()), true, true), r.buckets().length + 1, row++);
        }
        table.add(cell("All customers", true, false), 0, row);
        for (int i = 0; i < a.totals().length; i++) table.add(cell(money(a.totals()[i]), true, true), i + 1, row);
        table.add(cell(money(a.total()), true, true), a.totals().length + 1, row);
        ScrollPane wide = new ScrollPane(table);
        wide.setFitToHeight(true);
        wide.setStyle("-fx-background:-c-page;-fx-background-color:-c-page;");
        wide.setMinHeight(Region.USE_PREF_SIZE);
        content.getChildren().add(a.rows().isEmpty() ? cell("Nobody owes anything at this date.", false, false) : wide);

        content.getChildren().add(cell("Recent receipts", true, false));
        List<Receivables.Receipt> receipts = Receivables.receipts(50);
        if (receipts.isEmpty()) content.getChildren().add(cell("No payments received yet.", false, false));
        boolean mayReverse = PermissionService.getInstance().canPerform(Receivables.REVERSE);
        for (Receivables.Receipt r : receipts) {
            Label text = new Label(r.number() + " · " + r.receivedOn() + " · " + r.customer() + " · " + money(r.amount())
                    + (r.amount() > r.allocated() ? " · " + money(r.amount() - r.allocated()) + " held as credit" : "")
                    + (r.reversed() ? " · REVERSED: " + r.reversalReason() : ""));
            text.setWrapText(true);
            text.setStyle("-fx-text-fill:" + (r.reversed() ? "-c-muted" : "-c-text") + ";");
            HBox line = new HBox(8, text);
            line.setStyle("-fx-background-color:-c-card;-fx-background-radius:8;-fx-padding:8 12;");
            line.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            HBox.setHgrow(text, Priority.ALWAYS);
            text.setMaxWidth(Double.MAX_VALUE);
            if (!r.reversed() && mayReverse) line.getChildren().add(button("ar-reverse-" + r.id(), "Reverse", () -> {
                String reason = askReason.apply(r);
                if (reason == null) return;
                String error = Receivables.reverse(r.id(), reason);
                refresh();
                say(error, r.number() + " reversed.");
            }));
            content.getChildren().add(line);
        }
    }

    /** A dialog that stays open while the action reports an error. */
    private Dialog<ButtonType> form(String title, String ok, GridPane body, java.util.function.Supplier<String> action) {
        Label error = new Label();
        error.setId("ar-form-error");
        error.setWrapText(true);
        error.setStyle("-fx-text-fill:-c-bad-ink;-fx-font-weight:bold;");
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(title);
        d.setResizable(true);
        VBox box = new VBox(10, body, error);
        box.setPrefWidth(420);
        d.getDialogPane().setContent(box);
        ButtonType go = new ButtonType(ok, ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(go, ButtonType.CANCEL);
        d.getDialogPane().lookupButton(go).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            String problem = action.get();
            if (problem != null) { error.setText(problem); e.consume(); }
        });
        return d;
    }

    public Dialog<ButtonType> receiveDialog() {
        ComboBox<Receivables.Row> customer = new ComboBox<>();
        customer.setId("ar-customer");
        customer.getItems().setAll(Receivables.ageing(LocalDate.now()).rows());
        customer.setConverter(new StringConverter<>() {
            public String toString(Receivables.Row r) { return r == null ? "" : r.customer() + " (owes " + money(r.total()) + ")"; }
            public Receivables.Row fromString(String s) { return null; }
        });
        customer.setPromptText(customer.getItems().isEmpty() ? "Nobody owes anything" : "Choose a customer");
        ComboBox<PaymentMethods.Method> method = new ComboBox<>();
        method.setId("ar-method");
        PaymentMethods.list(PaymentMethods.Scope.SALES, true).stream().filter(m -> m.kind() != PaymentMethods.Kind.CREDIT).forEach(method.getItems()::add);
        method.setConverter(new StringConverter<>() {
            public String toString(PaymentMethods.Method m) { return m == null ? "" : m.label(); }
            public PaymentMethods.Method fromString(String s) { return null; }
        });
        method.getSelectionModel().selectFirst();
        TextField amount = new TextField(), reference = new TextField();
        amount.setId("ar-amount");
        reference.setId("ar-reference");
        DatePicker on = new DatePicker(LocalDate.now());
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        g.addRow(0, new Label("Customer"), customer);
        g.addRow(1, new Label("Amount"), amount);
        g.addRow(2, new Label("Paid by"), method);
        g.addRow(3, new Label("Reference"), reference);
        g.addRow(4, new Label("Date"), on);
        g.add(new Label("The oldest debt is paid first."), 1, 5);
        return form("Receive payment", "Save", g, () -> {
            if (customer.getValue() == null) return "Choose a customer.";
            if (method.getValue() == null) return "Choose how the money was paid.";
            long cents;
            try { cents = new java.math.BigDecimal(amount.getText().replace(",", "").trim()).movePointRight(2).longValueExact(); }
            catch (NumberFormatException | ArithmeticException e) { return "Enter the amount in figures, with at most two decimals."; }
            Receivables.Received r = Receivables.receive(customer.getValue().customerKey(), cents, method.getValue().code(), reference.getText(), on.getValue(), null);
            if (!r.ok()) return r.error();
            refresh();
            say(null, r.receiptNumber() + " saved." + (r.unallocated() > 0 ? " " + money(r.unallocated()) + " is held as the customer's credit." : ""));
            return null;
        });
    }

    public Dialog<ButtonType> limitDialog() {
        ComboBox<String[]> customer = new ComboBox<>();
        customer.setId("ar-limit-customer");
        customer.getItems().setAll(new com.kaziflow.dao.CustomerDAO().findAll());
        customer.setConverter(new StringConverter<>() {
            public String toString(String[] c) { return c == null ? "" : c[1]; }
            public String[] fromString(String s) { return null; }
        });
        TextField limit = new TextField(), terms = new TextField();
        limit.setId("ar-limit");
        terms.setId("ar-limit-terms");
        limit.setPromptText("blank = no limit, 0 = no credit");
        terms.setPromptText("blank = " + Receivables.termsDays() + " days");
        customer.valueProperty().addListener((o, a, c) -> {
            if (c == null) return;
            var p = Receivables.position(Integer.parseInt(c[0]));
            limit.setText(p.limit() == null ? "" : java.math.BigDecimal.valueOf(p.limit(), 2).toPlainString());
            terms.setText(p.terms() == Receivables.termsDays() ? "" : String.valueOf(p.terms()));
        });
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        g.addRow(0, new Label("Customer"), customer);
        g.addRow(1, new Label("Credit limit"), limit);
        g.addRow(2, new Label("Days to pay"), terms);
        return form("Customer credit", "Save", g, () -> {
            if (customer.getValue() == null) return "Choose a customer.";
            String error = Receivables.saveCustomerCredit(Integer.parseInt(customer.getValue()[0]), limit.getText(), terms.getText());
            if (error == null) say(null, "Saved for " + customer.getValue()[1] + ".");
            return error;
        });
    }

    public Dialog<ButtonType> settingsDialog() {
        TextField terms = new TextField(String.valueOf(Receivables.termsDays())), bands = new TextField(Receivables.bucketText());
        terms.setId("ar-terms");
        bands.setId("ar-bands");
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        g.addRow(0, new Label("Days to pay when no due date is given"), terms);
        g.addRow(1, new Label("Overdue bands (days)"), bands);
        CheckBox block = new CheckBox("Stop new credit while a customer has something overdue");
        block.setId("ar-block");
        block.setSelected(Receivables.blocksOverdue());
        g.add(block, 0, 2, 2, 1);
        return form("Credit settings", "Save", g, () -> {
            String error = Receivables.saveSettings(terms.getText(), bands.getText());
            if (error == null) error = Receivables.saveBlockOverdue(block.isSelected());
            if (error == null) { refresh(); say(null, "Saved."); }
            return error;
        });
    }
}
