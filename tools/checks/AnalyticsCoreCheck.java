// R2 foundation: the aggregation engine (SalesAnalytics, Positions, Overview, Drills, Delta, TableData), against a dataset whose
// every expected number was worked out by hand — and every figure must reconcile with the rows behind it.
import com.kaziflow.analytics.*;
import com.kaziflow.analytics.Overview.CompareMode;
import com.kaziflow.analytics.SalesAnalytics.*;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.utils.DateRange;
import com.kaziflow.utils.KESFormatter;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;

public class AnalyticsCoreCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static boolean near(double a, double b) { return Math.abs(a - b) < 1e-6; }
    static boolean near(Double a, double b) { return a != null && Math.abs(a - b) < 1e-6; }
    static void sql(String s) throws SQLException { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) { st.execute(s); } }
    static LocalDate d(String s) { return LocalDate.parse(s); }
    static DateRange range(String a, String b) { return new DateRange(d(a), d(b)); }
    static void sale(String no, String at, double sub, double disc, double vat, double deliv, double total, String pay, String status) throws SQLException {
        sql("INSERT INTO sales (sale_number, subtotal, discount_amount, vat_amount, total_amount, delivery_charge, payment_method, status, served_by, created_at, customer_name) VALUES ('"
            + no + "'," + sub + "," + disc + "," + vat + "," + total + "," + deliv + ",'" + pay + "','" + status + "',1,'" + com.kaziflow.utils.DbTime.toUtcText(java.time.LocalDateTime.parse(at.replace(' ', 'T'))) + "','Cust " + no + "')");
    }
    static void line(String sale, String sku, String name, double qty, double price, double cost) throws SQLException {
        sql("INSERT INTO sale_items (sale_id, product_id, product_name, quantity, unit_price, cost_price, discount, line_total) VALUES ((SELECT id FROM sales WHERE sale_number='" + sale
            + "'), (SELECT id FROM products WHERE sku='" + sku + "'),'" + name + "'," + qty + "," + price + "," + cost + ",0," + qty * price + ")");
    }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        com.kaziflow.database.SchemaMigrations.runAll();

        // ── seed ──
        sql("INSERT INTO products (sku, name, selling_price, cost_price, stock_quantity, min_stock_level, status) VALUES ('P1','P1',300,200,10,5,'active'),('P2','P2',400,250,3,5,'active'),('P3','P3',200,120,0,0,'active'),('P4','P4',999,100,50,0,'inactive')");
        sale("A1", "2026-11-05 10:00:00", 1000, 0, 160, 0, 1160, "cash", "completed");
        line("A1", "P1", "P1", 2, 300, 200); line("A1", "P2", "P2", 1, 400, 250);
        sale("A2", "2026-11-05 15:00:00", 500, 58, 80, 100, 622, "mpesa", "completed");           // 58 of loyalty discount on the VAT-inclusive total = 50 without VAT
        line("A2", "P1", "P1", 1, 300, 200); line("A2", "P3", "P3", 1, 200, 120);
        sale("A3", "2026-11-20 12:00:00", 2000, 0, 320, 0, 2320, "card", "completed");
        line("A3", "P2", "P2", 5, 400, 250);
        sale("A4", "2026-11-10 12:00:00", 999, 0, 160, 0, 1159, "cash", "pending");                // not a sale yet
        sale("A5", "2026-11-11 12:00:00", 777, 0, 124, 0, 901, "cash", "refunded");               // not counted
        line("A4", "P1", "P1", 3, 333, 200);
        sale("A6", "2026-10-15 09:00:00", 1000, 0, 160, 0, 1160, "cash", "completed");            // the previous period
        line("A6", "P1", "P1", 2, 300, 200); line("A6", "P2", "P2", 1, 400, 250);
        sql("INSERT INTO sale_returns (return_number, sale_id, sale_number, product_id, product_name, quantity, unit_price, refund_amount, reason, processed_by, created_at) VALUES "
          + "('R-1',(SELECT id FROM sales WHERE sale_number='A1'),'A1',(SELECT id FROM products WHERE sku='P1'),'P1',1,300,300,'Faulty',1,'" + com.kaziflow.utils.DbTime.toUtcText(java.time.LocalDateTime.of(2026, 11, 12, 11, 0)) + "')");
        sql("INSERT INTO suppliers (code, name) VALUES ('SUP','Acme')");
        sql("INSERT INTO purchases (purchase_number, supplier_id, subtotal, total_amount, amount_paid, balance, status, payment_status, due_date) VALUES "
          + "('PO-A',(SELECT id FROM suppliers WHERE code='SUP'),500,500,0,500,'pending','unpaid','2026-10-01'),('PO-B',(SELECT id FROM suppliers WHERE code='SUP'),400,400,100,300,'pending','partial','2026-12-01'),('PO-C',(SELECT id FROM suppliers WHERE code='SUP'),200,200,200,0,'received','paid','2026-09-01')");
        sql("INSERT INTO deni_entries (name, amount, paid, status, due_date) VALUES ('X',1000,400,'partial','2026-11-01'),('Y',500,0,'unpaid',NULL),('Z',200,200,'paid','2026-10-01')");

        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            DateRange nov = range("2026-11-01", "2026-11-30"), oct = range("2026-10-01", "2026-10-31");
            // ── the period summary ──
            SalesSummary s = SalesAnalytics.summary(c, nov);
            check("orders: only the 3 completed sales (a pending and a refunded sale are not sales)", s.orders() == 3);
            check("gross sales (before VAT) 3,500; VAT 560; delivery 100; received 4,102", near(s.grossSales(), 3500) && near(s.vat(), 560) && near(s.delivery(), 100) && near(s.collected(), 4102));
            check("discounts: 58 off the VAT-inclusive total is 50 without VAT (58 / 1.16)", near(s.discounts(), 50));
            check("refunds recorded in November: 300 for 1 unit", near(s.returns(), 300) && near(s.unitsReturned(), 1));
            check("net sales = 3,500 - 50 - 300 = 3,150 (delivery and VAT are not sales)", near(s.netSales(), 3150));
            check("cost of goods: 650 + 320 + 1,250 = 2,220, less 200 for the returned unit (the cost recorded on its sale line)", near(s.cogs(), 2220) && near(s.cogsReturned(), 200) && near(s.costOfGoodsSold(), 2020));
            check("gross profit 3,150 - 2,020 = 1,130; margin 35.87%", near(s.grossProfit(), 1130) && near(s.marginPct(), 1130.0 / 3150 * 100));
            check("average basket 3,150 / 3 = 1,050; refunds 300 / 3,500 = 8.57% of sales", near(s.avgBasket(), 1050) && near(s.refundPct(), 300.0 / 3500 * 100));
            check("units sold 10, less 1 returned = 9", near(s.units(), 10) && near(s.unitsNet(), 9));
            check("cash collected = cash sales 1,160 - refunds paid out 300 = 860", near(s.cashSales(), 1160) && near(s.cashCollected(), 860));
            SalesSummary o = SalesAnalytics.summary(c, oct);
            check("October (the previous period): 1 order, net 1,000, gross profit 350, margin 35%", o.orders() == 1 && near(o.netSales(), 1000) && near(o.grossProfit(), 350) && near(o.marginPct(), 35.0));
            SalesSummary none = SalesAnalytics.summary(c, range("2025-01-01", "2025-01-31"));
            check("an empty period is all zeros, and margin / average basket / refund % are undefined (null), not 0", none.isEmpty() && near(none.netSales(), 0) && none.marginPct() == null && none.avgBasket() == null && none.refundPct() == null);
            SalesSummary one = SalesAnalytics.summary(c, range("2026-11-20", "2026-11-20"));
            check("a one-day range includes that whole day (the sale at 12:00) and nothing else", one.orders() == 1 && near(one.netSales(), 2000));
            check("the last second of a day belongs to that day, the next midnight to the next (boundary)", boundary(c));
            check("period figures are exposed by Metric, and asking for a position through them is refused", near(s.value(Metric.NET_SALES), 3150) && near(s.value(Metric.ORDERS), 3) && throwsIAE(() -> s.value(Metric.STOCK_VALUE)));

            // ── change against the comparison period ──
            Delta dn = Delta.of(s.netSales(), o.netSales());
            check("net sales +215% vs October, good when higher is better", dn.available() && near(dn.percent(), 215) && dn.text().equals("+215%") && dn.tone(true) == Delta.Tone.GOOD && dn.tone(false) == Delta.Tone.BAD);
            check("a metric where lower is better turns red when it rises (refund rate 0 → 8.6 pts)", Delta.points(s.refundPct(), 0.0).text().equals("+8.6 pts") && Delta.points(s.refundPct(), 0.0).tone(false) == Delta.Tone.BAD);
            check("nothing before: 'new' when there is a figure now, 'no change' when neither period had anything — never a percentage of zero",
                    Delta.of(5, 0).text().equals("new") && Delta.of(5, 0).percent() == null && Delta.of(0, 0).text().equals("no change") && Delta.of(0, 0).tone(true) == Delta.Tone.NEUTRAL);
            check("a fall reads as a negative percentage (−50%), and an unchanged figure as 'no change'", Delta.of(50, 100).text().equals("-50%") && Delta.of(100, 100).text().equals("no change") && Delta.points(35.0, 35.01).text().equals("no change"));

            // ── series ──
            DateRange nov2 = SalesAnalytics.resolve(c, nov, d("2026-11-25"));
            List<Point> days = SalesAnalytics.netSalesSeries(c, nov2, Granularity.DAY);
            check("daily series: 30 points, 1 Nov … 30 Nov, a quiet day is a zero point", days.size() == 30 && days.get(0).label().equals("1 Nov") && days.get(29).label().equals("30 Nov") && near(days.get(1).value(), 0));
            check("daily series: 5 Nov = 1,000 + (500 - 50) = 1,450; 12 Nov = -300 (the refund, in the month it was recorded); 20 Nov = 2,000", near(days.get(4).value(), 1450) && near(days.get(11).value(), -300) && near(days.get(19).value(), 2000));
            check("the series adds up to the period's net sales (3,150)", near(days.stream().mapToDouble(Point::value).sum(), s.netSales()));
            List<Point> weeks = SalesAnalytics.netSalesSeries(c, nov2, Granularity.WEEK);
            check("weekly series: Monday-based buckets (26 Oct, 2, 9, 16, 23, 30 Nov) = [0, 1,450, -300, 2,000, 0, 0]",
                    weeks.stream().map(Point::start).toList().equals(List.of(d("2026-10-26"), d("2026-11-02"), d("2026-11-09"), d("2026-11-16"), d("2026-11-23"), d("2026-11-30")))
                    && weeks.stream().map(p -> Math.round(p.value())).toList().equals(List.of(0L, 1450L, -300L, 2000L, 0L, 0L)));
            List<Point> months = SalesAnalytics.netSalesSeries(c, range("2026-10-01", "2026-11-30"), Granularity.MONTH);
            check("monthly series: Oct 26 = 1,000 and Nov 26 = 3,150", months.size() == 2 && months.get(0).label().equals("Oct 26") && near(months.get(0).value(), 1000) && near(months.get(1).value(), 3150));
            check("granularity follows the length: 62 days daily, 63 weekly, 370 weekly, 371 monthly",
                    SalesAnalytics.autoGranularity(range("2026-01-01", "2026-03-03")) == Granularity.DAY && SalesAnalytics.autoGranularity(range("2026-01-01", "2026-03-04")) == Granularity.WEEK
                    && SalesAnalytics.autoGranularity(range("2025-01-01", "2026-01-05")) == Granularity.WEEK && SalesAnalytics.autoGranularity(range("2025-01-01", "2026-01-06")) == Granularity.MONTH);
            DateRange allR = SalesAnalytics.resolve(c, DateRange.ALL, d("2026-11-25"));
            check("'all time' is resolved to the first completed sale … today (the pending and refunded sales do not start it)", allR.from().equals(d("2026-10-15")) && allR.to().equals(d("2026-11-25")));
            check("a year boundary: a week series across New Year starts on the Monday before 1 Jan", SalesAnalytics.netSalesSeries(c, range("2026-01-01", "2026-01-10"), Granularity.WEEK).get(0).start().equals(d("2025-12-29")));

            // ── rankings and mixes ──
            List<ProductRow> top = SalesAnalytics.topProducts(c, nov, 5, true);
            check("top products by revenue: P2 (2,400), P1 (900), P3 (200)", top.stream().map(ProductRow::name).toList().equals(List.of("P2", "P1", "P3")) && near(top.get(0).revenue(), 2400) && near(top.get(1).revenue(), 900));
            check("…with quantity, cost, profit and margin: P2 6 units, cost 1,500, profit 900, 37.5%; P3 margin 40%", near(top.get(0).qty(), 6) && near(top.get(0).cost(), 1500) && near(top.get(0).profit(), 900) && near(top.get(0).marginPct(), 37.5) && near(top.get(2).marginPct(), 40));
            check("bottom products first with best=false, and the limit applies", SalesAnalytics.topProducts(c, nov, 2, false).stream().map(ProductRow::name).toList().equals(List.of("P3", "P1")));
            List<TenderRow> mix = SalesAnalytics.paymentMix(c, nov);
            check("payment mix by money received: Card 2,320, Cash 1,160, M-Pesa 622 (labels from the master data)", mix.stream().map(TenderRow::label).toList().equals(List.of("Card", "Cash", "M-Pesa")) && near(mix.get(0).total(), 2320) && mix.get(1).orders() == 1);
            check("the mix adds up to 100% and to the money received (4,102)", near(mix.stream().mapToDouble(TenderRow::sharePct).sum(), 100) && near(mix.stream().mapToDouble(TenderRow::total).sum(), s.collected()));

            // ── positions (as of today) ──
            Positions p = Positions.now(c);
            check("stock at cost 2,750 and at selling price 4,200 for ACTIVE products only (the inactive P4 is out)", near(p.stockValueCost(), 2750) && near(p.stockValueRetail(), 4200) && p.activeProducts() == 3);
            check("low stock: P2 (3 <= 5) and P3 (0 <= 0) = 2, the same rule as the rest of the app", p.lowStock() == 2);
            check("receivables 1,100 (X 600 left + Y 500; Z is paid); payables 800 (A 500 + B 300; C is paid)", near(p.receivables(), 1100) && near(p.payables(), 800));
            check("positions are exposed by Metric, and asking for a period figure through them is refused", near(p.value(Metric.STOCK_VALUE), 2750) && near(p.value(Metric.LOW_STOCK), 2) && throwsIAE(() -> p.value(Metric.NET_SALES)));

            // ── the Overview as a whole ──
            Overview ov = Overview.load(c, nov, CompareMode.PREVIOUS_PERIOD, d("2026-11-25"));
            check("comparison ranges: previous period of November is October; same period last year is November 2025; none and all-time have none",
                    ov.compareRange().equals(oct) && Overview.compareRangeFor(nov, CompareMode.SAME_PERIOD_LAST_YEAR).equals(range("2025-11-01", "2025-11-30"))
                    && Overview.compareRangeFor(nov, CompareMode.NONE) == null && Overview.compareRangeFor(DateRange.ALL, CompareMode.PREVIOUS_PERIOD) == null);
            check("overview deltas: net sales +215%, orders +200%, gross margin +0.9 pts (35.87 vs 35.00)", ov.delta(Metric.NET_SALES).text().equals("+215%") && ov.delta(Metric.ORDERS).text().equals("+200%") && ov.delta(Metric.MARGIN).text().equals("+0.9 pts"));
            check("positions have no comparison (no delta), and neither does an undefined metric", ov.delta(Metric.STOCK_VALUE) == null && Overview.load(c, range("2025-01-01", "2025-01-31"), CompareMode.PREVIOUS_PERIOD, d("2026-11-25")).delta(Metric.MARGIN) == null);
            check("without a comparison there is no previous summary and no previous series", Overview.load(c, nov, CompareMode.NONE, d("2026-11-25")).previous() == null && Overview.load(c, nov, CompareMode.NONE, d("2026-11-25")).previousSeries() == null);
            check("the comparison series is built on the same granularity (daily for both months)", ov.granularity() == Granularity.DAY && ov.previousSeries().size() == 31 && ov.series().size() == 30);
            check("every metric has a label and a written definition, and the position metrics are flagged as 'as of today'",
                    Arrays.stream(Metric.values()).allMatch(m -> !m.label.isBlank() && m.definition.length() > 20) && Arrays.stream(Metric.values()).filter(m -> m.snapshot).count() == 4);
            List<String> alerts = ov.alerts().stream().map(Overview.Alert::text).toList();
            check("alerts come from the data: 2 low-stock products, 1 overdue supplier payment (KES 500), 1 overdue credit balance (KES 600)",
                    alerts.equals(List.of("2 products are at or below the minimum stock level", "1 supplier payment is overdue: " + KESFormatter.formatShort(500), "1 credit balance is overdue: " + KESFormatter.formatShort(600))));
            check("each alert opens the rows behind it (2, 1 and 1 rows)", ov.alerts().get(0).drill().query().run(0).size() == 2 && ov.alerts().get(1).drill().query().run(0).size() == 1 && ov.alerts().get(2).drill().query().run(0).size() == 1);
            check("nothing is overdue before the first due date, so only the low-stock alert remains (alerts are computed from 'today', not stored)", Overview.load(c, nov, CompareMode.NONE, d("2020-01-01")).alerts().size() == 1 && Overview.load(c, nov, CompareMode.NONE, d("2020-01-01")).alerts().get(0).text().startsWith("2 products"));

            // ── drill-downs reconcile with the numbers ──
            TableData sales = Drills.sales(nov).query().run(0);
            check("the sales behind 'net sales / orders': 3 rows, newest first, with the cashier and the payment label", sales.size() == 3 && sales.rows().get(0).get(0).equals("A3") && sales.rows().get(1).get(3).equals("M-Pesa") && sales.columns().size() == 10);
            check("…their 'before VAT' column adds up to gross sales (3,500) and the row count to orders (3)", near(sales.rows().stream().mapToDouble(r -> ((Number) r.get(4)).doubleValue()).sum(), s.grossSales()) && sales.size() == s.orders());
            check("…the discount column shows the VAT-free 50 on the one sale that had a discount", near(((Number) sales.rows().get(1).get(5)).doubleValue(), 50));
            TableData lines = Drills.lines(nov).query().run(0);
            check("the sold items behind gross profit: 5 lines whose profit adds up to 3,500 - 2,220 = 1,280", lines.size() == 5 && near(lines.rows().stream().mapToDouble(r -> ((Number) r.get(8)).doubleValue()).sum(), 1280));
            check("the refunds behind the refund rate: 1 row of 300, with the reason; the discounts drill: 1 row of 50",
                    Drills.returns(nov).query().run(0).size() == 1 && near(((Number) Drills.returns(nov).query().run(0).rows().get(0).get(5)).doubleValue(), 300) && "Faulty".equals(Drills.returns(nov).query().run(0).rows().get(0).get(6))
                    && Drills.discounts(nov).query().run(0).size() == 1);
            check("stock value drill: 3 active products, biggest value at cost first, adding up to 2,750", Drills.stock().query().run(0).size() == 3 && near(Drills.stock().query().run(0).rows().stream().mapToDouble(r -> ((Number) r.get(4)).doubleValue()).sum(), 2750));
            check("payables / receivables drills add up to the balances shown (800 and 1,100)", near(Drills.payables().query().run(0).rows().stream().mapToDouble(r -> ((Number) r.get(5)).doubleValue()).sum(), 800)
                    && near(Drills.receivables().query().run(0).rows().stream().mapToDouble(r -> ((Number) r.get(5)).doubleValue()).sum(), 1100));
            TableData capped = Drills.sales(nov).query().run(2);
            check("a bounded drill shows the first N rows and says it was cut; asking for all (0) is never cut", capped.size() == 2 && capped.truncated() && !Drills.sales(nov).query().run(0).truncated() && !Drills.sales(nov).query().run(3).truncated());
            check("every headline metric has a drill-down that opens", Arrays.stream(Metric.values()).allMatch(m -> { try { return ov.drill(m).query().run(10) != null; } catch (Exception e) { return false; } }));
            File f = File.createTempFile("drill", ".csv"); sales.exportCsv(f);
            List<String> csv = Arrays.asList(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).substring(1).split("\\R"));
            check("export: header + 3 rows, decimals with a dot, the cashier and payment label as shown", csv.size() == 4 && csv.get(0).startsWith("Sale,Date,Customer,Paid with,Before VAT") && csv.get(2).contains("M-Pesa") && csv.get(2).contains("500.00") && csv.get(2).contains("50.00"));
            f.delete();
            check("the export file name carries the title and the date", sales.defaultFileName(d("2026-11-25")).equals("sales_2026-11-25.csv"));

            // ── data quality: numbers are only as good as the cost prices and item lines behind them ──
            SalesAnalytics.DataQuality qn = SalesAnalytics.dataQuality(c, nov);
            check("November is clean: 5 sold items, all with a cost price, every sale has lines", qn.lines() == 5 && qn.linesWithoutCost() == 0 && qn.salesWithoutLines() == 0 && qn.clean() && ov.notices().isEmpty());
            sale("DQ1", "2026-12-10 10:00:00", 150, 0, 24, 0, 174, "cash", "completed"); line("DQ1", "P3", "P3", 1, 100, 0); line("DQ1", "P1", "P1", 1, 50, 20);
            sale("DQ2", "2026-12-12 10:00:00", 80, 0, 12.8, 0, 92.8, "cash", "completed");
            sale("DQ3", "2026-12-14 10:00:00", 60, 0, 9.6, 0, 69.6, "cash", "pending"); line("DQ3", "P3", "P3", 1, 60, 0);
            DateRange dec = range("2026-12-01", "2026-12-31");
            SalesAnalytics.DataQuality qd = SalesAnalytics.dataQuality(c, dec);
            check("December has a sold item with no cost price (1 of 2) and a sale with no lines (1); the pending sale is ignored", qd.lines() == 2 && qd.linesWithoutCost() == 1 && qd.salesWithoutLines() == 1 && !qd.clean());
            List<String> notices = Overview.load(c, dec, CompareMode.NONE, d("2026-12-31")).notices().stream().map(Overview.Alert::text).toList();
            check("…and the Overview says so in plain words, with the effect on the numbers",
                    notices.equals(List.of("1 of 2 sold items in this period have no cost price recorded, so gross profit and margin are overstated. Set a cost price on those products.",
                                           "1 sale has no item lines, so it counts in net sales but not in units, products or profit.")));
            Overview od = Overview.load(c, dec, CompareMode.NONE, d("2026-12-31"));
            check("each notice opens the rows behind it (1 item, 1 sale)", od.notices().get(0).drill().query().run(0).size() == 1 && od.notices().get(1).drill().query().run(0).size() == 1
                    && od.notices().get(0).drill().title().equals("Sold items without a cost price") && od.notices().get(1).drill().title().equals("Sales without item lines"));
            SalesSummary lineless = SalesAnalytics.summary(c, range("2026-12-12", "2026-12-12"));
            check("only a sale with no item lines in the period: net sales 80 is real, but gross profit and margin are undefined (null), not 'profit = sales, margin 100%'",
                    lineless.orders() == 1 && near(lineless.netSales(), 80) && !lineless.hasCostData() && lineless.value(Metric.GROSS_PROFIT) == null && lineless.value(Metric.MARGIN) == null && near(lineless.value(Metric.NET_SALES), 80));
            check("with sold items the profit is defined again (December whole month has items), and an empty period still has cost data to speak of (nothing sold, nothing missing)",
                    SalesAnalytics.summary(c, dec).hasCostData() && SalesAnalytics.summary(c, range("2025-01-01", "2025-01-31")).hasCostData());
            sql("DELETE FROM sale_items WHERE sale_id IN (SELECT id FROM sales WHERE sale_number LIKE 'DQ%')"); sql("DELETE FROM sales WHERE sale_number LIKE 'DQ%'");
        }
        check("TableData refuses a row whose width differs from the columns", throwsIAE(() -> new TableData("x", List.of("a", "b"), List.of(TableData.Fmt.TEXT, TableData.Fmt.TEXT), List.of(List.of((Object) 1)), false)));
        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }

    static boolean boundary(Connection c) throws SQLException {
        sale("B1", "2026-12-31 23:59:59", 10, 0, 1.6, 0, 11.6, "cash", "completed");
        sale("B2", "2027-01-01 00:00:00", 20, 0, 3.2, 0, 23.2, "cash", "completed");
        boolean ok = SalesAnalytics.summary(c, range("2026-12-31", "2026-12-31")).orders() == 1 && SalesAnalytics.summary(c, range("2027-01-01", "2027-01-01")).orders() == 1;
        sql("DELETE FROM sales WHERE sale_number IN ('B1','B2')");
        return ok;
    }
    static boolean throwsIAE(Runnable r) { try { r.run(); return false; } catch (IllegalArgumentException e) { return true; } }
}
