package com.kaziflow.views.analytics;

import com.kaziflow.analytics.Delta;
import com.kaziflow.analytics.Drill;
import com.kaziflow.analytics.Drills;
import com.kaziflow.analytics.Metric;
import com.kaziflow.analytics.MetricFormat;
import com.kaziflow.analytics.Overview;
import com.kaziflow.analytics.SalesAnalytics.Point;
import com.kaziflow.analytics.SalesAnalytics.ProductRow;
import com.kaziflow.analytics.SalesAnalytics.TenderRow;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.utils.DateRange;
import com.kaziflow.utils.KESFormatter;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * "How is the business doing?" — alerts that need attention, thirteen headline numbers (each with its change against the comparison
 * period, its definition on hover and the rows behind it on click), the net-sales trend against the comparison period, the five best
 * products, how customers paid, and how the stock value is split. Everything comes from {@link Overview}; nothing is typed here.
 */
public class OverviewPage extends AnalyticsPage {
    private Overview ov;
    private final Map<Metric, MetricCard> cards = new LinkedHashMap<>();
    private LineChart<String, Number> trend;
    private final List<String> alertTexts = new ArrayList<>();
    private final List<String> noticeTexts = new ArrayList<>();
    private final List<String> topRows = new ArrayList<>();
    private final List<String> mixRows = new ArrayList<>();
    private boolean emptyShown;
    private String compareNote;

    public OverviewPage() { this(LocalDate::now); }

    public OverviewPage(Supplier<LocalDate> today) {
        super(today);
        reload();
    }

    @Override
    protected void render(VBox content, DateRange range, DateRange cmpRange) throws Exception {
        try (Connection c = DatabaseManager.getInstance().getConnection()) { ov = Overview.load(c, range, compare.getValue(), today.get()); }
        cards.clear(); alertTexts.clear(); noticeTexts.clear(); topRows.clear(); mixRows.clear(); trend = null; compareNote = null;

        if (compare.getValue() != Overview.CompareMode.NONE && ov.compareRange() == null) {
            compareNote = "There is nothing to compare \"" + range.label() + "\" with, so no comparison is shown.";
            Label n = new Label(compareNote); n.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;");
            content.getChildren().add(n);
        }
        // alerts
        if (!ov.alerts().isEmpty()) {
            VBox box = new VBox(6);
            for (Overview.Alert a : ov.alerts()) {
                alertTexts.add(a.text());
                Label t = new Label("⚠  " + a.text()); t.setStyle("-fx-text-fill: -c-warn-ink; -fx-font-size: 13px;");
                Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
                Label go = new Label("See the rows →"); go.setStyle("-fx-text-fill: -c-warn-ink; -fx-font-size: 12px;");
                HBox row = new HBox(10, t, sp, go); row.setAlignment(Pos.CENTER_LEFT); row.setCursor(Cursor.HAND);
                row.setStyle("-fx-background-color: -c-warn-soft; -fx-background-radius: 8; -fx-border-color: -c-warn-soft; -fx-border-radius: 8; -fx-padding: 8 12;");
                row.setOnMouseClicked(e -> openDrill(a.drill()));
                box.getChildren().add(row);
            }
            content.getChildren().add(box);
        } else {
            Label ok = new Label("Nothing to flag on stock levels, supplier payments or credit balances.");
            ok.setStyle("-fx-text-fill: -c-muted; -fx-font-size: 12px;");
            content.getChildren().add(ok);
        }
        // data-quality notices: the numbers below are only as good as the cost prices and item lines behind them
        for (Overview.Alert n : ov.notices()) {
            noticeTexts.add(n.text());
            Label t = new Label("ⓘ  " + n.text()); t.setWrapText(true); t.setStyle("-fx-text-fill: -c-primary-ink; -fx-font-size: 13px;");
            Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
            Label go = new Label("See the rows →"); go.setStyle("-fx-text-fill: -c-primary-ink; -fx-font-size: 12px;");
            HBox row = new HBox(10, t, sp, go); row.setAlignment(Pos.CENTER_LEFT); row.setCursor(Cursor.HAND);
            row.setStyle("-fx-background-color: -c-primary-soft; -fx-background-radius: 8; -fx-border-color: -c-primary-soft; -fx-border-radius: 8; -fx-padding: 8 12;");
            row.setOnMouseClicked(e -> openDrill(n.drill()));
            content.getChildren().add(row);
        }
        emptyShown = ov.current().isEmpty();
        if (emptyShown) content.getChildren().add(emptyState("No sales were recorded in " + range.label() + ". Pick another period, or make a sale at the till."));

        // headline numbers
        FlowPane grid = new FlowPane(14, 14);
        for (Metric m : Metric.values()) {
            Delta d = ov.delta(m);
            String noteText = m.snapshot ? "as of today"
                : d != null ? d.text() + " vs " + ov.compareRange().label()
                : ov.compareRange() != null ? "nothing to compare with" : range.label();
            Delta.Tone tone = d == null ? Delta.Tone.NEUTRAL : d.tone(m.higherIsBetter);
            MetricCard card = new MetricCard(m, MetricFormat.value(m.unit, ov.value(m)), noteText, tone, ov.drill(m), this::openDrill);
            cards.put(m, card);
            grid.getChildren().add(card);
        }
        content.getChildren().add(grid);

        // trend
        VBox trendCard = card("Net sales", "by " + ov.granularity().name().toLowerCase() + (ov.compareRange() != null ? ", against " + ov.compareRange().label() : ""));
        boolean anySales = ov.series().stream().anyMatch(p -> Math.abs(p.value()) > 1e-9) || (ov.previousSeries() != null && ov.previousSeries().stream().anyMatch(p -> Math.abs(p.value()) > 1e-9));
        if (!anySales) trendCard.getChildren().add(emptyState("Nothing to chart: there were no sales in this period."));
        else trendCard.getChildren().add(buildTrend());
        content.getChildren().add(trendCard);

        // products and payments side by side
        HBox row = new HBox(18);
        VBox prod = card("Best-selling products", "by sales before VAT, " + range.label());
        prod.getChildren().add(buildTopProducts());
        HBox.setHgrow(prod, Priority.ALWAYS); prod.setPrefWidth(520);
        VBox mix = card("How customers paid", "money received per payment method, VAT included");
        mix.getChildren().add(buildMix());
        HBox.setHgrow(mix, Priority.ALWAYS); mix.setPrefWidth(420);
        row.getChildren().addAll(prod, mix);
        content.getChildren().add(row);

        VBox stock = card("Stock value by category", "at cost price, as of today");
        stock.getChildren().add(StockPie.build());
        content.getChildren().add(stock);
    }

    private LineChart<String, Number> buildTrend() {
        CategoryAxis x = new CategoryAxis();
        NumberAxis y = new NumberAxis();
        y.setTickLabelFormatter(new javafx.util.StringConverter<Number>() {
            @Override public String toString(Number n) { return KESFormatter.formatShort(n.doubleValue()); }
            @Override public Number fromString(String s) { return 0; }
        });
        if (ov.series().size() > 12) x.setTickLabelRotation(-45);
        trend = new LineChart<>(x, y);
        trend.setAnimated(false); trend.setCreateSymbols(ov.series().size() <= 45); trend.setLegendVisible(true); trend.setPrefHeight(260);
        XYChart.Series<String, Number> cur = new XYChart.Series<>();
        cur.setName(ov.range().label());
        for (Point p : ov.series()) cur.getData().add(new XYChart.Data<>(p.label(), p.value()));
        trend.getData().add(cur);
        if (ov.previousSeries() != null) {
            XYChart.Series<String, Number> prev = new XYChart.Series<>();
            prev.setName(ov.compareRange().label());
            // the comparison period is laid over the same x positions: its first bucket under this period's first bucket, and so on
            for (int i = 0; i < ov.series().size() && i < ov.previousSeries().size(); i++)
                prev.getData().add(new XYChart.Data<>(ov.series().get(i).label(), ov.previousSeries().get(i).value()));
            trend.getData().add(prev);
        }
        return trend;
    }

    private javafx.scene.Node buildTopProducts() {
        if (ov.topProducts().isEmpty()) return emptyState("No products were sold in this period.");
        GridPane g = new GridPane(); g.setHgap(14); g.setVgap(6);
        String[] heads = {"#", "PRODUCT", "QTY", "SALES", "PROFIT", "MARGIN"};
        for (int i = 0; i < heads.length; i++) { Label h = new Label(heads[i]); h.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 11px; -fx-font-weight: bold;"); g.add(h, i, 0); }
        int r = 1;
        for (ProductRow p : ov.topProducts()) {
            String margin = p.marginPct() == null ? "—" : MetricFormat.value(Metric.Unit.PERCENT, p.marginPct());
            topRows.add(p.name() + " | " + MetricFormat.qty(p.qty()) + " | " + KESFormatter.formatShort(p.revenue()) + " | " + KESFormatter.formatShort(p.profit()) + " | " + margin);
            g.add(new Label(String.valueOf(r)), 0, r); Label nm = new Label(p.name()); nm.setStyle("-fx-font-weight: bold; -fx-text-fill: -c-text;"); g.add(nm, 1, r);
            g.add(new Label(MetricFormat.qty(p.qty())), 2, r); g.add(new Label(KESFormatter.formatShort(p.revenue())), 3, r);
            g.add(new Label(KESFormatter.formatShort(p.profit())), 4, r); g.add(new Label(margin), 5, r);
            r++;
        }
        ColumnConstraints grow = new ColumnConstraints(); grow.setHgrow(Priority.ALWAYS);
        g.getColumnConstraints().addAll(new ColumnConstraints(), grow);
        Button all = new Button("See every item sold →");
        all.setOnAction(e -> openDrill(Drills.lines(ov.range())));
        return new VBox(10, g, all);
    }

    private javafx.scene.Node buildMix() {
        if (ov.paymentMix().isEmpty()) return emptyState("No payments in this period.");
        VBox box = new VBox(10);
        for (TenderRow t : ov.paymentMix()) {
            mixRows.add(t.label() + " | " + t.orders() + " | " + KESFormatter.formatShort(t.total()) + " | " + Math.round(t.sharePct()) + "%");
            Label name = new Label(t.label()); name.setStyle("-fx-font-weight: bold; -fx-text-fill: -c-text;");
            Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
            Label amt = new Label(KESFormatter.formatShort(t.total()) + "  ·  " + Math.round(t.sharePct()) + "%  ·  " + t.orders() + (t.orders() == 1 ? " sale" : " sales"));
            amt.setStyle("-fx-text-fill: -c-muted; -fx-font-size: 12px;");
            ProgressBar bar = new ProgressBar(t.sharePct() / 100.0); bar.setMaxWidth(Double.MAX_VALUE);
            box.getChildren().add(new VBox(4, new HBox(8, name, sp, amt), bar));
        }
        return box;
    }

    @Override
    protected List<String> definitions() {
        List<String> out = new ArrayList<>();
        for (Metric m : Metric.values()) out.add(m.label + " — " + m.definition);
        out.add("Best-selling products — products ranked by the line totals of completed sales (before VAT and before any loyalty discount, which is not split across products); profit uses the cost price recorded on each sale line.");
        out.add("How customers paid — the total received (VAT included, delivery included) on completed sales, grouped by payment method.");
        out.add("Comparison — the previous period is the same length immediately before (a calendar month is compared with the month before it); a % is shown only when the other period had figures.");
        return out;
    }

    @Override
    protected Drill exportDrill(DateRange range) { return Drills.sales(range); }

    // ── for tests ──
    public Overview overview() { return ov; }
    public Map<Metric, MetricCard> cards() { return cards; }
    public LineChart<String, Number> trendChart() { return trend; }
    public List<String> alertTexts() { return alertTexts; }
    public List<String> noticeTexts() { return noticeTexts; }
    public List<String> topRows() { return topRows; }
    public List<String> mixRows() { return mixRows; }
    public boolean emptyStateShown() { return emptyShown; }
    public String compareNote() { return compareNote; }
}
