package com.kaziflow.views;

import com.kaziflow.dao.ExpenseDAO;
import com.kaziflow.models.Expense;
import com.kaziflow.utils.KESFormatter;
import com.kaziflow.utils.SessionManager;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

public class ExpenseView {

    private VBox root;
    private TableView<Expense> table;
    private ObservableList<Expense> data = FXCollections.observableArrayList();
    private final ExpenseDAO expenseDAO = new ExpenseDAO();
    private Label monthTotalLabel, totalLabel, topCatLabel, avgLabel;
    private VBox breakdownCard;
    private java.util.Map<Integer, Integer> fileCounts = new java.util.HashMap<>();

    private static final String[] CATEGORIES = {
        "Rent & Utilities", "Payroll & Salaries", "Transport & Logistics",
        "Office Supplies", "Marketing & Advertising", "Maintenance & Repairs",
        "Loan Repayment", "Insurance", "Tax & Licenses", "Miscellaneous"
    };

    public ExpenseView() { buildUI(); }
    public VBox getRoot() { return root; }

    private void buildUI() {
        root = new VBox(0);
        root.setStyle("-fx-background-color: -c-page;");
        root.getChildren().addAll(buildTopBar(), buildContent());
        loadData();
    }

    private HBox buildTopBar() {
        HBox bar = new HBox(); bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(16, 24, 16, 24));
        bar.setStyle("-fx-background-color: -c-card; -fx-border-color: transparent transparent -c-line transparent; -fx-border-width: 0 0 1 0;");

        VBox titleBox = new VBox(2);
        Label title = new Label("Expense Management"); title.setStyle("-fx-font-size: 22px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
        Label bc = new Label("Finance › Expenses"); bc.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;");
        titleBox.getChildren().addAll(title, bc);

        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);

        Button addBtn = new Button("+ Record Expense");
        addBtn.setStyle("-fx-background-color: #1b5fd1; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 8; -fx-pref-height: 38px; -fx-padding: 0 18; -fx-cursor: hand; -fx-font-size: 13px;");
        addBtn.setOnAction(e -> showAddDialog());

        bar.getChildren().addAll(titleBox, sp, addBtn);
        return bar;
    }

    private VBox buildContent() {
        VBox content = new VBox(20);
        content.setPadding(new Insets(24));

        // Stats
        HBox statsRow = new HBox(16);
        monthTotalLabel = new Label("KES 0");
        totalLabel      = new Label("KES 0");

        statsRow.getChildren().addAll(
            statCard("This Month", monthTotalLabel, "Current month expenses", "-c-bad-ink"),
            statCard("Total Expenses", totalLabel, "All time", "-c-text"),
            statCard("Top Category", topCatLabel = new Label("—"), "Highest spend", "-c-warn-ink"),
            statCard("Avg per Month", avgLabel = new Label("—"), "Last 12 months", "-c-violet-ink")
        );
        for (var c : statsRow.getChildren()) HBox.setHgrow((Region)c, Priority.ALWAYS);

        // Category breakdown
        HBox mainRow = new HBox(20);

        VBox tableSection = new VBox(16);
        HBox.setHgrow(tableSection, Priority.ALWAYS);

        // Filter bar
        HBox filterBar = new HBox(10); filterBar.setAlignment(Pos.CENTER_LEFT);
        TextField search = new TextField();
        search.setPromptText("Search expenses...");
        search.getStyleClass().add("search-box");
        search.setPrefWidth(260);
        search.textProperty().addListener((obs, o, v) -> {
            if (v.isBlank()) loadData();
            else data.setAll(expenseDAO.findAll().stream()
                .filter(ex -> ex.getDescription().toLowerCase().contains(v.toLowerCase()) ||
                             (ex.getCategory() != null && ex.getCategory().toLowerCase().contains(v.toLowerCase())))
                .toList());
        });

        ComboBox<String> catFilter = new ComboBox<>();
        catFilter.getItems().add("All Categories");
        catFilter.getItems().addAll(CATEGORIES);
        catFilter.setValue("All Categories"); catFilter.setPrefHeight(36);

        ComboBox<String> monthFilter = new ComboBox<>();
        monthFilter.getItems().addAll("All Time", "This Month", "Last Month", "This Quarter");
        monthFilter.setValue("All Time"); monthFilter.setPrefHeight(36);

        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);

        Button exportBtn = new Button("⬇ Export");
        exportBtn.setStyle("-fx-background-color: -c-card; -fx-border-color: -c-line; -fx-border-radius: 6; -fx-background-radius: 6; -fx-pref-height: 36px; -fx-padding: 0 14; -fx-cursor: hand; -fx-font-size: 13px;");
        exportBtn.setOnAction(e -> new com.kaziflow.services.ReportExportService().exportCSV(com.kaziflow.services.ReportExportService.ReportType.EXPENSES));

        filterBar.getChildren().addAll(search, catFilter, monthFilter, sp, exportBtn);

        // Table
        VBox tableCard = new VBox(0);
        tableCard.setStyle("-fx-background-color: -c-card; -fx-background-radius: 12; -fx-border-color: -c-line; -fx-border-radius: 12; -fx-border-width: 1;");
        table = buildTable();
        tableCard.getChildren().add(table);

        tableSection.getChildren().addAll(filterBar, tableCard);

        // Right: category breakdown
        VBox breakdown = buildBreakdownPanel();
        breakdown.setPrefWidth(280);

        mainRow.getChildren().addAll(tableSection, breakdown);
        content.getChildren().addAll(statsRow, mainRow);
        return content;
    }

    @SuppressWarnings("unchecked")
    private TableView<Expense> buildTable() {
        TableView<Expense> tv = new TableView<>();
        tv.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        tv.setPrefHeight(460);
        tv.setStyle("-fx-background-color: -c-card;");

        TableColumn<Expense,String> descCol = new TableColumn<>("DESCRIPTION");
        descCol.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().getDescription()));
        descCol.setPrefWidth(220);

        TableColumn<Expense,String> catCol = new TableColumn<>("CATEGORY");
        catCol.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().getCategory()));
        catCol.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(String cat, boolean empty) {
                super.updateItem(cat, empty);
                if (empty || cat == null) { setGraphic(null); return; }
                Label badge = new Label(cat);
                badge.setStyle("-fx-background-color: -c-hover; -fx-text-fill: -c-text2; -fx-font-size: 11px; -fx-background-radius: 20; -fx-padding: 3 10;");
                setGraphic(badge); setText(null);
            }
        }); catCol.setPrefWidth(170);

        TableColumn<Expense,String> amtCol = new TableColumn<>("AMOUNT");
        amtCol.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(KESFormatter.format(d.getValue().getAmount())));
        amtCol.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null) { setText(null); return; }
                Label l = new Label(v); l.setStyle("-fx-font-weight: bold; -fx-text-fill: -c-bad-ink;");
                setGraphic(l); setText(null);
            }
        }); amtCol.setPrefWidth(130);

        TableColumn<Expense,String> payCol = new TableColumn<>("PAYMENT");
        payCol.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
            d.getValue().getPaymentMethod() != null ? d.getValue().getPaymentMethod().toUpperCase() : "CASH"));
        payCol.setPrefWidth(90);

        TableColumn<Expense,String> rcptCol = new TableColumn<>("RECEIPT #");
        rcptCol.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
            d.getValue().getReceiptNumber() != null ? d.getValue().getReceiptNumber() : "—"));
        rcptCol.setPrefWidth(100);

        TableColumn<Expense,String> dateCol = new TableColumn<>("DATE");
        dateCol.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
            d.getValue().getExpenseDate() != null ? d.getValue().getExpenseDate().format(DateTimeFormatter.ofPattern("dd MMM yyyy")) : "—"));
        dateCol.setPrefWidth(110);

        TableColumn<Expense,Void> filesCol = new TableColumn<>("FILES"); filesCol.setPrefWidth(80);
        filesCol.setCellFactory(c -> new TableCell<>() {
            private final Button b = new Button();
            {
                b.setStyle("-fx-background-color: transparent; -fx-text-fill: -c-primary-ink; -fx-cursor: hand; -fx-border-color: transparent;");
                b.setOnAction(e -> {
                    Expense exp = getTableView().getItems().get(getIndex());
                    com.kaziflow.views.AttachmentsPanel.show(com.kaziflow.services.Attachments.Target.EXPENSE, exp.getId(), exp.getDescription(), () -> loadData());
                });
            }
            @Override protected void updateItem(Void v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) { setGraphic(null); return; }
                int n = fileCounts.getOrDefault(getTableView().getItems().get(getIndex()).getId(), 0);
                b.setText(n == 0 ? "📎" : "📎 " + n);
                setGraphic(b);
            }
        });

        TableColumn<Expense,Void> actCol = new TableColumn<>(""); actCol.setPrefWidth(50);
        actCol.setCellFactory(c -> new TableCell<>() {
            private final Button delBtn = new Button("🗑");
            {
                delBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: -c-bad-ink; -fx-cursor: hand; -fx-border-color: transparent; -fx-font-size: 13px;");
                delBtn.setOnAction(e -> {
                    Expense exp = getTableView().getItems().get(getIndex());
                    Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, "Delete this expense?", ButtonType.YES, ButtonType.NO);
                    com.kaziflow.utils.DialogUtils.makeResizable(confirm);
                    confirm.setHeaderText(null);
                    confirm.showAndWait().ifPresent(btn -> { if (btn == ButtonType.YES) { expenseDAO.delete(exp.getId()); loadData(); } });
                });
            }
            @Override protected void updateItem(Void v, boolean empty) { super.updateItem(v,empty); setGraphic(empty?null:delBtn); }
        });

        tv.getColumns().addAll(descCol, catCol, amtCol, payCol, rcptCol, dateCol, filesCol, actCol);
        tv.setItems(data);
        return tv;
    }

    private VBox buildBreakdownPanel() {
        VBox panel = new VBox(16);

        VBox card = new VBox(12);
        card.setStyle("-fx-background-color: -c-card; -fx-background-radius: 12; -fx-border-color: -c-line; -fx-border-radius: 12; -fx-border-width: 1; -fx-padding: 20;");
        Label title = new Label("By Category"); title.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
        Label subtitle = new Label("This month's breakdown"); subtitle.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;");
        card.getChildren().addAll(title, subtitle);

        breakdownCard = card;
        fillBreakdown(java.util.List.of());

        panel.getChildren().add(card);
        return panel;
    }

    private VBox statCard(String label, Label valueLabel, String note, String color) {
        VBox card = new VBox(6);
        card.setStyle("-fx-background-color: -c-card; -fx-background-radius: 12; -fx-border-color: -c-line; -fx-border-radius: 12; -fx-border-width: 1; -fx-padding: 20;");
        Label lbl = new Label(label); lbl.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 11px; -fx-font-weight: bold;");
        valueLabel.setStyle("-fx-font-size: 26px; -fx-font-weight: bold; -fx-text-fill: " + color + ";");
        Label noteL = new Label(note); noteL.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;");
        card.getChildren().addAll(lbl, valueLabel, noteL);
        return card;
    }

    /** Rebuilds the "By Category" rows from this month's real expenses (nothing is typed here). */
    private void fillBreakdown(List<Expense> list) {
        if (breakdownCard == null) return;
        if (breakdownCard.getChildren().size() > 2) breakdownCard.getChildren().remove(2, breakdownCard.getChildren().size());
        java.util.Map<String, Double> cats = com.kaziflow.services.ExpenseStats.monthByCategory(list, java.time.LocalDate.now(), 6);
        double total = cats.values().stream().mapToDouble(Double::doubleValue).sum();
        if (cats.isEmpty() || total <= 0) {
            Label none = new Label("No expenses recorded this month");
            none.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;");
            breakdownCard.getChildren().add(none);
            return;
        }
        String[] palette = {"-c-primary-ink", "-c-ok-ink", "-c-warn-ink", "-c-violet-ink", "-c-bad-ink", "-c-faint"};
        int i = 0;
        for (var e : cats.entrySet()) {
            double share = e.getValue() / total;
            VBox row = new VBox(4);
            row.setPadding(new Insets(4, 0, 4, 0));
            HBox topRow = new HBox();
            Label name = new Label(e.getKey()); name.setStyle("-fx-font-size: 13px; -fx-text-fill: -c-text;");
            Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
            Label amount = new Label(KESFormatter.format(e.getValue())); amount.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
            Label pct = new Label(String.format(java.util.Locale.ROOT, "%.0f%%", share * 100)); pct.setStyle("-fx-font-size: 11px; -fx-text-fill: -c-faint;");
            topRow.getChildren().addAll(name, sp, amount, new Label(" "), pct);
            ProgressBar pb = new ProgressBar(share);
            pb.setMaxWidth(Double.MAX_VALUE);
            pb.setStyle("-fx-accent: " + palette[i++ % palette.length] + "; -fx-pref-height: 6;");
            row.getChildren().addAll(topRow, pb);
            breakdownCard.getChildren().add(row);
        }
    }

    private void loadData() {
        List<Expense> expenses = expenseDAO.findAll();
        fileCounts = com.kaziflow.services.Attachments.counts(com.kaziflow.services.Attachments.Target.EXPENSE, expenses.stream().map(Expense::getId).toList());
        data.setAll(expenses);
        monthTotalLabel.setText(KESFormatter.format(expenseDAO.getMonthTotal()));
        totalLabel.setText(KESFormatter.formatShort(expenseDAO.getTotal()));
        com.kaziflow.services.ExpenseStats st = com.kaziflow.services.ExpenseStats.of(expenses, java.time.LocalDate.now());
        topCatLabel.setText(st.topCategory() == null ? "—" : st.topCategory().key() + " (" + st.topCategory().percentText() + ")");
        avgLabel.setText(st.avgPerMonthLast12() == null ? "—" : KESFormatter.formatShort(st.avgPerMonthLast12()));
        fillBreakdown(expenses);
    }

    private void showAddDialog() {
        Dialog<ButtonType> dialog = new Dialog<>();
        com.kaziflow.utils.DialogUtils.makeResizable(dialog);
        dialog.setTitle("Record New Expense");
        dialog.setHeaderText(null);
        dialog.getDialogPane().setStyle("-fx-background-color: -c-card;");
        dialog.getDialogPane().setPrefWidth(460);

        VBox form = new VBox(14); form.setPadding(new Insets(20));

        // Description
        form.getChildren().add(lbl("Description *"));
        TextField descField = field("e.g. Monthly rent payment", "");
        form.getChildren().add(descField);

        // Amount + Category row
        HBox amtCatRow = new HBox(16);
        VBox amtBox = new VBox(6);
        amtBox.getChildren().add(lbl("Amount (KES) *"));
        TextField amtField = field("0.00", "");
        amtBox.getChildren().add(amtField);
        HBox.setHgrow(amtBox, Priority.ALWAYS);

        VBox catBox = new VBox(6);
        catBox.getChildren().add(lbl("Category *"));
        ComboBox<String> catCombo = new ComboBox<>();
        catCombo.getItems().addAll(CATEGORIES);
        catCombo.setValue(CATEGORIES[0]);
        catCombo.setPrefWidth(200); catCombo.setPrefHeight(36);
        catBox.getChildren().add(catCombo);
        HBox.setHgrow(catBox, Priority.ALWAYS);

        amtCatRow.getChildren().addAll(amtBox, catBox);
        form.getChildren().add(amtCatRow);

        // Payment method + Date
        HBox payDateRow = new HBox(16);

        VBox payBox = new VBox(6);
        payBox.getChildren().add(lbl("Payment Method"));
        ComboBox<String> payCombo = com.kaziflow.utils.PaymentMethodCombo.create(com.kaziflow.services.PaymentMethods.Scope.EXPENSES, "cash"); payCombo.setPrefWidth(180); payCombo.setPrefHeight(36);
        payBox.getChildren().add(payCombo);
        HBox.setHgrow(payBox, Priority.ALWAYS);

        VBox dateBox = new VBox(6);
        dateBox.getChildren().add(lbl("Date"));
        DatePicker datePicker = new DatePicker(LocalDate.now());
        datePicker.setPrefWidth(180); datePicker.setPrefHeight(36);
        dateBox.getChildren().add(datePicker);
        HBox.setHgrow(dateBox, Priority.ALWAYS);

        payDateRow.getChildren().addAll(payBox, dateBox);
        form.getChildren().add(payDateRow);

        // Receipt number
        form.getChildren().add(lbl("Receipt / Reference Number"));
        TextField rcptField = field("Optional receipt or reference number", "");
        form.getChildren().add(rcptField);

        // Notes
        form.getChildren().add(lbl("Notes"));
        TextArea notesArea = new TextArea();
        notesArea.setPromptText("Additional notes...");
        notesArea.setPrefRowCount(2);
        notesArea.setStyle("-fx-background-color: -c-card; -fx-border-color: -c-line; -fx-border-radius: 6; -fx-background-radius: 6; -fx-font-size: 13px; -fx-padding: 8;");
        form.getChildren().add(notesArea);

        // Validation label
        Label validation = new Label(); validation.setStyle("-fx-text-fill: -c-bad-ink; -fx-font-size: 12px;");
        form.getChildren().add(validation);

        dialog.getDialogPane().setContent(form);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        // Wire validation before close
        Button okBtn = (Button) dialog.getDialogPane().lookupButton(ButtonType.OK);
        okBtn.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (descField.getText().trim().isEmpty()) {
                validation.setText("Description is required."); event.consume(); return;
            }
            try { Double.parseDouble(amtField.getText().trim()); }
            catch (NumberFormatException e) { validation.setText("Amount must be a valid number."); event.consume(); }
        });

        dialog.showAndWait().ifPresent(result -> {
            if (result == ButtonType.OK) {
                Expense exp = new Expense();
                exp.setDescription(descField.getText().trim());
                exp.setCategory(catCombo.getValue());
                exp.setAmount(Double.parseDouble(amtField.getText().trim()));
                exp.setPaymentMethod(payCombo.getValue());
                exp.setReceiptNumber(rcptField.getText().trim());
                exp.setNotes(notesArea.getText().trim());
                exp.setExpenseDate(datePicker.getValue());
                try { exp.setCreatedBy(SessionManager.getInstance().getCurrentUser().getId()); } catch (Exception ignored) { exp.setCreatedBy(1); }
                if (expenseDAO.save(exp)) loadData();
            }
        });
    }

    private TextField field(String prompt, String val) {
        TextField tf = new TextField(val); tf.setPromptText(prompt);
        tf.setStyle("-fx-pref-height: 36px; -fx-background-color: -c-card; -fx-border-color: -c-line; -fx-border-radius: 6; -fx-background-radius: 6; -fx-font-size: 13px; -fx-padding: 0 10;");
        tf.setMaxWidth(Double.MAX_VALUE); return tf;
    }

    private Label lbl(String text) {
        Label l = new Label(text); l.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: -c-text2;"); return l;
    }
}
