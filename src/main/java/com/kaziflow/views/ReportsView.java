package com.kaziflow.views;

import com.kaziflow.views.analytics.OverviewPage;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Reports &amp; Analytics: a host with a tab bar. "Overview" is the analytics page (see {@code views.analytics}); "Exports" holds the
 * raw CSV exports, each of which asks which period to cover. Pages are built the first time their tab is opened.
 * (The tab bar is made of plain buttons rather than a TabPane so every page stays in the scene graph.)
 */
public class ReportsView {

    private final VBox root = new VBox(0);
    private final VBox body = new VBox();
    private final Map<String, Supplier<Node>> tabs = new LinkedHashMap<>();
    private final Map<String, Node> built = new HashMap<>();
    private final Map<String, ToggleButton> buttons = new LinkedHashMap<>();
    private final ToggleGroup group = new ToggleGroup();
    private final Supplier<LocalDate> today;
    private String current;

    public ReportsView() { this(LocalDate::now); }

    public ReportsView(Supplier<LocalDate> today) {
        this.today = today;
        root.setStyle("-fx-background-color: -c-page;");
        tabs.put("Overview", () -> new OverviewPage(this.today));
        tabs.put("Exports", this::buildExports);

        HBox tabBar = new HBox(4);
        tabBar.setPadding(new Insets(0, 24, 0, 24));
        tabBar.setStyle("-fx-background-color: -c-card; -fx-border-color: transparent transparent -c-line transparent; -fx-border-width: 0 0 1 0;");
        for (String name : tabs.keySet()) {
            ToggleButton b = new ToggleButton(name);
            b.setToggleGroup(group);
            b.setStyle(tabStyle(false));
            b.setOnAction(e -> { if (!b.isSelected()) b.setSelected(true); showTab(name); });
            buttons.put(name, b);
            tabBar.getChildren().add(b);
        }
        body.setPadding(new Insets(24));
        VBox.setVgrow(body, Priority.ALWAYS);
        root.getChildren().addAll(buildTopBar(), tabBar, body);
        showTab("Overview");
    }

    public VBox getRoot() { return root; }

    public void showTab(String name) {
        if (!tabs.containsKey(name)) throw new IllegalArgumentException("No such tab: " + name);
        current = name;
        Node page = built.computeIfAbsent(name, n -> tabs.get(n).get());
        body.getChildren().setAll(page);
        for (var e : buttons.entrySet()) { e.getValue().setSelected(e.getKey().equals(name)); e.getValue().setStyle(tabStyle(e.getKey().equals(name))); }
    }

    public String currentTab() { return current; }
    public List<String> tabNames() { return new ArrayList<>(tabs.keySet()); }
    /** The page of a tab (built on first use). */
    public Node page(String name) { return built.computeIfAbsent(name, n -> tabs.get(n).get()); }

    private static String tabStyle(boolean selected) {
        return "-fx-background-color: transparent; -fx-padding: 12 18; -fx-font-size: 13px; -fx-cursor: hand; "
             + (selected ? "-fx-text-fill: -c-primary-ink; -fx-font-weight: bold; -fx-border-color: transparent transparent #1b5fd1 transparent; -fx-border-width: 0 0 2 0;"
                         : "-fx-text-fill: -c-muted; -fx-border-color: transparent; -fx-border-width: 0 0 2 0;");
    }

    private com.kaziflow.utils.WrapRow buildTopBar() {
        com.kaziflow.utils.WrapRow bar = new com.kaziflow.utils.WrapRow(0); bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(16, 24, 16, 24));
        bar.setStyle("-fx-background-color: -c-card; -fx-border-color: transparent transparent -c-line transparent; -fx-border-width: 0 0 1 0;");
        VBox titleBox = new VBox(2);
        Label title = new Label("Reports & Analytics"); title.setStyle("-fx-font-size: 22px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
        Label bc = new Label("Dashboard › Reports"); bc.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;");
        titleBox.getChildren().addAll(title, bc);
        bar.getChildren().add(titleBox);
        return bar;
    }

    /** The raw CSV exports. Each asks which period to cover (and Cancel exports nothing). */
    private VBox buildExports() {
        VBox section = new VBox(16);
        Label title = new Label("Export data");
        title.setStyle("-fx-font-size: 17px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
        Label sub = new Label("Plain CSV files for Excel. Each one asks which period to cover; totals in the file are added up from the rows in the file.");
        sub.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;"); sub.setWrapText(true);

        com.kaziflow.utils.WrapRow reportCards = new com.kaziflow.utils.WrapRow(16);
        String[][] reports = {
            {"⊙", "Sales & POS",             "Daily sales, shift reports, payment methods",   "-c-primary-soft", "-c-primary-ink", "SALES"},
            {"◈", "Inventory",               "Stock levels, valuation, low stock alerts",      "-c-violet-soft", "-c-violet-ink", "INVENTORY"},
            {"▤", "Profit & Loss",           "Net income, gross margins, COGS analysis",       "-c-ok-soft", "-c-ok-ink", "FINANCE_SUMMARY"},
            {"⊞", "Expenses",               "Operational costs, payroll summaries, petty cash","-c-warn-soft", "-c-warn-ink", "EXPENSES"},
            {"◉", "Purchases & Suppliers",   "Purchase orders, supplier aging, AP",            "-c-warn-soft", "#ea580c", "PURCHASES"},
            {"◎", "Human Resources",         "Attendance logs, payroll reports, performance",  "-c-violet-soft", "#db2777", "EMPLOYEES"}
        };
        for (String[] r : reports) {
            VBox card = new VBox(10);
            String base = "-fx-background-color: -c-card; -fx-background-radius: 12; -fx-border-color: -c-line; -fx-border-radius: 12; -fx-border-width: 1; -fx-padding: 20; -fx-cursor: hand;";
            card.setStyle(base);
            HBox.setHgrow(card, Priority.ALWAYS);
            StackPane iconBox = new StackPane();
            iconBox.setStyle("-fx-background-color: " + r[3] + "; -fx-background-radius: 10; -fx-padding: 12;");
            iconBox.setPrefSize(44, 44); iconBox.setMaxSize(44, 44);
            Label icon = new Label(r[0]); icon.setStyle("-fx-text-fill: " + r[4] + "; -fx-font-size: 18px;");
            iconBox.getChildren().add(icon);
            Label name = new Label(r[1]); name.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
            Label desc = new Label(r[2]); desc.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 11px;"); desc.setWrapText(true);
            final String exportType = r[5];
            card.setOnMouseClicked(ev -> new com.kaziflow.services.ReportExportService().exportCSV(com.kaziflow.services.ReportExportService.ReportType.valueOf(exportType)));
            card.setOnMouseEntered(e -> card.setStyle(base.replace("-c-line", "-c-primary-ink").replace("white", "-c-page")));
            card.setOnMouseExited(e -> card.setStyle(base));
            card.getChildren().addAll(iconBox, name, desc);
            reportCards.getChildren().add(card);
        }
        section.getChildren().addAll(title, sub, reportCards);
        return section;
    }
}
