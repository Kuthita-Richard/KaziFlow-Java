// PROBE (not a pass/fail regression): how often does a real sale fail to save while the audit log is being written by another
// connection? Reports the count and prints "N passed, M failed" where each failed sale is a failure.
import com.kaziflow.dao.SaleDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.Sale;
import com.kaziflow.models.SaleItem;
import com.kaziflow.services.AuditLog;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class TxnRaceProbe {
    static Sale sale(int pid) {
        Sale s = new Sale(); s.setCustomerName("T"); s.setSubtotal(100); s.setTotalAmount(100); s.setVatAmount(0); s.setDiscountAmount(0);
        s.setAmountPaid(100); s.setChangeAmount(0); s.setPaymentMethod("cash"); s.setStatus("completed"); s.setServedBy(1); s.setServedByName("Admin");
        SaleItem it = new SaleItem(); it.setProductId(pid); it.setProductName("P"); it.setQuantity(1); it.setUnitPrice(100); it.setCostPrice(60); it.setLineTotal(100); it.setDiscount(0);
        s.setItems(new ArrayList<>(List.of(it))); return s;
    }
    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize(); SchemaMigrations.runAll();
        int pid;
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) {
            st.execute("INSERT INTO products (sku,name,selling_price,cost_price,stock_quantity,status) VALUES ('P','P',100,60,100000,'active')");
            try (ResultSet r = st.executeQuery("SELECT id FROM products WHERE sku='P'")) { r.next(); pid = r.getInt(1); }
        }
        int n = Integer.parseInt(a.length > 0 ? a[0] : "300");
        for (boolean pressure : new boolean[]{false, true}) {
            AtomicBoolean run = new AtomicBoolean(true);
            Thread spam = new Thread(() -> { while (run.get()) { AuditLog.log("SPAM", "x"); try { Thread.sleep(1); } catch (InterruptedException e) { return; } } });
            if (pressure) spam.start();
            int failed = 0; SaleDAO d = new SaleDAO();
            for (int i = 0; i < n; i++) if (d.save(sale(pid)) == null) failed++;
            run.set(false); if (pressure) spam.join(); AuditLog.flush();
            System.out.println((pressure ? "WITH audit-write pressure: " : "quiet: ") + failed + " of " + n + " sales failed to save");
        }
        System.exit(0);
    }
}
