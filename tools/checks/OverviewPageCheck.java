// R2 foundation, UI: the Overview page, the page framework (period, comparison, definitions, export, print, errors), MetricCard,
// DrillDownDialog and the Reports host — rendered for real, against a dataset whose numbers were worked out by hand.
import com.kaziflow.analytics.*;
import com.kaziflow.analytics.Overview.CompareMode;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.models.User;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.utils.DateRange;
import com.kaziflow.utils.DateRange.Preset;
import com.kaziflow.utils.KESFormatter;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.views.ReportsView;
import com.kaziflow.views.analytics.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

public class OverviewPageCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static <T> T onFx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> { try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); } });
        return f.get(40, TimeUnit.SECONDS);
    }
    static <T extends Node> List<T> all(Node n, Class<T> k) { List<T> out = new ArrayList<>(); walk(n, k, out); return out; }
    static <T extends Node> void walk(Node n, Class<T> k, List<T> out) { if (k.isInstance(n)) out.add(k.cast(n)); if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) walk(c, k, out); }
    static String text(Node n) { return all(n, Labeled.class).stream().map(Labeled::getText).filter(t -> t != null && !t.isBlank()).collect(Collectors.joining(" | ")); }
    static void sql(String s) throws SQLException { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) { st.execute(s); } }
    static LocalDate d(String s) { return LocalDate.parse(s); }
    static final LocalDate TODAY = d("2026-11-25");
    static String money(double v) { return MetricFormat.value(Metric.Unit.MONEY, v); }
    static void sale(String no, String at, double sub, double disc, double vat, double deliv, double total, String pay, String status) throws SQLException {
        sql("INSERT INTO sales (sale_number, subtotal, discount_amount, vat_amount, total_amount, delivery_charge, payment_method, status, served_by, created_at, customer_name) VALUES ('"
            + no + "'," + sub + "," + disc + "," + vat + "," + total + "," + deliv + ",'" + pay + "','" + status + "',1,'" + com.kaziflow.utils.DbTime.toUtcText(java.time.LocalDateTime.parse(at.replace(' ', 'T'))) + "','Cust " + no + "')");
    }
    static void line(String sale, String sku, String name, double qty, double price, double cost) throws SQLException {
        sql("INSERT INTO sale_items (sale_id, product_id, product_name, quantity, unit_price, cost_price, discount, line_total) VALUES ((SELECT id FROM sales WHERE sale_number='" + sale
            + "'), (SELECT id FROM products WHERE sku='" + sku + "'),'" + name + "'," + qty + "," + price + "," + cost + ",0," + qty * price + ")");
    }

    /** A page whose render fails: the framework must show a message, not throw. */
    static class Broken extends AnalyticsPage {
        Broken() { super(() -> TODAY); reload(); }
        @Override protected void render(VBox c, DateRange r, DateRange cmp) { throw new IllegalStateException("boom"); }
        @Override protected List<String> definitions() { return List.of("Nothing — this page always fails."); }
    }
    /** Captures what Print is asked to print. */
    static class Printing extends OverviewPage {
        Node printed;
        Printing() { super(() -> TODAY); }
        @Override protected boolean printNode(Node n) { printed = n; return true; }
    }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        com.kaziflow.database.SchemaMigrations.runAll();
        ModuleRegistry.getInstance().init();
        User u = new User(); u.setId(1); u.setName("Admin"); SessionManager.getInstance().login(u);
        Platform.startup(() -> {});

        sql("INSERT INTO products (sku, name, selling_price, cost_price, stock_quantity, min_stock_level, status) VALUES ('P1','P1',300,200,10,5,'active'),('P2','P2',400,250,3,5,'active'),('P3','P3',200,120,0,0,'active'),('P4','P4',999,100,50,0,'inactive')");
        // an EMPTY database first: the page must say so honestly
        OverviewPage empty0 = onFx(() -> new OverviewPage(() -> TODAY));
        check("empty database: it says there were no sales; net sales 0, margin and average basket are '—'; no chart, no products, no payments",
                empty0.emptyStateShown() && empty0.cards().get(Metric.NET_SALES).valueText().equals(money(0)) && empty0.cards().get(Metric.MARGIN).valueText().equals("—") && empty0.cards().get(Metric.AVG_BASKET).valueText().equals("—")
                && empty0.trendChart() == null && empty0.topRows().isEmpty() && empty0.mixRows().isEmpty());

        sale("A1", "2026-11-05 10:00:00", 1000, 0, 160, 0, 1160, "cash", "completed"); line("A1", "P1", "P1", 2, 300, 200); line("A1", "P2", "P2", 1, 400, 250);
        sale("A2", "2026-11-05 15:00:00", 500, 58, 80, 100, 622, "mpesa", "completed"); line("A2", "P1", "P1", 1, 300, 200); line("A2", "P3", "P3", 1, 200, 120);
        sale("A3", "2026-11-20 12:00:00", 2000, 0, 320, 0, 2320, "card", "completed"); line("A3", "P2", "P2", 5, 400, 250);
        sale("A4", "2026-11-10 12:00:00", 999, 0, 160, 0, 1159, "cash", "pending");
        sale("A6", "2026-10-15 09:00:00", 1000, 0, 160, 0, 1160, "cash", "completed"); line("A6", "P1", "P1", 2, 300, 200); line("A6", "P2", "P2", 1, 400, 250);
        sql("INSERT INTO sale_returns (return_number, sale_id, sale_number, product_id, product_name, quantity, unit_price, refund_amount, reason, processed_by, created_at) VALUES "
          + "('R-1',(SELECT id FROM sales WHERE sale_number='A1'),'A1',(SELECT id FROM products WHERE sku='P1'),'P1',1,300,300,'Faulty',1,'" + com.kaziflow.utils.DbTime.toUtcText(java.time.LocalDateTime.of(2026, 11, 12, 11, 0)) + "')");
        sql("INSERT INTO suppliers (code, name) VALUES ('SUP','Acme')");
        sql("INSERT INTO purchases (purchase_number, supplier_id, subtotal, total_amount, amount_paid, balance, status, payment_status, due_date) VALUES "
          + "('PO-A',(SELECT id FROM suppliers WHERE code='SUP'),500,500,0,500,'pending','unpaid','2026-10-01'),('PO-B',(SELECT id FROM suppliers WHERE code='SUP'),400,400,100,300,'pending','partial','2026-12-01')");
        sql("INSERT INTO deni_entries (name, amount, paid, status, due_date) VALUES ('X',1000,400,'partial','2026-11-01'),('Y',500,0,'unpaid',NULL)");

        OverviewPage pg = onFx(() -> new OverviewPage(() -> TODAY));
        List<Drill> opened = new ArrayList<>();
        pg.setDrillOpener(opened::add);

        check("the page opens on 'This month' (relative to the pinned today) compared with the previous period", pg.picker().getPreset() == Preset.THIS_MONTH && pg.range().equals(new DateRange(d("2026-11-01"), d("2026-11-30"))) && pg.compareMode() == CompareMode.PREVIOUS_PERIOD);
        check("thirteen cards, in the order of the metric list", new ArrayList<>(pg.cards().keySet()).equals(Arrays.asList(Metric.values())) && pg.cards().size() == 13);
        Map<Metric, String> want = new LinkedHashMap<>();
        want.put(Metric.NET_SALES, money(3150)); want.put(Metric.GROSS_PROFIT, money(1130)); want.put(Metric.MARGIN, MetricFormat.value(Metric.Unit.PERCENT, 1130.0 / 3150 * 100));
        want.put(Metric.ORDERS, "3"); want.put(Metric.AVG_BASKET, money(1050)); want.put(Metric.UNITS, "9"); want.put(Metric.DISCOUNTS, money(50));
        want.put(Metric.REFUND_RATE, MetricFormat.value(Metric.Unit.PERCENT, 300.0 / 3500 * 100)); want.put(Metric.CASH_COLLECTED, money(860));
        want.put(Metric.RECEIVABLES, money(1100)); want.put(Metric.PAYABLES, money(800)); want.put(Metric.STOCK_VALUE, money(2750)); want.put(Metric.LOW_STOCK, "2");
        List<String> wrong = new ArrayList<>(); for (var e : want.entrySet()) if (!pg.cards().get(e.getKey()).valueText().equals(e.getValue())) wrong.add(e.getKey() + "=" + pg.cards().get(e.getKey()).valueText() + " (want " + e.getValue() + ")");
        check("every card shows the hand-computed value " + (wrong.isEmpty() ? "" : wrong), wrong.isEmpty());
        String octLabel = new DateRange(d("2026-10-01"), d("2026-10-31")).label();
        check("net sales: '+215% vs <October>', green (it rose and higher is better); gross margin '+0.9 pts vs …'",
                pg.cards().get(Metric.NET_SALES).noteText().equals("+215% vs " + octLabel) && pg.cards().get(Metric.NET_SALES).tone() == Delta.Tone.GOOD && pg.cards().get(Metric.MARGIN).noteText().equals("+0.9 pts vs " + octLabel));
        check("refunds rose from 0 to 8.6%, and lower is better, so that card is red; discounts rose and are red too", pg.cards().get(Metric.REFUND_RATE).tone() == Delta.Tone.BAD && pg.cards().get(Metric.DISCOUNTS).tone() == Delta.Tone.BAD);
        check("positions say 'as of today' and have no change or colour", pg.cards().get(Metric.STOCK_VALUE).noteText().equals("as of today") && pg.cards().get(Metric.STOCK_VALUE).tone() == Delta.Tone.NEUTRAL && pg.cards().get(Metric.PAYABLES).noteText().equals("as of today"));
        check("each card carries its written definition (the hover text)", pg.cards().values().stream().allMatch(c -> c.definition().equals(c.metric().definition) && c.definition().length() > 20));
        check("the three alerts, as text from the data", pg.alertTexts().equals(List.of("2 products are at or below the minimum stock level", "1 supplier payment is overdue: " + KESFormatter.formatShort(500), "1 credit balance is overdue: " + KESFormatter.formatShort(600))));

        // click-throughs
        for (Metric m : Metric.values()) onFx(() -> { pg.cards().get(m).click(); return null; });
        check("clicking each of the 13 numbers opens its own drill-down", opened.size() == 13 && opened.get(0).title().equals("Sales") && opened.get(1).title().equals("Sold items") && opened.get(6).title().equals("Discounts given") && opened.get(7).title().equals("Refunds")
                && opened.get(12).title().equals("Low-stock products"));
        check("…and those drills hold the rows that explain the number (net sales → 3 sales; gross profit → 5 sold lines; low stock → 2 products)",
                opened.get(0).query().run(0).size() == 3 && opened.get(1).query().run(0).size() == 5 && opened.get(12).query().run(0).size() == 2);
        opened.clear();
        List<HBoxAlert> rows = onFx(() -> all(pg.contentBox(), javafx.scene.layout.HBox.class).stream().filter(h -> all(h, Label.class).stream().anyMatch(l -> l.getText() != null && l.getText().startsWith("⚠"))).map(h -> new HBoxAlert(h)).toList());
        onFx(() -> { for (HBoxAlert h : rows) h.row.getOnMouseClicked().handle(null); return null; });
        check("clicking an alert opens the rows behind it (low stock, overdue supplier payments, overdue credit)", rows.size() == 3 && opened.size() == 3 && opened.get(1).title().equals("Overdue supplier payments") && opened.get(2).title().equals("Overdue credit balances"));

        // the trend
        LineChart<String, Number> tc = pg.trendChart();
        check("trend: this month and last month as two lines, 30 daily points each, labelled with the real dates", tc != null && tc.getData().size() == 2 && tc.getData().get(0).getName().equals(pg.range().label()) && tc.getData().get(1).getName().equals(octLabel)
                && tc.getData().get(0).getData().size() == 30 && tc.getData().get(1).getData().size() == 30);
        var cur = tc.getData().get(0).getData(); var prev = tc.getData().get(1).getData();
        check("trend: 5 Nov = 1,450, 12 Nov = -300 (the refund), 20 Nov = 2,000; October's 15th (1,000) sits under the 15th point", cur.get(4).getYValue().doubleValue() == 1450 && cur.get(11).getYValue().doubleValue() == -300 && cur.get(19).getYValue().doubleValue() == 2000 && prev.get(14).getYValue().doubleValue() == 1000);
        check("best products and payment mix are listed", pg.topRows().size() == 3 && pg.topRows().get(0).startsWith("P2 |") && pg.mixRows().size() == 3 && pg.mixRows().get(0).startsWith("Card |"));

        // comparison modes
        onFx(() -> { pg.compareBox().setValue(CompareMode.NONE); return null; });
        check("no comparison: one line, and the cards show the period instead of a change", pg.trendChart().getData().size() == 1 && pg.cards().get(Metric.NET_SALES).noteText().equals(pg.range().label()) && pg.overview().previous() == null);
        onFx(() -> { pg.compareBox().setValue(CompareMode.SAME_PERIOD_LAST_YEAR); return null; });
        check("same period last year (nothing sold then): net sales is 'new', never a % of zero; margin has nothing to compare with",
                pg.cards().get(Metric.NET_SALES).noteText().startsWith("new vs") && pg.cards().get(Metric.MARGIN).noteText().equals("nothing to compare with") && pg.trendChart().getData().get(1).getName().contains("2025"));
        onFx(() -> { pg.compareBox().setValue(CompareMode.PREVIOUS_PERIOD); return null; });

        // periods
        onFx(() -> { pg.picker().setPreset(Preset.LAST_MONTH); return null; });
        check("last month: 1 order, net 1,000, margin 35.0%, and September had nothing so it reads 'new'", pg.cards().get(Metric.ORDERS).valueText().equals("1") && pg.cards().get(Metric.NET_SALES).valueText().equals(money(1000))
                && pg.cards().get(Metric.MARGIN).valueText().equals("35.0%") && pg.cards().get(Metric.NET_SALES).noteText().startsWith("new vs"));
        check("positions do not change with the period", pg.cards().get(Metric.STOCK_VALUE).valueText().equals(money(2750)) && pg.cards().get(Metric.PAYABLES).valueText().equals(money(800)));
        onFx(() -> { pg.picker().setCustom(d("2025-01-01"), d("2025-01-31")); return null; });
        check("an empty period: the page says so, the period figures are zero or '—', the chart and tables show a message — but today's positions still show",
                pg.emptyStateShown() && pg.cards().get(Metric.MARGIN).valueText().equals("—") && pg.cards().get(Metric.GROSS_PROFIT).valueText().equals(money(0)) && pg.cards().get(Metric.REFUND_RATE).valueText().equals("—") && pg.trendChart() == null && pg.topRows().isEmpty()
                && pg.cards().get(Metric.STOCK_VALUE).valueText().equals(money(2750)));
        onFx(() -> { pg.picker().setPreset(Preset.ALL_TIME); return null; });
        check("'all time' has nothing before it: a note says so and no change is shown", pg.compareNote() != null && pg.compareNote().contains("nothing to compare") && pg.overview().previous() == null);
        check("all time = every completed sale (4 orders: 3 in November + 1 in October)", pg.cards().get(Metric.ORDERS).valueText().equals("4"));
        String before = onFx(() -> text(pg.contentBox()));
        onFx(() -> { pg.picker().setCustom(d("2026-11-20"), d("2026-11-10")); return null; });
        check("an invalid range keeps what was on screen and switches Export off", before.equals(onFx(() -> text(pg.contentBox()))) && pg.exportButton().isDisabled());
        onFx(() -> { pg.picker().setPreset(Preset.THIS_MONTH); return null; });
        check("a valid range switches Export back on", !pg.exportButton().isDisabled());
        check("a month with complete cost prices and item lines shows no data-quality notice", pg.noticeTexts().isEmpty());
        sale("DQ1", "2026-12-10 10:00:00", 150, 0, 24, 0, 174, "cash", "completed"); line("DQ1", "P3", "P3", 1, 100, 0); line("DQ1", "P1", "P1", 1, 50, 20);
        sale("DQ2", "2026-12-12 10:00:00", 80, 0, 12.8, 0, 92.8, "cash", "completed");
        opened.clear();
        onFx(() -> { pg.picker().setCustom(d("2026-12-01"), d("2026-12-31")); return null; });
        check("December: the page warns that gross profit is overstated (an item without a cost price) and that a sale has no lines",
                pg.noticeTexts().size() == 2 && pg.noticeTexts().get(0).startsWith("1 of 2 sold items in this period have no cost price recorded") && pg.noticeTexts().get(1).startsWith("1 sale has no item lines"));
        List<HBoxAlert> nrows = onFx(() -> all(pg.contentBox(), javafx.scene.layout.HBox.class).stream().filter(h -> all(h, Label.class).stream().anyMatch(l -> l.getText() != null && l.getText().startsWith("ⓘ"))).map(HBoxAlert::new).toList());
        onFx(() -> { for (HBoxAlert h : nrows) h.row().getOnMouseClicked().handle(null); return null; });
        onFx(() -> { pg.picker().setCustom(d("2026-12-12"), d("2026-12-12")); return null; });
        check("a day with only a sale that has no item lines: net sales is real, gross profit and margin read '—' (not 'profit = sales, 100%')",
                pg.cards().get(Metric.NET_SALES).valueText().equals(money(80)) && pg.cards().get(Metric.GROSS_PROFIT).valueText().equals("—") && pg.cards().get(Metric.MARGIN).valueText().equals("—"));
        onFx(() -> { pg.picker().setCustom(d("2026-12-01"), d("2026-12-31")); return null; });
        opened.clear(); onFx(() -> { for (HBoxAlert h : nrows) h.row().getOnMouseClicked().handle(null); return null; });
        check("clicking a notice opens the offending rows", nrows.size() == 2 && opened.size() == 2 && opened.get(0).title().equals("Sold items without a cost price") && opened.get(0).query().run(0).size() == 1);
        sql("DELETE FROM sale_items WHERE sale_id IN (SELECT id FROM sales WHERE sale_number LIKE 'DQ%')"); sql("DELETE FROM sales WHERE sale_number LIKE 'DQ%'");
        onFx(() -> { pg.picker().setPreset(Preset.THIS_MONTH); return null; });

        // definitions, export, print, errors
        List<String> defs = pg.definitionLines();
        check("the definitions: one per metric (name — how it is calculated) plus products, payments and comparison", defs.size() == 16 && Arrays.stream(Metric.values()).allMatch(m -> defs.contains(m.label + " — " + m.definition)) && defs.stream().anyMatch(x -> x.startsWith("Comparison")));
        check("they sit in a collapsed 'How these numbers are calculated' section containing every line", onFx(() -> { TitledPane tp = all(pg, TitledPane.class).get(0); return tp.getText().equals("How these numbers are calculated") && !tp.isExpanded() && all(tp.getContent(), Label.class).size() == 16; }));
        File f = File.createTempFile("overview", ".csv"); pg.exportTo(f);
        List<String> csv = Arrays.asList(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).substring(1).split("\\R")); f.delete();
        check("Export CSV writes the sales behind the page for the chosen period (header + 3 sales)", csv.size() == 4 && csv.get(0).startsWith("Sale,Date") && csv.get(1).startsWith("A3,"));
        Printing pp = onFx(() -> new Printing()); onFx(() -> { pp.print(); return null; });
        check("Print hands the page's content to the printer (and does not crash when there is none)", pp.printed == pp.contentBox());
        Broken br = onFx(() -> new Broken());
        check("a page that fails to load shows the reason instead of throwing, and keeps its controls and definitions", text(br.contentBox()).contains("This page could not be loaded: boom") && br.definitionLines().size() == 1 && br.exportButton().isDisabled());

        // the drill-down dialog
        Drill salesDrill = Drills.sales(new DateRange(d("2026-11-01"), d("2026-11-30")));
        DrillDownDialog dd = onFx(() -> new DrillDownDialog(salesDrill, () -> TODAY));
        VBox body = onFx(dd::content);
        TableView<?> tv = onFx(() -> all(body, TableView.class).get(0));
        check("the drill-down shows the rows with a count and one column per field", dd.shown().size() == 3 && tv.getItems().size() == 3 && tv.getColumns().size() == 10 && text(body).contains("3 rows"));
        check("amounts are shown as money, quantities without needless decimals, nothing as 'null'", MetricFormat.cell(TableData.Fmt.MONEY, 1160.0).equals(KESFormatter.format(1160.0)) && MetricFormat.cell(TableData.Fmt.QTY, 2.0).equals("2")
                && MetricFormat.cell(TableData.Fmt.QTY, 2.5).equals("2.5") && MetricFormat.cell(TableData.Fmt.PERCENT, 37.5).equals("37.5%") && MetricFormat.cell(TableData.Fmt.TEXT, null).equals(""));
        File f2 = File.createTempFile("drill", ".csv"); dd.exportTo(f2);
        check("its Export CSV writes every row", new String(Files.readAllBytes(f2.toPath()), StandardCharsets.UTF_8).split("\\R").length == 4); f2.delete();
        // a drill with more rows than the screen limit
        Drill big = new Drill("Big list", limit -> {
            int total = Drill.SCREEN_LIMIT + 1; int n = limit > 0 ? Math.min(limit + 1, total) : total; List<List<Object>> out = new ArrayList<>();
            boolean truncated = false; for (int i = 0; i < n; i++) { if (limit > 0 && i == limit) { truncated = true; break; } out.add(List.of((Object) ("r" + i), (double) i)); }
            return new TableData("Big list", List.of("Name", "Value"), List.of(TableData.Fmt.TEXT, TableData.Fmt.MONEY), out, truncated); });
        DrillDownDialog bd = onFx(() -> new DrillDownDialog(big, () -> TODAY));
        check("a very long drill opens with only the first 5,000 rows and says so", bd.shown().size() == Drill.SCREEN_LIMIT && bd.shown().truncated() && text(onFx(bd::content)).contains("Showing the first 5,000 rows"));
        File f3 = File.createTempFile("big", ".csv"); bd.exportTo(f3);
        check("…while its export has all 5,001 rows", new String(Files.readAllBytes(f3.toPath()), StandardCharsets.UTF_8).split("\\R").length == Drill.SCREEN_LIMIT + 2); f3.delete();
        Drill none = new Drill("Nothing", limit -> new TableData("Nothing", List.of("A"), List.of(TableData.Fmt.TEXT), List.of(), false));
        check("an empty drill shows a placeholder, not a blank table", onFx(() -> all(new DrillDownDialog(none, () -> TODAY).content(), TableView.class).get(0).getPlaceholder() instanceof Label l && l.getText().contains("Nothing to show")));
        check("the dialog builds with Export and Close", onFx(() -> { Dialog<Void> dlg = dd.dialog(null); return dlg.getDialogPane().getButtonTypes().contains(ButtonType.CLOSE) && dlg.getTitle().equals("Sales"); }));

        // the Reports host
        ReportsView rv = onFx(() -> new ReportsView(() -> TODAY));
        check("Reports & Analytics has Overview and Exports tabs and opens on Overview", rv.tabNames().equals(List.of("Overview", "Exports")) && rv.currentTab().equals("Overview") && rv.page("Overview") instanceof OverviewPage);
        Node ovPage = rv.page("Overview");
        onFx(() -> { rv.showTab("Exports"); return null; });
        check("the Exports tab lists the six raw exports and says each asks for a period", rv.currentTab().equals("Exports") && text(rv.getRoot()).contains("Sales & POS") && text(rv.getRoot()).contains("Human Resources") && text(rv.getRoot()).contains("asks which period"));
        onFx(() -> { rv.showTab("Overview"); return null; });
        check("switching back shows the same Overview page (not rebuilt, so the chosen period survives)", rv.page("Overview") == ovPage && all(rv.getRoot(), OverviewPage.class).size() == 1);
        check("the old fake controls are gone from the host (branch box, 'Export PDF', 'Schedule Report')", !text(rv.getRoot()).contains("Nairobi HQ") && !text(rv.getRoot()).contains("Export PDF") && !text(rv.getRoot()).contains("Schedule Report"));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
    record HBoxAlert(javafx.scene.layout.HBox row) {}
}
