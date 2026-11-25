// Attachments panel, Settings dialog, count tracker and the expense-delete cascade — driven through the same methods a click calls.
import com.kaziflow.dao.ExpenseDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.Attachments.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.views.*;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;

import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

public class AttachmentsUiCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static <T> T onFx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> { try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); } });
        return f.get(40, TimeUnit.SECONDS);
    }
    static Node find(Node n, String id) { if (id.equals(n.getId())) return n; if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) { Node r = find(c, id); if (r != null) return r; } return null; }
    static boolean shown(Node n) { return n != null && n.isVisible() && n.isManaged(); }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static byte[] pdf(int total) { byte[] b = new byte[total]; byte[] h = "%PDF-1.4\n".getBytes(); for (int i = 0; i < total; i++) b[i] = i < h.length ? h[i] : (byte) ('a' + i % 26); return b; }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        Platform.startup(() -> {});
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        Path dir = Files.createTempDirectory("attui");

        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Viewer','v@x','h',3,'active'),('Nobody','n@x','h',3,'active')");
        int viewer = one("SELECT id FROM users WHERE email='v@x'"), nobody = one("SELECT id FROM users WHERE email='n@x'");
        ModuleGrant ro = new ModuleGrant(true, false, false, false);
        admin.saveUserAccess(viewer, Set.of(admin.savePosition(null, "RO", "", Map.of("finance", ro), Set.of(), Set.of())), null);
        admin.saveUserAccess(nobody, Set.of(), null);
        sql("INSERT INTO expenses (description,category,amount,expense_date) VALUES ('Fuel','Transport',100,'2026-11-01'),('Rent','Rent',200,'2026-11-02'),('Tea','Misc',5,'2026-11-03')");
        int e1 = one("SELECT id FROM expenses WHERE description='Fuel'"), e2 = one("SELECT id FROM expenses WHERE description='Rent'"), e3 = one("SELECT id FROM expenses WHERE description='Tea'");

        login(adminU);
        // ---- admin: empty panel ----
        int[] changes = {0};
        AttachmentsPanel p = onFx(() -> new AttachmentsPanel(Target.EXPENSE, e1).onChange(() -> changes[0]++));
        check("empty panel: no rows, an honest empty message", onFx(() -> p.rowCount() == 0 && find(p, "att-empty") instanceof Label l && l.getText().startsWith("No files attached yet")));
        check("admin sees the Attach button", onFx(() -> shown(find(p, "att-add"))));

        // ---- attach ----
        Path f1 = dir.resolve("inv.pdf"); Files.write(f1, pdf(300));
        check("attach a valid PDF returns null (no error)", onFx(() -> p.attach(f1)) == null);
        check("one row, no error message, change callback fired once", onFx(() -> p.rowCount() == 1 && p.messageText() == null) && changes[0] == 1);
        int id1 = Attachments.list(Target.EXPENSE, e1).get(0).id();
        check("the row has Open, Save a copy and Delete buttons", onFx(() -> find(p, "att-open-" + id1) != null && find(p, "att-save-" + id1) != null && find(p, "att-del-" + id1) != null));
        check("the empty message is gone", onFx(() -> find(p, "att-empty") == null));
        String rawUtc = Attachments.list(Target.EXPENSE, e1).get(0).createdAtUtc();
        check("the row shows the upload time in the computer's local time (not the stored UTC text)",
              rawUtc != null && onFx(() -> all(p).stream().anyMatch(n -> n instanceof Label l && l.getText().contains(com.kaziflow.utils.DbTime.display(rawUtc))))
              && (java.util.TimeZone.getDefault().getRawOffset() == 0 || onFx(() -> all(p).stream().noneMatch(n -> n instanceof Label l && l.getText().contains(rawUtc)))));
        Path f2 = dir.resolve("copy.pdf"); Files.write(f2, pdf(300));
        String dupErr = onFx(() -> p.attach(f2));
        check("attaching the same bytes again: refused, naming the original", dupErr != null && dupErr.contains("inv.pdf"));
        check("the refusal is shown in the panel, row count unchanged, no extra callback", onFx(() -> dupErr.equals(p.messageText()) && p.rowCount() == 1) && changes[0] == 1);
        Path bad = dir.resolve("run.exe"); Files.write(bad, "MZ-----".getBytes());
        String exeErr = onFx(() -> p.attach(bad));
        check("an .exe is refused and the reason is shown", exeErr != null && onFx(() -> exeErr.equals(p.messageText())));
        Path f3 = dir.resolve("receipt.pdf"); Files.write(f3, pdf(120));
        check("the next successful attach clears the old message", onFx(() -> p.attach(f3)) == null && onFx(() -> p.messageText() == null && p.rowCount() == 2));
        check("summary shows the limit and the accepted types", onFx(() -> { for (Node n : all(p)) if (n instanceof Label l && l.getText().contains("limit 5 MB") && l.getText().contains("pdf")) return true; return false; }));

        // ---- open / save a copy ----
        Attachments.Info i1 = Attachments.list(Target.EXPENSE, e1).stream().filter(i -> i.fileName().equals("inv.pdf")).findFirst().get();
        List<Path> opened = new ArrayList<>(); byte[][] seen = new byte[1][];
        onFx(() -> { p.opener = path -> { opened.add(path); try { seen[0] = Files.readAllBytes(path); } catch (Exception e) { } return null; }; return null; });
        check("open hands the OS a real temp file with the same bytes and name", onFx(() -> p.open(i1)) == null && opened.size() == 1 && Arrays.equals(seen[0], pdf(300)) && opened.get(0).getFileName().toString().equals("inv.pdf"));
        onFx(() -> { p.opener = path -> "This computer cannot open files from here."; return null; });
        check("if the computer cannot open it, the panel says so", onFx(() -> p.open(i1)) != null && onFx(() -> p.messageText().contains("cannot open")));
        Path copy = dir.resolve("saved-copy.pdf");
        check("save a copy writes identical bytes", onFx(() -> p.saveCopy(i1, copy)) == null && Arrays.equals(Files.readAllBytes(copy), pdf(300)) && onFx(() -> p.messageText() == null));
        check("save a copy to an impossible place reports it", onFx(() -> p.saveCopy(i1, dir.resolve("no-such-dir/x.pdf"))) != null && onFx(() -> p.messageText() != null));

        // ---- delete: cancel, then confirm ----
        onFx(() -> { p.confirmDelete = i -> false; return null; });
        check("delete cancelled: nothing removed", "cancelled".equals(onFx(() -> p.remove(i1))) && one("SELECT COUNT(*) FROM attachments WHERE entity_id=" + e1) == 2);
        int before = changes[0];
        onFx(() -> { p.confirmDelete = i -> true; return null; });
        check("delete confirmed: removed, row gone, callback fired", onFx(() -> p.remove(i1)) == null && one("SELECT COUNT(*) FROM attachments WHERE entity_id=" + e1) == 1 && onFx(() -> p.rowCount() == 1) && changes[0] == before + 1);
        Attachments.Info rest = Attachments.list(Target.EXPENSE, e1).get(0);
        check("delete the last file: the empty message returns", onFx(() -> p.remove(rest)) == null && onFx(() -> p.rowCount() == 0 && find(p, "att-empty") != null));

        // ---- viewer (read only) ----
        Path f4 = dir.resolve("kept.pdf"); Files.write(f4, pdf(90));
        check("(admin adds a file for the viewer to see)", Attachments.add(Target.EXPENSE, e1, f4, null).ok());
        login(viewer);
        AttachmentsPanel pv = onFx(() -> new AttachmentsPanel(Target.EXPENSE, e1));
        int idv = Attachments.list(Target.EXPENSE, e1).get(0).id();
        check("viewer sees the row with Open and Save a copy", onFx(() -> pv.rowCount() == 1 && find(pv, "att-open-" + idv) != null && find(pv, "att-save-" + idv) != null));
        check("viewer has no Attach button and no Delete button", onFx(() -> !shown(find(pv, "att-add")) && find(pv, "att-del-" + idv) == null));
        check("viewer's attach attempt is refused by the service", onFx(() -> pv.attach(f1)) != null && onFx(() -> pv.messageText().contains("permission")));
        Attachments.Info iv = Attachments.list(Target.EXPENSE, e1).get(0);
        boolean[] asked = {false};
        onFx(() -> { pv.confirmDelete = i -> { asked[0] = true; return true; }; return null; });
        check("viewer's delete attempt is refused", onFx(() -> pv.remove(iv)) != null && one("SELECT COUNT(*) FROM attachments WHERE entity_id=" + e1) == 1);
        check("...and the viewer was never asked to confirm something that is refused", !asked[0] && onFx(() -> pv.messageText().contains("permission")));
        // ---- no access ----
        login(nobody);
        AttachmentsPanel pn = onFx(() -> new AttachmentsPanel(Target.EXPENSE, e1));
        check("user without access: no rows, a permission message, no Attach button", onFx(() -> pn.rowCount() == 0 && !shown(find(pn, "att-add"))
                && all(pn).stream().anyMatch(n -> n instanceof Label l && l.getText().contains("do not have permission"))));
        login(adminU);

        // ---- dialog wrapper ----
        Dialog<Void> dlg = onFx(() -> AttachmentsPanel.dialog(Target.EXPENSE, e1, "Fuel", null));
        check("dialog: title names the record and it holds the panel", dlg.getTitle().equals("Files — Fuel") && dlg.getDialogPane().getContent() instanceof AttachmentsPanel);

        // ---- the live count map ----
        Attachments.add(Target.EXPENSE, e2, f3, null); Attachments.add(Target.EXPENSE, e2, f2, null);   // e2: 2 files; e1: 1 (kept.pdf)
        ObservableList<Integer> ids = FXCollections.observableArrayList(e1, e2);
        AttachmentsPanel.Counts cnt = onFx(() -> AttachmentsPanel.track(ids, Target.EXPENSE, x -> x));
        check("track: counts for the listed records (1, 2)", cnt.getOrDefault(e1, 0) == 1 && cnt.getOrDefault(e2, 0) == 2 && !cnt.containsKey(e3));
        onFx(() -> ids.add(e3)); 
        check("track: a record with no files has no entry", !cnt.containsKey(e3) && cnt.size() == 2);
        Path f5 = dir.resolve("tea.pdf"); Files.write(f5, pdf(55));
        Attachments.add(Target.EXPENSE, e3, f5, null);
        onFx(() -> { cnt.refill(); return null; });
        check("track: refill picks up a new file", cnt.getOrDefault(e3, 0) == 1);
        Attachments.add(Target.EXPENSE, e3, dir.resolve("kept.pdf"), null);
        onFx(() -> { ids.remove(Integer.valueOf(e1)); return null; });   // list change refills by itself
        check("track: a list change refills by itself (e1 gone, e3 now 2)", !cnt.containsKey(e1) && cnt.getOrDefault(e3, 0) == 2);
        check("badge text", AttachmentsPanel.badge(0).equals("📎") && AttachmentsPanel.badge(1).equals("📎 1") && AttachmentsPanel.badge(3).equals("📎 3"));

        // ---- expense delete removes its files, only its files ----
        int total = one("SELECT COUNT(*) FROM attachments");
        int e2Files = one("SELECT COUNT(*) FROM attachments WHERE target='EXPENSE' AND entity_id=" + e2);
        check("fixture: e2 has 2 files", e2Files == 2);
        sql("INSERT INTO attachments (target,entity_id,file_name,mime,size_bytes,sha256,content) VALUES ('PURCHASE'," + e2 + ",'p.pdf','application/pdf',1,'aa','QQ==')");   // a PURCHASE file with the same numeric id
        sql("INSERT INTO attachments (target,entity_id,file_name,mime,size_bytes,sha256,content) VALUES ('EXPENSE',99999,'orphan.pdf','application/pdf',1,'bb','QQ==')");   // a file whose expense row does not exist
        check("deleting a missing expense returns false and removes no files (not even a stray one with that id)", !new ExpenseDAO().delete(99999) && one("SELECT COUNT(*) FROM attachments") == total + 2 && one("SELECT COUNT(*) FROM attachments WHERE entity_id=99999") == 1);
        sql("DELETE FROM attachments WHERE entity_id=99999");
        check("deleting expense e2 returns true", new ExpenseDAO().delete(e2));
        check("its two files went with it", one("SELECT COUNT(*) FROM attachments WHERE target='EXPENSE' AND entity_id=" + e2) == 0);
        check("a purchase file with the same id is untouched, other expenses' files too", one("SELECT COUNT(*) FROM attachments WHERE target='PURCHASE' AND entity_id=" + e2) == 1 && one("SELECT COUNT(*) FROM attachments") == total + 1 - e2Files);

        // ---- Settings dialog ----
        SettingsView sv = onFx(SettingsView::new);
        var m = SettingsView.class.getDeclaredMethod("buildAttachmentSettingsDialog"); m.setAccessible(true);
        @SuppressWarnings("unchecked") Dialog<ButtonType> sd = onFx(() -> (Dialog<ButtonType>) m.invoke(sv));
        TextField mb = (TextField) onFx(() -> find(sd.getDialogPane().getContent(), "att-max-mb")), ext = (TextField) onFx(() -> find(sd.getDialogPane().getContent(), "att-allowed"));
        Label err = (Label) onFx(() -> find(sd.getDialogPane().getContent(), "att-error"));
        ButtonType saveT = sd.getDialogPane().getButtonTypes().stream().filter(b -> b.getText().equals("Save")).findFirst().get();
        Button save = (Button) onFx(() -> sd.getDialogPane().lookupButton(saveT));
        check("settings dialog shows the current values", mb.getText().equals("5.0") && ext.getText().equals("pdf, png, jpg, jpeg, docx, xlsx, csv, txt") && !shown(err));
        boolean[] reached = {false};
        onFx(() -> { save.addEventHandler(javafx.event.ActionEvent.ACTION, ev -> reached[0] = true); return null; });
        onFx(() -> { mb.setText("abc"); save.fire(); return null; });
        check("an invalid Save does not reach the dialog's own handler (so the dialog stays open)", !reached[0]);
        check("a non-number is refused with a message; nothing saved", onFx(() -> shown(err) && err.getText().contains("must be a number")) && Attachments.maxMegabytes() == 5.0);
        onFx(() -> { mb.setText("0"); save.fire(); return null; });
        check("0 MB is refused", onFx(() -> err.getText().contains("more than 0")) && Attachments.maxMegabytes() == 5.0);
        check("a range error also keeps the dialog open", !reached[0]);
        onFx(() -> { mb.setText("2,5"); ext.setText("pdf, png, exe"); save.fire(); return null; });
        check("a valid Save does reach the dialog's own handler (it closes)", reached[0]);
        check("a decimal comma is accepted; the saved values are what Attachments reads", Attachments.maxMegabytes() == 2.5 && Attachments.allowedExtensions().equals(new LinkedHashSet<>(List.of("pdf", "png"))));
        AttachmentsPanel pl = onFx(() -> new AttachmentsPanel(Target.EXPENSE, e3));
        check("a panel built after the change shows the new limit and types", onFx(() -> all(pl).stream().anyMatch(n -> n instanceof Label l && l.getText().contains("limit 2.5 MB each") && l.getText().endsWith("pdf, png"))));
        Path txt = dir.resolve("n.txt"); Files.write(txt, "hi".getBytes());
        check("the saved setting really governs add: .txt now refused", !Attachments.add(Target.EXPENSE, e1, txt, null).ok());

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
    static List<Node> all(Node n) { List<Node> out = new ArrayList<>(); walk(n, out); return out; }
    static void walk(Node n, List<Node> out) { out.add(n); if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) walk(c, out); }
}
