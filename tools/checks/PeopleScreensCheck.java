// The finished People screens: leave, attendance, the setup dialogs, and the Employees tabs that now host them.
import com.kaziflow.dao.EmployeeDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.Employee;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.LeaveService.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.views.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;

import java.sql.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

public class PeopleScreensCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static <T> T onFx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> { try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); } });
        return f.get(40, TimeUnit.SECONDS);
    }
    static Node find(Node n, String id) { if (id.equals(n.getId())) return n; if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) { Node r = find(c, id); if (r != null) return r; } return null; }
    static List<Node> all(Node n) { List<Node> out = new ArrayList<>(); walk(n, out); return out; }
    static void walk(Node n, List<Node> out) { out.add(n); if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) walk(c, out); }
    static boolean hasText(Node root, String frag) { return all(root).stream().anyMatch(n -> n instanceof Labeled l && l.getText() != null && l.getText().contains(frag)); }
    static String text(Node root, String id) { Node n = find(root, id); return n instanceof Labeled l ? l.getText() : null; }
    static boolean shown(Node n) { return n != null && n.isVisible() && n.isManaged(); }
    static void fire(Node root, String id) throws Exception { onFx(() -> { ((Button) find(root, id)).fire(); return null; }); }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static LocalDate d(String s) { return LocalDate.parse(s); }
    static Employee emp(String name) { return new EmployeeDAO().findAll().stream().filter(e -> e.getName().equals(name)).findFirst().get(); }
    static LeaveType type(String n) { return LeaveService.types(false).stream().filter(t -> t.name().equals(n)).findFirst().get(); }
    static Leave leaveOf(int empId) { return LeaveService.list(null, empId, null).get(0); }

    public static void main(String[] a) throws Exception { try { run(a); } catch (Throwable t) { t.printStackTrace(); System.exit(2); } }

    static void run(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        Platform.startup(() -> {});
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Hr','hr@x','h',3,'active'),('Clerk','clerk@x','h',3,'active'),('Nobody','nob@x','h',3,'active')");
        int hrU = one("SELECT id FROM users WHERE email='hr@x'"), clerkU = one("SELECT id FROM users WHERE email='clerk@x'"), nobU = one("SELECT id FROM users WHERE email='nob@x'");
        ModuleGrant rw = new ModuleGrant(true, true, true, false);
        admin.saveUserAccess(hrU, Set.of(admin.savePosition(null, "HR", "", Map.of("employees", rw), Set.of(), Set.of("approve_leave"))), null);
        admin.saveUserAccess(clerkU, Set.of(admin.savePosition(null, "Clerk", "", Map.of("employees", rw), Set.of(), Set.of())), null);
        admin.saveUserAccess(nobU, Set.of(), null);
        sql("INSERT OR IGNORE INTO departments (name) VALUES ('Sales'),('Admin')");
        int sales = one("SELECT id FROM departments WHERE name='Sales'"), adm = one("SELECT id FROM departments WHERE name='Admin'");
        sql("INSERT INTO employees (employee_number, name, status, user_id, department_id) VALUES ('E1','Amina Hassan','active'," + hrU + "," + sales + "),('E2','Brian Otieno','active',NULL," + sales + "),('E3','Dina Wekesa','active',NULL," + adm + "),('E4','Chege Mwangi','inactive',NULL," + adm + ")");
        Employee amina = emp("Amina Hassan"), brian = emp("Brian Otieno"), dina = emp("Dina Wekesa");
        login(adminU);
        LeaveType annual = type("Annual");
        LeaveService.saveType(annual.id(), "Annual", 21.0, false, true, true);

        // ================= Employees page: the tabs now host the real screens =================
        EmployeesView ev = onFx(EmployeesView::new);
        Node evRoot = ev.getRoot();
        onFx(() -> { ((Button) all(evRoot).stream().filter(n -> n instanceof Button b && "Attendance".equals(b.getText())).findFirst().get()).fire(); return null; });
        check("the Attendance tab hosts the real attendance screen (its buttons are there)", onFx(() -> find(evRoot, "at-markall") != null && find(evRoot, "at-record") != null));
        check("with NOTHING recorded every employee reads 'Not recorded': no invented 'late', 'on leave' or times", onFx(() -> text(evRoot, "at-status-" + amina.getId()).equals("Not recorded") && text(evRoot, "at-status-" + brian.getId()).equals("Not recorded") && text(evRoot, "at-status-" + dina.getId()).equals("Not recorded")
                && text(evRoot, "at-in-" + amina.getId()).equals("—") && !hasText(evRoot, "Late  ") && text(evRoot, "at-stat-unrecorded").equals("3") && text(evRoot, "at-stat-late").equals("0") && text(evRoot, "at-stat-leave").equals("0")));
        onFx(() -> { ((Button) all(evRoot).stream().filter(n -> n instanceof Button b && "Leave Requests".equals(b.getText())).findFirst().get()).fire(); return null; });
        check("the Leave tab hosts the real leave screen", onFx(() -> find(evRoot, "lv-record") != null && find(evRoot, "lv-tab-balances") != null));

        // ================= leave: record =================
        LeaveRequestView lv = onFx(LeaveRequestView::new);
        Node lroot = lv.getRoot();
        check("no leave yet: the honest empty message; stats 0, 0, 0 and 'nobody' on leave", onFx(() -> find(lroot, "lv-empty") != null && text(lroot, "lv-empty").contains("No leave has been recorded yet") && text(lroot, "lv-stat-waiting").equals("0") && text(lroot, "lv-stat-today").equals("0") && text(lroot, "lv-stat-days").equals("0") && hasText(lroot, "nobody")));
        login(clerkU);
        int[] saved = {0};
        LeaveRequestView.RecordForm form = onFx(() -> new LeaveRequestView.RecordForm(() -> saved[0]++));
        check("an empty form invites a choice and cannot be saved", onFx(() -> form.previewText().contains("Choose") && !form.canSave()));
        onFx(() -> { form.choose(brian, annual, d("2027-03-01"), d("2027-03-05")); return null; });
        check("Brian, Annual, Mon 1 - Fri 5 Mar 2027: '5 days counted · 16 days left after this', save enabled", onFx(() -> form.previewText().equals("5 days counted  ·  16 days left after this") && form.canSave()));
        onFx(() -> { form.choose(brian, annual, d("2027-03-06"), d("2027-03-07")); return null; });
        check("a weekend alone: the preview says there are no working days and Save is disabled", onFx(() -> form.previewText().contains("no working days") && !form.canSave()));
        check("saving a request that the preview refuses shows the reason and saves nothing", onFx(() -> form.save()) == null && form.errorText() != null && form.errorText().contains("no working days") && one("SELECT COUNT(*) FROM leave_requests") == 0 && saved[0] == 0);
        onFx(() -> { form.choose(brian, annual, d("2027-03-01"), d("2027-03-05")); return null; });
        Integer rid = onFx(() -> form.save());
        check("Brian's request is saved (pending, 5 days) and the screen is told", rid != null && saved[0] == 1 && LeaveService.byId(rid).days() == 5 && LeaveService.byId(rid).status() == Status.PENDING);
        onFx(() -> { form.choose(brian, annual, d("2027-03-04"), d("2027-03-09")); return null; });
        check("a request that overlaps Brian's waiting leave: the preview names the dates in red and Save is disabled", onFx(() -> form.previewText().contains("overlaps") && form.previewText().contains("2027-03-01") && !form.canSave()));
        onFx(() -> { form.choose(amina, annual, d("2027-03-08"), d("2027-03-09")); return form.save(); });
        onFx(() -> { form.choose(dina, annual, d("2027-03-01"), d("2027-03-02")); return form.save(); });
        check("Amina (Mar 8-9, 2 days) and Dina (Mar 1-2, 2 days) recorded too: 3 requests", one("SELECT COUNT(*) FROM leave_requests WHERE status='pending'") == 3);
        onFx(() -> { form.choose(brian, annual, d("2027-03-01"), d("2027-03-05")); return null; });
        check("the form offers only ACTIVE employees (Amina, Brian, Dina: 3, never Chege) and only leave types that are in use", onFx(() -> { @SuppressWarnings("unchecked") ComboBox<Employee> ce = (ComboBox<Employee>) find(form, "lv-emp"); @SuppressWarnings("unchecked") ComboBox<LeaveType> ct = (ComboBox<LeaveType>) find(form, "lv-type");
                return ce.getItems().size() == 3 && ce.getItems().stream().noneMatch(e -> e.getName().startsWith("Chege")) && ct.getItems().size() == LeaveService.types(true).size() && ct.getItems().stream().allMatch(LeaveType::active); }));
        Dialog<ButtonType> recDlg = onFx(() -> lv.recordDialog(null));
        check("the Record Leave window holds the form", onFx(() -> recDlg.getDialogPane().getContent() instanceof LeaveRequestView.RecordForm && recDlg.getTitle().equals("Record Leave")));

        // ================= leave: the list =================
        onFx(() -> { lv.showRequests(); return null; });
        check("the list shows the three waiting requests; the 'Waiting' stat says 3 and 'needs a decision'", onFx(() -> lv.rowCount() == 3 && text(lroot, "lv-stat-waiting").equals("3") && hasText(lroot, "needs a decision")));
        Leave lb = leaveOf(brian.getId()), la = leaveOf(amina.getId()), ld = leaveOf(dina.getId());
        check("a row names the person, the type, the dates, the days", onFx(() -> hasText(lroot, "Brian Otieno  ·  Annual") && hasText(lroot, "01 Mar 2027 → 05 Mar 2027") && hasText(lroot, "5 days")));
        check("the status shows 'Waiting' with Approve and Refuse buttons", onFx(() -> text(lroot, "lv-status-" + lb.id()).equals("Waiting") && find(lroot, "lv-approve-" + lb.id()) != null && find(lroot, "lv-refuse-" + lb.id()) != null));
        check("the clerk (no approve-leave permission): Approve is refused with a visible message and nothing changes", onFx(() -> lv.approve(lb)) != null && onFx(() -> lv.messageText() != null && lv.messageText().contains("permission")) && LeaveService.byId(lb.id()).status() == Status.PENDING);
        login(hrU);
        check("HR may not approve her own leave (Amina is HR's record): refused, 'own leave'", onFx(() -> lv.approve(la)) != null && onFx(() -> lv.messageText().contains("own leave")));
        onFx(() -> { lv.askReason = l -> null; return null; });
        fire(lroot, "lv-refuse-" + ld.id());
        check("'Refuse…' with the reason window cancelled changes nothing (and shows no message)", LeaveService.byId(ld.id()).status() == Status.PENDING && onFx(() -> lv.messageText() == null));
        check("refusing with too short a reason is refused by the service and the message is shown", onFx(() -> lv.refuse(ld, "no")) != null && onFx(() -> lv.messageText() != null && lv.messageText().contains("why")));
        onFx(() -> { lv.askReason = l -> "Month-end close"; return null; });
        fire(lroot, "lv-refuse-" + ld.id());
        check("refused with a reason: the row shows 'Refused by Hr' and 'Reason: Month-end close'", LeaveService.byId(ld.id()).status() == Status.REJECTED && onFx(() -> text(lroot, "lv-status-" + ld.id()).equals("Refused by Hr") && text(lroot, "lv-reason-" + ld.id()).equals("Reason: Month-end close")));
        check("(HR's own request fails again, leaving an error on screen)", onFx(() -> lv.approve(la)) != null && onFx(() -> lv.messageText() != null));
        check("HR approves Brian's: 'Approved by Hr'; waiting falls to 1; the old error is gone", onFx(() -> lv.approve(lb)) == null && onFx(() -> text(lroot, "lv-status-" + lb.id()).equals("Approved by Hr") && text(lroot, "lv-stat-waiting").equals("1") && lv.messageText() == null && find(lroot, "lv-approve-" + lb.id()) == null));
        // filters
        onFx(() -> { lv.filter(Status.PENDING, null); return null; });
        check("filter Waiting: only Amina's", onFx(() -> lv.rowCount() == 1 && find(lroot, "lv-row-" + la.id()) != null));
        onFx(() -> { lv.filter(Status.REJECTED, null); return null; });
        check("filter Refused: only Dina's", onFx(() -> lv.rowCount() == 1 && find(lroot, "lv-row-" + ld.id()) != null));
        onFx(() -> { lv.filter(Status.APPROVED, type("Sick").id()); return null; });
        check("approved Sick leave: none, so 'No leave matches these filters.'", onFx(() -> lv.rowCount() == 0 && text(lroot, "lv-empty").equals("No leave matches these filters.")));
        fire(lroot, "lv-filter-clear");
        check("clearing the filters shows all 3 again", onFx(() -> lv.rowCount() == 3));
        @SuppressWarnings("unchecked") ComboBox<String> sf = (ComboBox<String>) onFx(() -> find(lroot, "lv-filter-status"));
        onFx(() -> { sf.getSelectionModel().select(1); return null; });
        check("the Status dropdown: 'Waiting' shows only Amina's request", onFx(() -> lv.rowCount() == 1 && find(lroot, "lv-row-" + la.id()) != null));
        @SuppressWarnings("unchecked") ComboBox<String> sf2 = (ComboBox<String>) onFx(() -> find(lroot, "lv-filter-status"));
        onFx(() -> { sf2.getSelectionModel().select(2); return null; });
        check("'Approved' shows only Brian's (and nobody else's)", onFx(() -> lv.rowCount() == 1 && find(lroot, "lv-row-" + lb.id()) != null));
        @SuppressWarnings("unchecked") ComboBox<String> sf3 = (ComboBox<String>) onFx(() -> find(lroot, "lv-filter-status"));
        onFx(() -> { sf3.getSelectionModel().select(3); return null; });
        check("'Refused' shows only Dina's", onFx(() -> lv.rowCount() == 1 && find(lroot, "lv-row-" + ld.id()) != null));
        @SuppressWarnings("unchecked") ComboBox<String> sf4 = (ComboBox<String>) onFx(() -> find(lroot, "lv-filter-status"));
        onFx(() -> { sf4.getSelectionModel().select(0); return null; });
        check("'All' shows all 3", onFx(() -> lv.rowCount() == 3));
        @SuppressWarnings("unchecked") ComboBox<LeaveType> tf = (ComboBox<LeaveType>) onFx(() -> find(lroot, "lv-filter-type"));
        onFx(() -> { tf.setValue(type("Sick")); return null; });
        check("the Type dropdown: Sick has no requests -> 'No leave matches these filters.'", onFx(() -> lv.rowCount() == 0 && text(lroot, "lv-empty").equals("No leave matches these filters.")));
        fire(lroot, "lv-filter-clear");
        // today
        sql("INSERT INTO leave_requests (employee_id, leave_type, leave_type_id, start_date, end_date, days_count, status) VALUES (" + dina.getId() + ", 'Annual', " + annual.id() + ", '" + LocalDate.now() + "', '" + LocalDate.now() + "', 1, 'approved')");
        onFx(() -> { lv.showRequests(); return null; });
        check("someone with approved leave today: 'On leave today' is 1 and its note names exactly Dina", onFx(() -> text(lroot, "lv-stat-today").equals("1") && text(lroot, "lv-stat-today-note").equals("Dina Wekesa")));
        sql("INSERT INTO employees (employee_number, name, status) VALUES ('E9','Eve Atieno','active')");
        int eve = one("SELECT id FROM employees WHERE employee_number='E9'");
        for (int person : new int[]{amina.getId(), brian.getId(), eve}) sql("INSERT INTO leave_requests (employee_id, leave_type, leave_type_id, start_date, end_date, days_count, status) VALUES (" + person + ", 'Annual', " + annual.id() + ", '" + LocalDate.now() + "', '" + LocalDate.now() + "', 1, 'approved')");
        onFx(() -> { lv.showRequests(); return null; });
        check("four people on leave today: the note lists the first three by name and '+1 more'", onFx(() -> text(lroot, "lv-stat-today").equals("4") && text(lroot, "lv-stat-today-note").equals("Amina Hassan, Brian Otieno, Dina Wekesa +1 more")));
        sql("DELETE FROM leave_requests WHERE employee_id IN (" + amina.getId() + "," + brian.getId() + "," + eve + ") AND start_date = '" + LocalDate.now() + "'");
        sql("DELETE FROM employees WHERE id = " + eve);
        onFx(() -> { lv.showRequests(); return null; });
        check("'Approved days' equals what the service counts for this year", onFx(() -> text(lroot, "lv-stat-days").equals(String.valueOf(LeaveService.approvedDays(LocalDate.now().getYear())))));

        // ================= leave: balances =================
        onFx(() -> { lv.showBalances(2027); return null; });
        check("Balances: every ACTIVE person x every type with a limit; Brian 'Annual (21)': 16 left of 21 after his 5 approved days", onFx(() -> text(lroot, "lv-bal-" + brian.getId() + "-" + annual.id()).equals("16 left of 21") && hasText(lroot, "Annual (21)")));
        check("Amina has 2 waiting days: '19 left of 21 (2 waiting)'; Dina's Mar 1-2 was refused: '21 left of 21'", onFx(() -> text(lroot, "lv-bal-" + amina.getId() + "-" + annual.id()).equals("19 left of 21 (2 waiting)") && text(lroot, "lv-bal-" + dina.getId() + "-" + annual.id()).equals("21 left of 21")));
        check("the inactive employee has no balance row", one("SELECT COUNT(*) FROM employees WHERE status='inactive'") == 1 && onFx(() -> !hasText(lroot, "Chege")));
        @SuppressWarnings("unchecked") ComboBox<Integer> yc = (ComboBox<Integer>) onFx(() -> find(lroot, "lv-year"));
        onFx(() -> { yc.setValue(2028); return null; });
        check("the Year dropdown: 2028 -> 21 left of 21 for Brian (2027's days do not count in 2028)", onFx(() -> text(lroot, "lv-bal-" + brian.getId() + "-" + annual.id()).equals("21 left of 21")));
        onFx(() -> { lv.showBalances(2027); return null; });
        sql("UPDATE leave_types SET days_per_year = NULL");
        onFx(() -> { lv.showBalances(2027); return null; });
        check("with no leave type limited there are no balances, and the screen says where to set one", onFx(() -> find(lroot, "lv-no-limits") != null && text(lroot, "lv-no-limits").contains("Settings")));
        sql("UPDATE leave_types SET days_per_year = 21 WHERE name = 'Annual'");

        // ================= setup dialogs =================
        login(adminU);
        Dialog<ButtonType> td = onFx(LeaveSetupDialogs::typesDialog); Node troot = td.getDialogPane().getContent();
        check("leave types dialog lists the types with their limits and rules", onFx(() -> find(troot, "ls-type-" + annual.id()) != null && hasText(troot, "21 days a year  ·  working days  ·  paid") && hasText(troot, "Maternity")));
        onFx(() -> { ((TextField) find(troot, "ls-name")).setText("Compassionate"); ((TextField) find(troot, "ls-days")).setText("abc"); return null; }); fire(troot, "ls-save");
        check("days that are not a number are refused with a message", onFx(() -> shown(find(troot, "ls-error")) && text(troot, "ls-error").contains("must be a number")) && LeaveService.types(false).stream().noneMatch(t -> t.name().equals("Compassionate")));
        onFx(() -> { ((TextField) find(troot, "ls-days")).setText("5"); ((CheckBox) find(troot, "ls-calendar")).setSelected(true); ((CheckBox) find(troot, "ls-paid")).setSelected(false); return null; }); fire(troot, "ls-save");
        LeaveType comp = type("Compassionate");
        check("saved: 5 days, calendar days, unpaid; the list shows it; the form resets", comp.daysPerYear() == 5.0 && comp.calendarDays() && !comp.paid() && onFx(() -> hasText(troot, "5 days a year  ·  calendar days  ·  unpaid") && ((TextField) find(troot, "ls-name")).getText().isEmpty() && text(troot, "ls-form-title").equals("Add a leave type")));
        fire(troot, "ls-edit-" + comp.id());
        check("Edit fills the form (name, days, calendar, unpaid)", onFx(() -> ((TextField) find(troot, "ls-name")).getText().equals("Compassionate") && ((TextField) find(troot, "ls-days")).getText().equals("5") && ((CheckBox) find(troot, "ls-calendar")).isSelected() && !((CheckBox) find(troot, "ls-paid")).isSelected() && text(troot, "ls-form-title").equals("Edit leave type")));
        onFx(() -> { ((TextField) find(troot, "ls-days")).setText(""); return null; }); fire(troot, "ls-save");
        check("emptying 'days' means no limit: the type has no limit and is still the same row", type("Compassionate").daysPerYear() == null && type("Compassionate").id() == comp.id());
        onFx(() -> { ((TextField) find(troot, "ls-name")).setText("annual"); return null; }); fire(troot, "ls-save");
        check("a name that already exists (any capitals) is refused with the service's message", onFx(() -> shown(find(troot, "ls-error")) && text(troot, "ls-error").contains("already exists")));
        fire(troot, "ls-clear");
        check("Clear empties the form and hides the error", onFx(() -> !shown(find(troot, "ls-error")) && ((TextField) find(troot, "ls-name")).getText().isEmpty() && text(troot, "ls-form-title").equals("Add a leave type")));
        boolean[] asked = {false}; LeaveSetupDialogs.confirmDelete = m -> { asked[0] = true; return false; };
        fire(troot, "ls-delete-" + comp.id());
        check("delete not confirmed: the type stays", asked[0] && type("Compassionate") != null);
        LeaveSetupDialogs.confirmDelete = m -> true;
        fire(troot, "ls-delete-" + comp.id());
        check("delete confirmed: an unused type is gone from data and list", LeaveService.types(false).stream().noneMatch(t -> t.name().equals("Compassionate")) && onFx(() -> find(troot, "ls-type-" + comp.id()) == null));
        fire(troot, "ls-delete-" + annual.id());
        check("a type with requests cannot be deleted: the message says to switch it off", onFx(() -> shown(find(troot, "ls-error")) && text(troot, "ls-error").contains("Switch it off")) && type("Annual") != null);
        login(clerkU);
        Dialog<ButtonType> tdClerk = onFx(LeaveSetupDialogs::typesDialog);
        check("without the setup permission the dialog shows only a permission message", onFx(() -> find(tdClerk.getDialogPane().getContent(), "ls-noperm") != null && find(tdClerk.getDialogPane().getContent(), "ls-type-" + annual.id()) == null));
        login(adminU);
        // holidays
        Dialog<ButtonType> hd = onFx(LeaveSetupDialogs::holidaysDialog); Node hroot = hd.getDialogPane().getContent();
        check("holidays: none yet, the honest message", onFx(() -> find(hroot, "lh-none") != null));
        fire(hroot, "lh-add");
        check("adding with no date refused (message shown)", onFx(() -> shown(find(hroot, "lh-error")) && text(hroot, "lh-error").contains("date")));
        onFx(() -> { ((DatePicker) find(hroot, "lh-date")).setValue(d("2027-03-03")); ((TextField) find(hroot, "lh-name")).setText("Test Day"); ((CheckBox) find(hroot, "lh-yearly")).setSelected(true); return null; }); fire(hroot, "lh-add");
        Holiday th = LeaveService.holidays().get(0);
        check("a yearly holiday is added and listed '(every year)'; the form clears", LeaveService.holidays().size() == 1 && th.yearly() && onFx(() -> hasText(hroot, "2027-03-03  ·  Test Day  (every year)") && ((TextField) find(hroot, "lh-name")).getText().isEmpty()));
        check("it takes effect at once: Mon 1 - Fri 5 Mar 2027 is now 4 working days, not 5", LeaveService.daysFor(annual, d("2027-03-01"), d("2027-03-05")) == 4);
        onFx(() -> { ((DatePicker) find(hroot, "lh-date")).setValue(d("2027-03-03")); ((TextField) find(hroot, "lh-name")).setText("test day"); return null; }); fire(hroot, "lh-add");
        check("the same holiday again is refused", onFx(() -> shown(find(hroot, "lh-error")) && text(hroot, "lh-error").contains("already listed")) && LeaveService.holidays().size() == 1);
        LeaveSetupDialogs.confirmDelete = m -> false; fire(hroot, "lh-del-" + th.id());
        check("holiday delete not confirmed: the holiday stays", LeaveService.holidays().size() == 1);
        LeaveSetupDialogs.confirmDelete = m -> true; fire(hroot, "lh-del-" + th.id());
        check("delete confirmed: the holiday is gone (and Mar 1-5 is 5 working days again)", LeaveService.holidays().isEmpty() && LeaveService.daysFor(annual, d("2027-03-01"), d("2027-03-05")) == 5);
        // working week
        Dialog<ButtonType> wd = onFx(LeaveSetupDialogs::workWeekDialog); Node wroot = wd.getDialogPane().getContent();
        check("working week dialog shows Monday-Friday ticked, the weekend not, late 08:30, self-approval off", onFx(() -> ((CheckBox) find(wroot, "ww-1")).isSelected() && ((CheckBox) find(wroot, "ww-5")).isSelected() && !((CheckBox) find(wroot, "ww-6")).isSelected() && !((CheckBox) find(wroot, "ww-7")).isSelected()
                && ((TextField) find(wroot, "ww-late")).getText().equals("08:30") && !((CheckBox) find(wroot, "ww-self")).isSelected()));
        ButtonType saveT = wd.getDialogPane().getButtonTypes().stream().filter(b -> b.getText().equals("Save")).findFirst().get();
        Button saveBtn = (Button) onFx(() -> wd.getDialogPane().lookupButton(saveT)); boolean[] reached = {false};
        onFx(() -> { saveBtn.addEventHandler(javafx.event.ActionEvent.ACTION, evt -> reached[0] = true); return null; });
        onFx(() -> { ((CheckBox) find(wroot, "ww-5")).setSelected(false); ((CheckBox) find(wroot, "ww-6")).setSelected(true); ((TextField) find(wroot, "ww-late")).setText("25:99"); return null; });
        onFx(() -> { saveBtn.fire(); return null; });
        check("a bad late time: nothing at all is saved (the working days are unchanged, not half-saved), the message is shown, the dialog stays open", !reached[0] && LeaveService.workDays().contains(DayOfWeek.FRIDAY) && !LeaveService.workDays().contains(DayOfWeek.SATURDAY) && AttendanceService.lateAfter().toString().equals("08:30") && onFx(() -> shown(find(wroot, "ww-error")) && text(wroot, "ww-error").contains("hours and minutes")));
        onFx(() -> { ((TextField) find(wroot, "ww-late")).setText("09:00"); ((CheckBox) find(wroot, "ww-self")).setSelected(true); saveBtn.fire(); return null; });
        check("valid: working days Mon-Thu + Sat, late after 09:00, self-approval on; the dialog's own handler runs (closes)", reached[0] && LeaveService.workDays().equals(EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY)) && AttendanceService.lateAfter().toString().equals("09:00") && LeaveService.selfApprovalAllowed());
        Dialog<ButtonType> wd2 = onFx(LeaveSetupDialogs::workWeekDialog); Node w2 = wd2.getDialogPane().getContent();
        check("opening the dialog again shows what was SAVED: Friday off, Saturday on, late 09:00, self-approval on", onFx(() -> !((CheckBox) find(w2, "ww-5")).isSelected() && ((CheckBox) find(w2, "ww-6")).isSelected() && ((CheckBox) find(w2, "ww-1")).isSelected()
                && ((TextField) find(w2, "ww-late")).getText().equals("09:00") && ((CheckBox) find(w2, "ww-self")).isSelected()));
        onFx(() -> { for (int i = 1; i <= 7; i++) ((CheckBox) find(wroot, "ww-" + i)).setSelected(false); saveBtn.fire(); return null; });
        check("no working day chosen is refused and changes nothing", onFx(() -> shown(find(wroot, "ww-error")) && text(wroot, "ww-error").contains("at least one working day")) && LeaveService.workDays().contains(DayOfWeek.SATURDAY));
        // restore
        LeaveService.saveWorkDays(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)); AttendanceService.saveLateAfter("08:30"); LeaveService.saveSelfApproval(false);

        // ================= dates read and shown day-first =================
        AttendanceView avDates = onFx(AttendanceView::new);
        DatePicker dp = (DatePicker) onFx(() -> find(avDates.getRoot(), "at-date"));
        check("the date pickers show 4 Nov 2026 style and read typed dates day-first (30/11/2026 is 30 November, never month 30)", dp.getConverter().toString(d("2026-11-30")).equals("30 Nov 2026") && dp.getConverter().fromString("30/11/2026").equals(d("2026-11-30"))
                && dp.getConverter().fromString("4 Nov 2026").equals(d("2026-11-04")) && dp.getConverter().fromString("11/10/2026").equals(d("2026-10-11")) && dp.getConverter().fromString("") == null);
        DatePicker lvStart = (DatePicker) onFx(() -> find(new LeaveRequestView.RecordForm(null), "lv-start"));
        check("the leave form's day pickers follow the same convention", lvStart.getConverter().toString(d("2027-03-01")).equals("1 Mar 2027") && lvStart.getConverter().fromString("01/03/2027").equals(d("2027-03-01")));
        // ================= attendance =================
        login(clerkU);
        sql("DELETE FROM leave_requests WHERE start_date = '" + LocalDate.now() + "'");
        sql("INSERT INTO leave_requests (employee_id, leave_type, leave_type_id, start_date, end_date, days_count, status) VALUES (" + dina.getId() + ", 'Annual', " + annual.id() + ", '" + LocalDate.now() + "', '" + LocalDate.now() + "', 1, 'approved')");
        AttendanceView av = onFx(AttendanceView::new); Node aroot = av.getRoot();
        check("attendance opens on today; the three active people are listed; the inactive one is not", onFx(() -> av.date().equals(LocalDate.now()) && av.rowCount() == 3 && !hasText(aroot, "Chege")));
        check("Dina has approved leave today: 'On leave (approved)' straight from the leave records; the others 'Not recorded'; stats 1 on leave, 2 not recorded", onFx(() -> text(aroot, "at-status-" + dina.getId()).equals("On leave (approved)") && text(aroot, "at-status-" + amina.getId()).equals("Not recorded")
                && text(aroot, "at-stat-leave").equals("1") && text(aroot, "at-stat-unrecorded").equals("2") && text(aroot, "at-stat-present").equals("0")));
        check("the 'Late' card says what the cut-off is (08:30), from the setting", onFx(() -> hasText(aroot, "checked in after 08:30")));
        boolean[] ask = {false}; String[] askedText = {null};
        onFx(() -> { av.confirmMarkAll = m -> { ask[0] = true; askedText[0] = m; return false; }; return null; });
        check("Mark Everyone Present, person says no: nothing is recorded; the question said what would happen (2 present, 1 on approved leave, no times made up)", onFx(() -> av.markAll()) == null && ask[0] && askedText[0].contains("2 people as present") && askedText[0].contains("1 as on approved leave") && askedText[0].contains("No check-in or check-out times are made up") && one("SELECT COUNT(*) FROM attendance") == 0);
        onFx(() -> { av.confirmMarkAll = m -> true; return null; });
        AttendanceService.MarkResult mr = onFx(() -> av.markAll());
        check("confirmed: Amina and Brian present, Dina on leave; the screen says 'Marked 2 present, 1 on leave; 0 were already recorded.'", mr != null && mr.marked() == 2 && mr.onLeave() == 1 && onFx(() -> av.infoText().equals("Marked 2 present, 1 on leave; 0 were already recorded.") && text(aroot, "at-status-" + amina.getId()).equals("Present") && text(aroot, "at-status-" + dina.getId()).equals("On leave")));
        check("the stat cards after marking: Present 2, Late 0, Absent 0, On leave 1, Not recorded 0", onFx(() -> text(aroot, "at-stat-present").equals("2") && text(aroot, "at-stat-late").equals("0") && text(aroot, "at-stat-absent").equals("0") && text(aroot, "at-stat-leave").equals("1") && text(aroot, "at-stat-unrecorded").equals("0")));
        check("nobody got a time they did not have: in/out are '—' and hours '—'", onFx(() -> text(aroot, "at-in-" + amina.getId()).equals("—") && text(aroot, "at-out-" + amina.getId()).equals("—") && text(aroot, "at-hours-" + amina.getId()).equals("—")));
        check("a second 'mark everyone' just says everyone is already recorded and asks nothing", onFx(() -> { ask[0] = false; return av.markAll(); }) == null && !ask[0] && onFx(() -> av.infoText().contains("already recorded")));
        // record form
        AttendanceView.RecordForm rf = onFx(() -> new AttendanceView.RecordForm(null));
        onFx(() -> { rf.fill(brian, LocalDate.now(), null, "08:35", "", "front desk"); return null; });
        check("typing a check-in AFTER the cut-off suggests 'late'; before it, 'present'; '8:05' (no leading zero) is understood", onFx(() -> rf.statusValue().equals("late")) && onFx(() -> { rf.fill(brian, LocalDate.now(), null, "08:25", "", null); return rf.statusValue(); }).equals("present") && onFx(() -> { rf.fill(brian, LocalDate.now(), null, "8:05", "", null); return rf.statusValue(); }).equals("present"));
        onFx(() -> { rf.fill(brian, LocalDate.now(), "absent", "08:35", "", null); return null; });
        check("a status the person chose ('absent') is not overridden by the suggestion", onFx(() -> rf.statusValue().equals("absent")));
        onFx(() -> { rf.fill(brian, LocalDate.now(), "present", "8.05pm", "", null); return null; });
        check("a check-in that is not a time is refused with a clear message (not silently ignored)", onFx(() -> rf.save()) != null && rf.errorText().contains("check-in time"));
        onFx(() -> { rf.fill(brian, LocalDate.now(), "present", "17:00", "08:00", null); return null; });
        check("a check-out before the check-in: the service's message is shown", onFx(() -> rf.save()) != null && rf.errorText().contains("after the check-in"));
        onFx(() -> { rf.fill(brian, LocalDate.now(), "present", "08:35", "", "front desk"); return null; });
        check("saved: Brian is late, in 08:35", onFx(() -> rf.save()) == null && onFx(() -> { av.selectDate(LocalDate.now()); return text(aroot, "at-status-" + brian.getId()); }).equals("Late") && onFx(() -> text(aroot, "at-in-" + brian.getId())).equals("08:35"));
        check("after Brian is recorded late: Present 1 (Amina), Late 1 (Brian), On leave 1 (Dina)", onFx(() -> text(aroot, "at-stat-present").equals("1") && text(aroot, "at-stat-late").equals("1") && text(aroot, "at-stat-leave").equals("1") && text(aroot, "at-stat-absent").equals("0")));
        check("a row with a check-in and no check-out offers 'Check out'; Amina (no times) does not", onFx(() -> find(aroot, "at-checkout-" + brian.getId()) != null && find(aroot, "at-checkout-" + amina.getId()) == null));
        AttendanceService.Row brianRow = AttendanceService.dayReport(LocalDate.now()).stream().filter(r -> r.employeeId() == brian.getId()).findFirst().get();
        check("check out at 17:30: the row shows out 17:30 and 8h 55m worked (08:35 to 17:30), the button goes", onFx(() -> av.checkOut(brianRow, java.time.LocalTime.of(17, 30))) == null && onFx(() -> text(aroot, "at-out-" + brian.getId()).equals("17:30") && text(aroot, "at-hours-" + brian.getId()).equals("8h 55m") && find(aroot, "at-checkout-" + brian.getId()) == null));
        check("check-out before the check-in is refused and shown", onFx(() -> av.checkOut(brianRow, java.time.LocalTime.of(7, 0))) != null && onFx(() -> av.messageText() != null));
        check("a worked time with single-digit minutes: Amina 08:00 to 16:05 is '8h 05m' (two-digit minutes)", AttendanceService.record(amina.getId(), LocalDate.now(), "present", java.time.LocalTime.of(8, 0), java.time.LocalTime.of(16, 5), null) == null
                && onFx(() -> { av.selectDate(LocalDate.now()); return text(aroot, "at-hours-" + amina.getId()); }).equals("8h 05m"));
        onFx(() -> { rf.fill(brian, LocalDate.now(), null, "08:30", "", null); return null; });
        check("a check-in at exactly the cut-off (08:30) is suggested as 'present', not late", onFx(() -> rf.statusValue()).equals("present"));
        Dialog<ButtonType> editDlg = onFx(() -> av.recordDialog(AttendanceService.dayReport(LocalDate.now()).stream().filter(r -> r.employeeId() == brian.getId()).findFirst().get()));
        AttendanceView.RecordForm editForm = (AttendanceView.RecordForm) editDlg.getDialogPane().getContent();
        check("Edit opens the form filled in: late, 08:35, 17:30", editForm.statusValue().equals("late") && editForm.inText().equals("08:35") && editForm.outText().equals("17:30"));
        check("(Amina is recorded absent yesterday)", AttendanceService.record(amina.getId(), LocalDate.now().minusDays(1), "absent", null, null, null) == null);
        AttendanceView.RecordForm absentForm = onFx(() -> new AttendanceView.RecordForm(null));
        AttendanceService.Row absentRow = AttendanceService.dayReport(LocalDate.now().minusDays(1)).stream().filter(r -> r.employeeId() == amina.getId()).findFirst().get();
        onFx(() -> { absentForm.fill(absentRow); return null; });
        check("Edit on an ABSENT record opens with 'absent' and no times (the status is carried over, not guessed from times)", onFx(() -> absentForm.statusValue()).equals("absent") && absentForm.inText().isEmpty() && absentForm.outText().isEmpty());
        sql("INSERT INTO attendance (employee_id, date, status, check_in) VALUES (" + dina.getId() + ", '" + LocalDate.now().minusDays(1) + "', 'absent', '08:00')");
        onFx(() -> { av.selectDate(LocalDate.now().minusDays(1)); return null; });
        check("a legacy 'absent' record that has a check-in time is not offered 'Check out' (an absent person does not check out)", onFx(() -> find(aroot, "at-checkout-" + dina.getId()) == null));
        sql("DELETE FROM attendance WHERE employee_id = " + dina.getId() + " AND date = '" + LocalDate.now().minusDays(1) + "'");
        int[] savedCalls = {0};
        AttendanceView.RecordForm cbForm = onFx(() -> new AttendanceView.RecordForm(() -> savedCalls[0]++));
        onFx(() -> { cbForm.fill(dina, LocalDate.now().minusDays(2), "absent", "", "", null); return null; });
        check("saving through a form tells the screen (callback once); a failed save does not", onFx(() -> cbForm.save()) == null && savedCalls[0] == 1
                && onFx(() -> { cbForm.fill(dina, LocalDate.now().minusDays(2), "on-leave", "", "", null); return cbForm.save(); }) != null && savedCalls[0] == 1);
        onFx(() -> { rf.fill(brian, LocalDate.now(), "present", "08:00", "xx", null); return null; });
        check("a check-out that is not a time is refused with a clear message too", onFx(() -> rf.save()) != null && rf.errorText().contains("check-out time"));
        login(adminU);
        AttendanceService.saveLateAfter("09:15");
        AttendanceView.RecordForm lateForm = onFx(() -> new AttendanceView.RecordForm(null));
        onFx(() -> { lateForm.fill(brian, LocalDate.now(), null, "08:35", "", null); return null; });
        check("the suggestion follows the SETTING: with the cut-off at 09:15, a 08:35 check-in is 'present' (it was 'late' at 08:30)", onFx(() -> lateForm.statusValue()).equals("present"));
        AttendanceService.saveLateAfter("08:30");
        login(clerkU);
        // departments
        onFx(() -> { av.filterDepartment("Sales"); return null; });
        check("filter by department 'Sales': Amina and Brian only", onFx(() -> av.rowCount() == 2 && find(aroot, "at-row-" + dina.getId()) == null));
        onFx(() -> { av.filterDepartment(null); return null; });
        check("all departments again: 3 rows", onFx(() -> av.rowCount() == 3));
        // days
        onFx(() -> { av.selectDate(LocalDate.now().minusDays(1)); return null; });
        check("(Amina is recorded absent yesterday)", AttendanceService.record(amina.getId(), LocalDate.now().minusDays(1), "absent", null, null, null) == null);
        onFx(() -> { av.selectDate(LocalDate.now().minusDays(1)); return null; });
        check("yesterday's cards: Absent 1 (Amina), Not recorded 2 (Brian, Dina), Present 0", onFx(() -> text(aroot, "at-stat-absent").equals("1") && text(aroot, "at-stat-unrecorded").equals("2") && text(aroot, "at-stat-present").equals("0") && text(aroot, "at-status-" + amina.getId()).equals("Absent")));
        login(adminU);
        AttendanceService.saveLateAfter("09:15");
        AttendanceView av2 = onFx(AttendanceView::new);
        check("the Late card names the cut-off from the SETTING (changed to 09:15)", onFx(() -> hasText(av2.getRoot(), "checked in after 09:15")));
        AttendanceService.saveLateAfter("08:30");
        login(clerkU);
        onFx(() -> { av.selectDate(LocalDate.now().minusDays(2)); av.selectDate(LocalDate.now().minusDays(1)); return null; });
        onFx(() -> { av.selectDate(LocalDate.now().minusDays(2)); return null; });
        check("another day starts clean: two days ago Amina is 'Not recorded' and Present is 0 (nothing carries over)", onFx(() -> text(aroot, "at-status-" + amina.getId()).equals("Not recorded") && text(aroot, "at-stat-present").equals("0")));
        onFx(() -> { av.selectDate(LocalDate.now().plusDays(1)); return null; });
        check("a day in the future: marking everyone is refused by the service and the message is shown", onFx(() -> av.markAll()) != null && onFx(() -> av.messageText() != null && av.messageText().contains("not happened yet")) && one("SELECT COUNT(*) FROM attendance WHERE date='" + LocalDate.now().plusDays(1) + "'") == 0);
        onFx(() -> { av.selectDate(LocalDate.now()); return null; });
        check("moving to another day clears the old message", onFx(() -> av.messageText() == null && av.infoText() == null));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
