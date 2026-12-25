import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.Employee;
import com.kaziflow.models.User;
import com.kaziflow.services.DispatchService;
import com.kaziflow.services.DispatchService.Status;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.views.DispatchView;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.sql.*;

/** The dispatch desk screens, driven through their own controls against a real database. */
public class DispatchViewCheck {
    static int passed, failed;
    static void check(String n, boolean ok) { if (ok) passed++; else failed++; System.out.println((ok ? "PASS " : "FAIL ") + n); }

    static void sql(String s) throws Exception { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) { st.execute(s); } }
    static String one(String q) throws Exception { try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement(); ResultSet r = st.executeQuery(q)) { return r.next() ? r.getString(1) : null; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }

    @SuppressWarnings("unchecked") static <T> T find(Parent root, String id) { root.applyCss(); root.layout(); return (T) root.lookup("#" + id); }
    static <T> T in(Dialog<?> d, String id) { return find(d.getDialogPane(), id); }
    static void press(Dialog<ButtonType> d) { ((Button) d.getDialogPane().lookupButton(d.getDialogPane().getButtonTypes().get(0))).fire(); }
    static String error(Dialog<?> d) { Label l = in(d, "dp-form-error"); return l.getText(); }
    static void type(Dialog<?> d, String id, String v) { TextField f = in(d, id); f.setText(v); }
    static void pick(ComboBox<Employee> b, String name) { b.getSelectionModel().select(b.getItems().stream().filter(e -> e.getName().equals(name)).findFirst().orElseThrow()); }

    static void snap(Scene s, String file) throws Exception {
        s.getRoot().applyCss(); s.getRoot().layout();
        WritableImage w = s.snapshot(null);
        BufferedImage b = new BufferedImage((int) w.getWidth(), (int) w.getHeight(), 2);
        for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) b.setRGB(x, y, w.getPixelReader().getArgb(x, y));
        javax.imageio.ImageIO.write(b, "png", new java.io.File(file));
    }

    static void run() throws Exception {
        DispatchView v = new DispatchView();
        Scene scene = new Scene(v.getRoot(), 980, 620);
        scene.getStylesheets().add(DispatchViewCheck.class.getResource("/styles/main.css").toExternalForm());
        Parent r = v.getRoot();
        check("board: starts empty", v.rowCount() == 0);

        Dialog<ButtonType> empty = v.newTaskDialog(); empty.show(); press(empty);
        check("new: with no task types it says where to add one", empty.isShowing() && error(empty).equals("There are no task types yet. Add one on the Task types tab."));
        empty.close();
        Dialog<ButtonType> first = v.typeDialog(null); first.show(); type(first, "dp-type-name", "Delivery");
        check("types: a new type asks for a signature unless unticked", ((CheckBox) in(first, "dp-type-signature")).isSelected());
        press(first);
        v.showBoard();
        Dialog<ButtonType> d = v.newTaskDialog(); d.show();
        press(d);
        check("new: no worker is refused and the form stays", d.isShowing() && error(d).equals("Choose a worker."));
        ComboBox<Employee> w = in(d, "dp-worker");
        check("new: inactive staff are not offered", w.getItems().size() == 2);
        pick(w, "Wafula Barasa");
        press(d);
        check("new: missing title is the service's refusal", d.isShowing() && error(d).startsWith("Give the task a short title"));
        type(d, "dp-title", "Deliver 2 bags of cement");
        type(d, "dp-customer", "Mama Njeri"); type(d, "dp-phone", "0711 222 333"); type(d, "dp-address", "Milimani, Kisumu");
        CheckBox urgent = in(d, "dp-urgent"); urgent.setSelected(true);
        DatePicker due = in(d, "dp-due"); due.setValue(java.time.LocalDate.of(2026, 12, 30));
        press(d);
        check("new: saved and closed", !d.isShowing() && "Task assigned.".equals(v.messageText()) && v.rowCount() == 1);
        check("new: every field reached the database", "Deliver 2 bags of cement|Mama Njeri|0711 222 333|Milimani, Kisumu|urgent|1".equals(
                one("SELECT title||'|'||customer_name||'|'||customer_phone||'|'||address||'|'||priority||'|'||assigned_to FROM dispatch_tasks")));
        check("new: due is the end of that local day", com.kaziflow.utils.DbTime.fromUtc(one("SELECT due_at FROM dispatch_tasks")).toString().equals("2026-12-30T23:59:59"));
        int task = Integer.parseInt(one("SELECT id FROM dispatch_tasks"));

        Dialog<ButtonType> re = v.reassignDialog(DispatchService.byId(task)); re.show();
        press(re);
        check("reassign: no worker refused", error(re).equals("Choose a worker."));
        pick(in(re, "dp-new-worker"), "Njoki Kariuki"); press(re);
        check("reassign: moved", !re.isShowing() && "2".equals(one("SELECT assigned_to FROM dispatch_tasks")));

        v.askReason = t -> null; ((Button) find(r, "dp-cancel-" + task)).fire();
        check("cancel: closing the question keeps the task", DispatchService.byId(task).status() == Status.ASSIGNED);
        v.askReason = t -> " "; ((Button) find(r, "dp-cancel-" + task)).fire();
        check("cancel: blank reason shows why", String.valueOf(v.messageText()).startsWith("Say why it is cancelled") && DispatchService.byId(task).status() == Status.ASSIGNED);

        // A worker's phone accepts, starts and completes it with a signature.
        v.showPhones();
        ((Button) find(r, "dp-pair")).fire();
        check("phones: a worker must be chosen", "Choose a worker.".equals(v.messageText()));
        pick(find(r, "dp-pair-worker"), "Njoki Kariuki");
        ((Button) find(r, "dp-pair")).fire();
        String code = ((Label) find(r, "dp-code")).getText();
        check("phones: a six-digit code is shown", code.matches("\\d{6}"));
        DispatchService.Pairing p = DispatchService.pair(code, "Tecno Spark");
        check("phones: the shown code pairs a phone", p.ok());
        int device = DispatchService.authenticate(p.token()).deviceId();
        BufferedImage ink = new BufferedImage(300, 100, BufferedImage.TYPE_INT_RGB);
        var g = ink.createGraphics(); g.setColor(java.awt.Color.WHITE); g.fillRect(0, 0, 300, 100); g.setColor(java.awt.Color.BLACK);
        g.drawPolyline(new int[]{20, 60, 100, 150, 200, 280}, new int[]{60, 20, 80, 30, 70, 40}, 6); g.dispose();
        ByteArrayOutputStream png = new ByteArrayOutputStream(); javax.imageio.ImageIO.write(ink, "png", png);
        DispatchService.workerAccept(device, 2, task, "a1");
        DispatchService.workerStart(device, 2, task, "s1");
        DispatchService.workerComplete(device, 2, task, "John Otieno", "Left at the gate", png.toByteArray(), null, null, "c1");
        check("setup: the worker completed it", DispatchService.byId(task).status() == Status.COMPLETED);

        v.showBoard();
        check("completed: no reassign or cancel", find(r, "dp-reassign-" + task) == null && find(r, "dp-cancel-" + task) == null);
        Dialog<ButtonType> det = v.detailsDialog(DispatchService.byId(task)); det.show();
        ScrollPane sp = (ScrollPane) det.getDialogPane().getContent();
        Parent body = (Parent) sp.getContent();
        check("details: signature is shown", find(body, "dp-signature") != null);
        String words = body.getChildrenUnmodifiable().stream().filter(n -> n instanceof Label).map(n -> ((Label) n).getText()).reduce("", (a, b) -> a + "\n" + b);
        check("details: recipient and note", words.contains("Received by: John Otieno") && words.contains("Left at the gate"));
        snap(det.getDialogPane().getScene(), "/tmp/work/dp-details.png");
        det.close();
        v.filterBy(Status.CANCELLED);
        check("filter: none cancelled", v.rowCount() == 0);
        v.filterBy(Status.COMPLETED);
        check("filter: the completed one", v.rowCount() == 1);
        v.filterBy(null);

        Dialog<ButtonType> n2 = v.newTaskDialog(); n2.show(); pick(in(n2, "dp-worker"), "Wafula Barasa"); type(n2, "dp-title", "Collect payment"); press(n2);
        int second = Integer.parseInt(one("SELECT MAX(id) FROM dispatch_tasks"));
        snap(scene, "/tmp/work/dp-board.png");
        v.askReason = t -> "Customer called it off"; ((Button) find(r, "dp-cancel-" + second)).fire();
        check("cancel: with a reason", DispatchService.byId(second).status() == Status.CANCELLED && "Customer called it off".equals(DispatchService.byId(second).reason()));

        v.showTypes();
        long types = v.rowCount();
        Dialog<ButtonType> ty = v.typeDialog(null); ty.show(); press(ty);
        check("types: blank name refused", error(ty).startsWith("Give the task type a name"));
        type(ty, "dp-type-name", "Meter reading"); press(ty);
        check("types: added", !ty.isShowing() && v.rowCount() == types + 1);
        int newType = Integer.parseInt(one("SELECT id FROM dispatch_task_types WHERE name='Meter reading'"));
        v.confirm = q -> false; ((Button) find(r, "dp-type-delete-" + newType)).fire();
        check("types: saying no keeps it", v.rowCount() == types + 1);
        v.confirm = q -> true; ((Button) find(r, "dp-type-delete-" + newType)).fire();
        check("types: deleted", v.rowCount() == types);
        String used = one("SELECT type_id FROM dispatch_tasks LIMIT 1");
        ((Button) find(r, "dp-type-delete-" + used)).fire();
        check("types: a used type is kept, with the reason", String.valueOf(v.messageText()).startsWith("Tasks exist of this type") && v.rowCount() == types);
        snap(scene, "/tmp/work/dp-types.png");

        v.showPhones();
        v.confirm = q -> false; ((Button) find(r, "dp-revoke-" + device)).fire();
        check("phones: saying no keeps the phone", DispatchService.authenticate(p.token()).ok());
        v.confirm = q -> true; ((Button) find(r, "dp-revoke-" + device)).fire();
        check("phones: removed phone is locked out", !DispatchService.authenticate(p.token()).ok() && find(r, "dp-revoke-" + device) == null);
        snap(scene, "/tmp/work/dp-phones.png");

        login(Integer.parseInt(one("SELECT id FROM users WHERE email='nob@x'")));
        Dialog<ButtonType> no = v.newTaskDialog(); no.show(); pick(in(no, "dp-worker"), "Wafula Barasa"); type(no, "dp-title", "Sneaky"); press(no);
        check("no permission: refused", no.isShowing() && error(no).equals("You do not have permission to assign tasks."));
        no.close();

        var module = new com.kaziflow.modules.core.DeliveryModule();
        TabPane tabs = (TabPane) module.buildView();
        tabs.getSelectionModel().select(1);
        check("delivery module: dispatch tab builds the screen", tabs.getTabs().get(1).getContent() != null);
    }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        DispatchService.ensureTables();
        var registry = com.kaziflow.modules.ModuleRegistry.getInstance();
        registry.init();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            com.kaziflow.services.PermissionGroupSetup.seed(c, registry.getAllAvailableModules().stream().map(com.kaziflow.modules.Module::getId).toList());
        }
        com.kaziflow.services.PermissionService.getInstance().setRevalidateMillis(0);
        sql("INSERT INTO employees (employee_number, name, status) VALUES ('E1','Wafula Barasa','active'),('E2','Njoki Kariuki','active'),('E3','Otieno Ouma','inactive')");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Nobody','nob@x','h',3,'active')");
        login(Integer.parseInt(one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'")));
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
