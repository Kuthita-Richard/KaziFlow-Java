// Time zones. Storage is UTC (CURRENT_TIMESTAMP); everything a person sees or filters by must be in the COMPUTER'S zone.
// Run it in several zones (tools/checks/run-timezones.sh): Africa/Nairobi (+3), America/New_York (-5/-4), Asia/Kolkata (+5:30),
// Pacific/Auckland (+12/+13), Pacific/Kiritimati (+14), Etc/GMT+12 (-12) and UTC. Sales are stored at the awkward LOCAL edges (00:30 and
// 23:30 today, the last second of yesterday, midnight tomorrow, month start and end, both sides of a Monday midnight) and every
// expectation is computed from the machine's own zone, so it holds in any zone and at any time of day. Every sale has its OWN amount
// (a power of two) so a sum identifies exactly WHICH sales were counted, not just how many.
import com.kaziflow.analytics.*;
import com.kaziflow.analytics.SalesAnalytics.Granularity;
import com.kaziflow.dao.*;
import com.kaziflow.models.Sale;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.services.AuditLog;
import com.kaziflow.services.ETIMSService;
import com.kaziflow.services.ReportExportService;
import com.kaziflow.services.ReportExportService.ReportType;
import com.kaziflow.utils.DateRange;
import com.kaziflow.utils.DbTime;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class TimeZoneCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static void sql(String s) throws SQLException { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) { st.execute(s); } }
    static long n(String q) throws SQLException { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(q)) { return rs.next() ? rs.getLong(1) : 0; } }
    static boolean near(double a, double b) { return Math.abs(a - b) < 1e-6; }
    record Item(String no, LocalDateTime local, int w) { LocalDate day() { return local.toLocalDate(); } }
    static double wsum(List<Item> items, java.util.function.Predicate<Item> p) { return items.stream().filter(p).mapToDouble(i -> i.w()).sum(); }
    static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;

    public static void main(String[] a) throws Exception {
        ZoneId zone = ZoneId.systemDefault();
        System.out.println("zone under test: " + zone + "  (UTC offset now " + ZonedDateTime.now(zone).getOffset() + ")");
        String tag = " [" + zone + "]";

        // ── pure conversions ──
        LocalDateTime edge = LocalDate.now().atTime(0, 30);
        check("DbTime: a local time stored and read back is the same local time (00:30 round trip)" + tag, DbTime.fromUtc(DbTime.toUtcText(edge)).equals(edge));
        check("DbTime.display: a full timestamp becomes local text; a date-only value, text and null are left alone" + tag,
                DbTime.display(DbTime.toUtcText(edge)).equals(edge.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))) && DbTime.display("2026-11-05").equals("2026-11-05") && DbTime.display("n/a").equals("n/a") && DbTime.display(null) == null);
        check("DbTime.fromUtc in a fixed zone: 22:00 UTC is 01:00 the next day in Nairobi, and 17:00 in New York", DbTime.fromUtc("2026-11-04 22:00:00", ZoneId.of("Africa/Nairobi")).equals(LocalDateTime.of(2026, 11, 5, 1, 0))
                && DbTime.fromUtc("2026-11-04 22:00:00", ZoneId.of("America/New_York")).equals(LocalDateTime.of(2026, 11, 4, 17, 0)));

        DatabaseManager.getInstance().initialize();
        com.kaziflow.database.SchemaMigrations.runAll();
        ETIMSService.getInstance();
        sql("INSERT INTO products (sku, name, selling_price, cost_price, stock_quantity, status) VALUES ('TZ','TZ',100,60,1000,'active')");
        sql("INSERT INTO suppliers (code, name) VALUES ('TZS','TZ supplier')");

        LocalDate today = LocalDate.now(), first = today.withDayOfMonth(1);
        LocalDate monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<Item> items = List.of(
            new Item("L1", today.atTime(0, 30), 1), new Item("L2", today.atTime(23, 30), 2), new Item("Y", today.minusDays(1).atTime(23, 59, 59), 4),
            new Item("T", today.plusDays(1).atStartOfDay(), 8), new Item("M0", first.atTime(0, 30), 16), new Item("PM", first.minusDays(1).atTime(23, 30), 32),
            new Item("W1", monday.atTime(0, 30), 64), new Item("W2", monday.minusDays(1).atTime(23, 30), 128));       // the two sides of a Monday midnight
        for (Item it : items) {
            sql("INSERT INTO sales (sale_number, subtotal, discount_amount, vat_amount, total_amount, payment_method, status, served_by, created_at) VALUES ('" + it.no()
                + "'," + it.w() + ",0,0," + it.w() + ",'cash','completed',1,'" + DbTime.toUtcText(it.local()) + "')");
            sql("INSERT INTO sale_items (sale_id, product_id, product_name, quantity, unit_price, cost_price, discount, line_total) VALUES ((SELECT id FROM sales WHERE sale_number='" + it.no()
                + "'), (SELECT id FROM products WHERE sku='TZ'),'TZ',1," + it.w() + ",0.5,0," + it.w() + ")");
        }
        long todayN = items.stream().filter(i -> i.day().equals(today)).count();
        YearMonth ym = YearMonth.from(today), prev = ym.minusMonths(1);
        double todayW = wsum(items, i -> i.day().equals(today)), monthW = wsum(items, i -> YearMonth.from(i.day()).equals(ym)), prevW = wsum(items, i -> YearMonth.from(i.day()).equals(prev));
        SaleDAO sd = new SaleDAO();

        // ── what a person SEES ──
        boolean seen = true;
        for (Item it : items) { Sale s = sd.findById((int) n("SELECT id FROM sales WHERE sale_number='" + it.no() + "'")); seen &= s != null && it.local().equals(s.getCreatedAt()); }
        check("a sale's time reads back as the LOCAL time it was made (receipts and the sales history show it)" + tag, seen);

        // ── "today" ──
        check("today's sales count and revenue are the LOCAL day's (00:30 and 23:30 today are in; 23:59:59 yesterday and 00:00 tomorrow are out)" + tag, sd.getTodayCount() == todayN && near(sd.getTodayRevenue(), todayW));
        check("the 7-day revenue starts at the local day seven days ago" + tag, near(sd.getWeekRevenue(), wsum(items, i -> !i.day().isBefore(today.minusDays(7)))));
        Map<String, Integer> expDow = new LinkedHashMap<>(); String[] names = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
        for (String d : names) expDow.put(d, 0);
        for (Item it : items) if (!it.day().isBefore(today.minusDays(6))) expDow.merge(names[it.day().getDayOfWeek().getValue() % 7], 1, Integer::sum);
        check("sales per weekday are counted on the local weekday" + tag, sd.getDailyCountsThisWeek().equals(expDow));
        // ── months ──
        check("this month's revenue is the LOCAL month's: a sale at 00:30 on the 1st is in, one at 23:30 on the last day of last month is out (Sale, Transaction and Finance paths)" + tag,
                near(sd.getMonthRevenue(ym.getYear(), ym.getMonthValue()), monthW) && near(new TransactionDAO().getMonthRevenue(), monthW)
                && near(new TransactionDAO().getRevenueForMonth(ym.getYear(), ym.getMonthValue()), monthW) && near(new TransactionDAO().getRevenueForMonth(prev.getYear(), prev.getMonthValue()), prevW));
        // ── ranges (strings the UI passes, local dates) ──
        String t = today.format(DAY);
        check("a date range of one local day finds exactly that day's sales (list, totals, daily breakdown)" + tag,
                sd.findByDateRange(t, t).stream().map(Sale::getSaleNumber).collect(java.util.stream.Collectors.toSet()).equals(items.stream().filter(i -> i.day().equals(today)).map(Item::no).collect(java.util.stream.Collectors.toSet()))
                && Set.of(sd.getRevenueAndCountForRange(t, t)[0], sd.getRevenueAndCountForRange(t, t)[1]).equals(Set.of(todayW, (double) todayN)));
        Map<String, Double> daily = sd.getDailyRevenueForRange(today.minusDays(1).format(DAY), today.plusDays(1).format(DAY)); boolean dOk = true;
        for (LocalDate d : new LocalDate[]{today.minusDays(1), today, today.plusDays(1)}) dOk &= near(daily.getOrDefault(d.format(DAY), 0.0), wsum(items, i -> i.day().equals(d)));
        check("each sale lands in its own local day in the daily breakdown (yesterday, today, tomorrow)" + tag, dOk);

        // ── analytics ──
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            DateRange one = new DateRange(today, today);
            check("analytics: a one-day period counts exactly the local day's sales (orders and net sales, by amount)" + tag, SalesAnalytics.summary(c, one).orders() == todayN && near(SalesAnalytics.summary(c, one).netSales(), todayW));
            List<SalesAnalytics.Point> days = SalesAnalytics.netSalesSeries(c, new DateRange(today.minusDays(1), today.plusDays(1)), Granularity.DAY); boolean sOk = days.size() == 3;
            for (int i = 0; i < 3 && sOk; i++) { LocalDate d = today.minusDays(1).plusDays(i); sOk &= days.get(i).start().equals(d) && near(days.get(i).value(), wsum(items, x -> x.day().equals(d))); }
            check("analytics: the daily series puts 23:59:59 yesterday, today's two edge sales and midnight tomorrow in three different local days" + tag, sOk);
            List<SalesAnalytics.Point> weeks = SalesAnalytics.netSalesSeries(c, new DateRange(monday.minusDays(7), monday.plusDays(6)), Granularity.WEEK);
            double lastWeek = wsum(items, i -> !i.day().isBefore(monday.minusDays(7)) && i.day().isBefore(monday)), thisWeek = wsum(items, i -> !i.day().isBefore(monday) && !i.day().isAfter(monday.plusDays(6)));
            check("analytics: weekly buckets are LOCAL Monday-to-Sunday weeks: 23:30 Sunday belongs to the week that ends, 00:30 Monday to the week that begins" + tag,
                    weeks.size() == 2 && weeks.get(0).start().equals(monday.minusDays(7)) && weeks.get(1).start().equals(monday) && near(weeks.get(0).value(), lastWeek) && near(weeks.get(1).value(), thisWeek) && lastWeek >= 128 && thisWeek >= 64);
            List<SalesAnalytics.Point> months = SalesAnalytics.netSalesSeries(c, new DateRange(first, today), Granularity.MONTH);
            check("analytics: the monthly bucket is the LOCAL month" + tag, months.size() == 1 && months.get(0).start().equals(first) && near(months.get(0).value(), wsum(items, i -> YearMonth.from(i.day()).equals(ym) && !i.day().isAfter(today))));
            TableData rows = Drills.sales(one).query().run(0);
            boolean shown = rows.size() == todayN; for (List<Object> r : rows.rows()) shown &= r.get(1).toString().matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}") && r.get(1).toString().startsWith(t);
            check("analytics: the rows behind a number show local times on the chosen day" + tag, shown);
            check("analytics: 'all time' starts at the first LOCAL day with a sale" + tag, SalesAnalytics.resolve(c, DateRange.ALL, today).from().equals(items.stream().map(Item::day).min(Comparator.naturalOrder()).get()));
        }

        // ── exports ──
        File dir = Files.createTempDirectory("tzexp").toFile();
        String path = new ReportExportService().exportCSVSilent(ReportType.SALES, dir.getAbsolutePath(), new DateRange(today, today));
        List<String> lines = Files.readAllLines(new File(path).toPath(), StandardCharsets.UTF_8); String body = String.join("\n", lines);
        long dataRows = lines.stream().filter(l -> l.matches("^(L1|L2|Y|T|M0|PM|W1|W2),.*")).count();
        check("the sales export for one local day contains exactly that day's sales, with their local times" + tag,
                dataRows == todayN && body.contains(items.get(0).local().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))) == items.get(0).day().equals(today));

        // ── returns, purchases (UTC timestamps) ──
        sql("INSERT INTO sale_returns (return_number, sale_id, sale_number, product_id, product_name, quantity, unit_price, refund_amount, reason, processed_by, created_at) VALUES "
          + "('RT-1',(SELECT id FROM sales WHERE sale_number='L1'),'L1',(SELECT id FROM products WHERE sku='TZ'),'TZ',1,50,50,'x',1,'" + DbTime.toUtcText(first.atTime(0, 30)) + "'),"
          + "('RT-2',(SELECT id FROM sales WHERE sale_number='L1'),'L1',(SELECT id FROM products WHERE sku='TZ'),'TZ',1,70,70,'x',1,'" + DbTime.toUtcText(first.minusDays(1).atTime(23, 30)) + "')");
        check("refunds this month: one at 00:30 on the 1st counts, one at 23:30 on the last day of last month does not" + tag, near(new SaleReturnDAO().getTotalRefundsThisMonth(), 50));
        sql("INSERT INTO purchases (purchase_number, supplier_id, subtotal, total_amount, balance, status, payment_status, created_at) VALUES "
          + "('TP-1',(SELECT id FROM suppliers WHERE code='TZS'),10,10,10,'pending','unpaid','" + DbTime.toUtcText(first.atTime(0, 30)) + "'),"
          + "('TP-2',(SELECT id FROM suppliers WHERE code='TZS'),10,10,10,'pending','unpaid','" + DbTime.toUtcText(first.minusDays(1).atTime(23, 30)) + "')");
        check("purchase orders this month use the local month" + tag, new PurchaseDAO().getMonthOrderCount() == 1);

        // ── columns that already hold a LOCAL value must NOT be shifted ──
        sql("INSERT INTO expenses (description, category, amount, expense_date) VALUES ('e-first','x',30,'" + first + "'),('e-prev','x',20,'" + first.minusDays(1) + "'),('e-today','x',7,'" + today + "')");
        double expMonth = (YearMonth.from(first).equals(ym) ? 30 : 0) + 7;
        check("expenses are dated with a plain local date and are NOT shifted (a naive fix would move them a day in a negative-offset zone): this month's total and a one-day filter" + tag,
                near(new ExpenseDAO().getMonthTotal(), expMonth) && n("SELECT COUNT(*) FROM expenses WHERE 1=1" + new DateRange(today, today).whereClause("expense_date").replace("?", "'" + today + "'")) == (first.equals(today) ? 2 : 1));
        int auditBefore = AuditLog.getTodayCount();
        sql("INSERT INTO audit_log (user_id, user_name, action, description, module, created_at) VALUES (1,'t','TZ','today1','tz','" + today.atTime(0, 30).toString().replace('T', ' ') + ":00'),"
          + "(1,'t','TZ','today2','tz','" + today.atTime(12, 0).toString().replace('T', ' ') + ":00'),"
          + "(1,'t','TZ','yesterday','tz','" + today.minusDays(1).atTime(23, 59, 59).toString().replace('T', ' ') + "')");
        check("the audit log (written in LOCAL time by the application) counts today's local entries: two today yes, 23:59:59 yesterday no (compared with TODAY'S LOCAL date, not the UTC date)" + tag, AuditLog.getTodayCount() - auditBefore == 2);
        int etimsBefore = ETIMSService.getInstance().getTotalIssuedToday();
        sql("INSERT INTO etims_serials (serial, sale_id, sale_number, sequence, status, created_at) VALUES ('Z-1',(SELECT id FROM sales WHERE sale_number='L1'),'L1',9001,'local','" + DbTime.toUtcText(today.atTime(0, 30)) + "'),"
          + "('Z-2',(SELECT id FROM sales WHERE sale_number='Y'),'Y',9002,'local','" + DbTime.toUtcText(today.minusDays(1).atTime(23, 59, 59)) + "')");
        check("eTIMS numbers issued today use the local day" + tag, ETIMSService.getInstance().getTotalIssuedToday() - etimsBefore == 1);

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
