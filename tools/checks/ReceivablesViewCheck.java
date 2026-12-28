import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.Receivables;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.views.ReceivablesView;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import java.sql.*;
import java.time.LocalDate;

/** The Money owed screen driven through its own controls. */
public class ReceivablesViewCheck {
    static int passed, failed;
    static void check(String n, boolean ok) { if (ok) passed++; else failed++; System.out.println((ok ? "PASS " : "FAIL ") + n); }
    static void sql(String s) throws Exception { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) { st.execute(s); } }
    static String one(String q) throws Exception { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement(); ResultSet r = st.executeQuery(q)) { return r.next() ? r.getString(1) : null; } }
    @SuppressWarnings("unchecked") static <T> T find(Parent root, String id) { root.applyCss(); root.layout(); return (T) root.lookup("#" + id); }
    static <T> T in(Dialog<?> d, String id) { return find(d.getDialogPane(), id); }
    static void press(Dialog<ButtonType> d) { ((Button) d.getDialogPane().lookupButton(d.getDialogPane().getButtonTypes().get(0))).fire(); }
    static String error(Dialog<?> d) { Label l = in(d, "ar-form-error"); return l.getText(); }
    static String ageingText(ReceivablesView v) {
        javafx.scene.layout.GridPane g = find(v.getRoot(), "ar-ageing");
        if (g == null) { v.getRoot().applyCss(); v.getRoot().layout(); g = find(v.getRoot(), "ar-ageing"); }
        return g == null ? "(none)" : g.getChildren().stream().map(n -> ((Label) n).getText()).reduce("", (a, b) -> a + "|" + b);
    }
    static void snap(Scene s, String file) throws Exception {
        s.getRoot().applyCss(); s.getRoot().layout();
        WritableImage w = s.snapshot(null);
        var b = new java.awt.image.BufferedImage((int) w.getWidth(), (int) w.getHeight(), 2);
        for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) b.setRGB(x, y, w.getPixelReader().getArgb(x, y));
        javax.imageio.ImageIO.write(b, "png", new java.io.File(file));
    }

    static void run() throws Exception {
        ReceivablesView v = new ReceivablesView();
        String css = ReceivablesViewCheck.class.getResource("/styles/main.css").toExternalForm();
        Scene scene = new Scene(v.getRoot(), 940, 460);
        scene.getStylesheets().add(css);
        check("ageing lists both customers", ageingText(v).contains("X Hardware") && ageingText(v).contains("Y Stores") && ageingText(v).contains("3,800.00"));

        Dialog<ButtonType> d = v.receiveDialog(); d.getDialogPane().getStylesheets().add(css); d.show();
        press(d);
        check("customer required", d.isShowing() && error(d).equals("Choose a customer."));
        ComboBox<Receivables.Row> who = in(d, "ar-customer");
        who.getSelectionModel().select(0);
        check("largest debtor first", who.getValue().customer().equals("X Hardware"));
        TextField amount = in(d, "ar-amount");
        amount.setText("12.345"); press(d);
        check("three decimals refused", error(d).equals("Enter the amount in figures, with at most two decimals."));
        amount.setText("1,200"); press(d);
        check("saved and closed", !d.isShowing() && v.messageText().equals("RCT-0001 saved."));
        check("figures updated", ageingText(v).contains("2,600.00") && "1200.0".equals(one("SELECT amount FROM customer_receipts")));
        snap(scene, "/tmp/work/ar-light.png");
        scene.getStylesheets().add(ReceivablesViewCheck.class.getResource("/styles/dark.css").toExternalForm());
        snap(scene, "/tmp/work/ar-dark.png");

        int id = Integer.parseInt(one("SELECT id FROM customer_receipts"));
        v.askReason = r -> null; ((Button) find(v.getRoot(), "ar-reverse-" + id)).fire();
        check("closing the question keeps the receipt", "posted".equals(one("SELECT status FROM customer_receipts")));
        v.askReason = r -> "wrong customer"; ((Button) find(v.getRoot(), "ar-reverse-" + id)).fire();
        check("reversed from the screen", "reversed".equals(one("SELECT status FROM customer_receipts")) && ageingText(v).contains("3,800.00"));
        check("no reverse button after reversal", find(v.getRoot(), "ar-reverse-" + id) == null);

        Dialog<ButtonType> s = v.settingsDialog(); s.show();
        ((TextField) in(s, "ar-bands")).setText("60, 30"); press(s);
        check("bad bands explained", s.isShowing() && error(s).equals("Each band must be higher than the one before."));
        ((TextField) in(s, "ar-bands")).setText("10"); press(s);
        check("columns follow the setting", !s.isShowing() && ageingText(v).contains("1 to 10 days") && ageingText(v).contains("Over 10 days"));

        DatePicker asAt = find(v.getRoot(), "ar-asat");
        asAt.setValue(LocalDate.now().minusYears(2));
        check("an earlier date shows nothing owed then", ageingText(v).equals("(none)"));

        var module = new com.kaziflow.modules.core.DeniModule();
        TabPane tabs = (TabPane) module.buildView();
        tabs.getSelectionModel().select(1);
        check("Deni Book has the Money owed tab", tabs.getTabs().get(1).getContent() != null);
    }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry registry = ModuleRegistry.getInstance();
        registry.init();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            com.kaziflow.services.PermissionGroupSetup.seed(c, registry.getAllAvailableModules().stream().map(com.kaziflow.modules.Module::getId).toList());
        }
        User u = new User(); u.setId(Integer.parseInt(one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'"))); u.setName("admin");
        SessionManager.getInstance().login(u);
        sql("INSERT INTO customers (id, name) VALUES (1,'X Hardware'), (2,'Y Stores')");
        sql("INSERT INTO sales (sale_number,customer_id,subtotal,total_amount,amount_paid,payment_method,status,due_date,created_at) VALUES "
                + "('INV-1',1,3000,3000,0,'credit','completed',date('now','-40 days'),datetime('now','-70 days')),"
                + "('INV-2',2,800,800,0,'credit','completed',date('now','+5 days'),datetime('now','-2 days'))");
        var done = new java.util.concurrent.CountDownLatch(1);
        Platform.startup(() -> {
            try { run(); } catch (Throwable e) { check("no exception: " + e, false); e.printStackTrace(); }
            done.countDown();
        });
        if (!done.await(60, java.util.concurrent.TimeUnit.SECONDS)) check("finished in time", false);
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
