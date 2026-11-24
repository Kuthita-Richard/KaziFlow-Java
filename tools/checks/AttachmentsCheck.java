// Attachments service against a real SQLite database. Expectations are worked out by hand (see comments).
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.Attachments.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;

import java.nio.file.*;
import java.sql.*;
import java.util.*;

public class AttachmentsCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static Path dir;
    static Path file(String name, byte[] b) throws Exception { Path p = dir.resolve(name); Files.write(p, b); return p; }
    static byte[] pdf(int total) { byte[] b = new byte[total]; byte[] h = "%PDF-1.4\n".getBytes(); for (int i = 0; i < total; i++) b[i] = i < h.length ? h[i] : (byte) ('a' + i % 26); return b; }
    static byte[] png() { byte[] sig = {(byte)0x89,'P','N','G',0x0D,0x0A,0x1A,0x0A, 0, (byte)0xFF, (byte)0x80, 1, 2, 3}; return sig; }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        dir = Files.createTempDirectory("att");

        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Viewer','v@x','h',3,'active'),('Nobody','n@x','h',3,'active')");
        int viewer = one("SELECT id FROM users WHERE email='v@x'"), nobody = one("SELECT id FROM users WHERE email='n@x'");
        ModuleGrant ro = new ModuleGrant(true, false, false, false);
        int roPos = admin.savePosition(null, "Read Only Files", "", Map.of("finance", ro, "purchases", ro, "employees", ro), Set.of(), Set.of());
        admin.saveUserAccess(viewer, Set.of(roPos), null);
        admin.saveUserAccess(nobody, Set.of(), null);

        sql("INSERT INTO expenses (description,category,amount,expense_date) VALUES ('Fuel','Transport',100,'2026-11-01'),('Rent','Rent',200,'2026-11-02')");
        sql("INSERT INTO suppliers (code,name) VALUES ('SUP-1','S1')");
        int sup = one("SELECT id FROM suppliers LIMIT 1");
        sql("INSERT INTO purchases (purchase_number, supplier_id) VALUES ('P-1', " + sup + ")");
        sql("INSERT INTO employees (employee_number, name) VALUES ('E-1','Amina')");
        int e1 = one("SELECT id FROM expenses WHERE description='Fuel'"), e2 = one("SELECT id FROM expenses WHERE description='Rent'");
        int p1 = one("SELECT id FROM purchases LIMIT 1"), emp = one("SELECT id FROM employees LIMIT 1");

        login(adminU);
        // ---- defaults ----
        check("default limit is 5 MB", Attachments.maxMegabytes() == 5.0);
        check("default allowed list", Attachments.allowedExtensions().equals(new LinkedHashSet<>(List.of("pdf","png","jpg","jpeg","docx","xlsx","csv","txt"))));

        // ---- happy path: a 300-byte PDF on expense e1; hand-computed size 300 ----
        Result r1 = Attachments.add(Target.EXPENSE, e1, file("inv.pdf", pdf(300)), "  supplier invoice  ");
        check("a valid PDF is accepted", r1.ok());
        List<Info> l1 = Attachments.list(Target.EXPENSE, e1);
        check("list shows exactly it", l1.size() == 1 && l1.get(0).fileName().equals("inv.pdf") && l1.get(0).sizeBytes() == 300 && "application/pdf".equals(l1.get(0).mime()));
        check("note is trimmed", "supplier invoice".equals(l1.get(0).note()));
        check("uploader id and name recorded", l1.get(0).uploadedBy() != null && l1.get(0).uploadedBy() == adminU && l1.get(0).uploadedByName() != null && !l1.get(0).uploadedByName().isEmpty());
        String[] pr = new String[1];
        check("read returns the identical bytes", Arrays.equals(Attachments.read(r1.id(), pr), pdf(300)));
        Result r2 = Attachments.add(Target.EXPENSE, e1, file("r.png", png()), null);
        check("a PNG is accepted; no note -> null", r2.ok() && Attachments.list(Target.EXPENSE, e1).stream().filter(i -> i.id() == r2.id()).findFirst().get().note() == null);
        check("binary bytes (0x89, 0x00, 0xFF, 0x80) survive the base64 round trip", Arrays.equals(Attachments.read(r2.id(), pr), png()));

        // ---- duplicates: same bytes under another name on the SAME record refused; on ANOTHER record allowed ----
        Result d1 = Attachments.add(Target.EXPENSE, e1, file("copy.pdf", pdf(300)), null);
        check("same content, other name, same record: refused naming the original", !d1.ok() && d1.error().contains("inv.pdf"));
        check("same content on a different record is allowed", Attachments.add(Target.EXPENSE, e2, file("copy2.pdf", pdf(300)), null).ok());
        check("same content on another record KIND is allowed", Attachments.add(Target.PURCHASE, p1, file("copy3.pdf", pdf(300)), null).ok());
        check("ids collide across kinds in this fixture (expense e1 and purchase p1 share an id)", e1 == p1);
        check("list is per kind: the purchase has exactly its one file", Attachments.list(Target.PURCHASE, p1).size() == 1 && Attachments.list(Target.PURCHASE, p1).get(0).fileName().equals("copy3.pdf"));
        check("list is per kind: the expense does not show the purchase's file", Attachments.list(Target.EXPENSE, e1).stream().noneMatch(i -> i.fileName().equals("copy3.pdf")) && Attachments.list(Target.EXPENSE, e1).size() == 2);
        Result bn = Attachments.add(Target.EXPENSE, e1, file("blank.pdf", pdf(41)), "   ");
        check("a blank note is stored as no note (null), not an empty string", bn.ok() && Attachments.list(Target.EXPENSE, e1).stream().filter(i -> i.id() == bn.id()).findFirst().get().note() == null);
        Attachments.delete(bn.id());

        // ---- type rules ----
        check("renamed text file named .pdf is refused", !Attachments.add(Target.EXPENSE, e1, file("fake.pdf", "hello".getBytes()), null).ok());
        check("text named .png refused", !Attachments.add(Target.EXPENSE, e1, file("fake.png", "hello world!".getBytes()), null).ok());
        check("text named .jpg refused", !Attachments.add(Target.EXPENSE, e1, file("fake.jpg", "hello world!".getBytes()), null).ok());
        check("text named .docx refused", !Attachments.add(Target.EXPENSE, e1, file("fake.docx", "hello world!".getBytes()), null).ok());
        check("a real-looking .docx (PK header) accepted", Attachments.add(Target.EMPLOYEE, emp, file("contract.docx", new byte[]{'P','K',3,4,9,9,9}), null).ok());
        check("an .exe is refused", !Attachments.add(Target.EXPENSE, e1, file("run.exe", "MZ....".getBytes()), null).ok());
        Attachments.saveSettings(5, "pdf,exe,html,png");
        check("an .exe stays refused even when the setting lists it", !Attachments.add(Target.EXPENSE, e1, file("run2.exe", "MZ.....".getBytes()), null).ok()
                && !Attachments.allowedExtensions().contains("exe") && !Attachments.allowedExtensions().contains("html"));
        check("an .html is refused even when listed", !Attachments.add(Target.EXPENSE, e1, file("p.html", "<b>x</b>".getBytes()), null).ok());
        check("a .txt is refused when the setting no longer lists it", !Attachments.add(Target.EXPENSE, e1, file("n.txt", "note".getBytes()), null).ok());
        Attachments.saveSettings(5, "pdf, .PNG ,txt");
        check("setting parsing: trimmed, lowercased, leading dot dropped", Attachments.allowedExtensions().equals(new LinkedHashSet<>(List.of("pdf","png","txt"))));
        check("txt accepted once listed", Attachments.add(Target.EXPENSE, e1, file("n2.txt", "note".getBytes()), null).ok());
        check("file with no extension refused", !Attachments.add(Target.EXPENSE, e1, file("README", "abc".getBytes()), null).ok());
        check("empty file refused", !Attachments.add(Target.EXPENSE, e1, file("e.txt", new byte[0]), null).ok());
        check("unknown record refused", !Attachments.add(Target.EXPENSE, 99999, file("x.pdf", pdf(50)), null).ok());
        check("missing file refused", !Attachments.add(Target.EXPENSE, e1, dir.resolve("nope.pdf"), null).ok());

        // ---- size boundary: limit 0.001 MB -> (long)(0.001*1048576) = 1048 bytes. 1048 passes, 1049 refused ----
        Attachments.saveSettings(0.001, "pdf");
        check("exactly at the limit (1048 bytes) is accepted", Attachments.add(Target.EXPENSE, e2, file("at.pdf", pdf(1048)), null).ok());
        Result over = Attachments.add(Target.EXPENSE, e2, file("over.pdf", pdf(1049)), null);
        check("one byte over the limit is refused, message names the limit", !over.ok() && over.error().contains("0.001"));
        Attachments.saveSettings(5, "pdf,png,jpg,jpeg,docx,xlsx,csv,txt");
        check("raising the limit lets the larger file in", Attachments.add(Target.EXPENSE, e2, file("over.pdf", pdf(1049)), null).ok());
        boolean t0 = false, t51 = false, tneg = false;
        try { Attachments.saveSettings(0, "pdf"); } catch (IllegalArgumentException x) { t0 = true; }
        try { Attachments.saveSettings(51, "pdf"); } catch (IllegalArgumentException x) { t51 = true; }
        try { Attachments.saveSettings(-1, "pdf"); } catch (IllegalArgumentException x) { tneg = true; }
        check("limits 0, 51 and -1 MB are rejected when saving", t0 && t51 && tneg);
        sql("INSERT OR REPLACE INTO settings (key,value) VALUES ('attach_max_mb','abc')");
        check("a malformed stored limit falls back to 5 MB", Attachments.maxMegabytes() == 5.0);
        sql("INSERT OR REPLACE INTO settings (key,value) VALUES ('attach_max_mb','0')");
        check("a stored limit of 0 falls back to 5 MB", Attachments.maxMegabytes() == 5.0);
        sql("INSERT OR REPLACE INTO settings (key,value) VALUES ('attach_max_mb','-2')");
        check("a negative stored limit falls back to 5 MB", Attachments.maxMegabytes() == 5.0);
        sql("INSERT OR REPLACE INTO settings (key,value) VALUES ('attach_max_mb','99')");
        check("a stored limit above 50 falls back to 5 MB", Attachments.maxMegabytes() == 5.0);
        Attachments.saveSettings(5, "pdf,png,jpg,jpeg,docx,xlsx,csv,txt");

        // ---- file name sanitising ----
        Result sn = Attachments.add(Target.EXPENSE, e1, file("x\\y.pdf", pdf(77)), null);
        check("backslash in a file name is replaced", sn.ok() && Attachments.list(Target.EXPENSE, e1).stream().anyMatch(i -> i.fileName().equals("x_y.pdf")));

        // ---- counts. e1: inv.pdf, r.png, n2.txt, x_y.pdf = 4.  e2: copy2.pdf, at.pdf, over.pdf = 3 ----
        Map<Integer, Integer> cnt = Attachments.counts(Target.EXPENSE, List.of(e1, e2, 99999));
        check("counts per record (4, 3, absent)", cnt.get(e1) == 4 && cnt.get(e2) == 3 && !cnt.containsKey(99999) && cnt.size() == 2);
        check("counts are per kind: the purchase has 1", Attachments.counts(Target.PURCHASE, List.of(p1)).get(p1) == 1);
        check("counts of nothing is empty", Attachments.counts(Target.EXPENSE, List.of()).isEmpty());

        // ---- integrity ----
        sql("UPDATE attachments SET content = 'AAAA' WHERE id = " + r1.id());
        String[] pr2 = new String[1];
        check("tampered content is reported, never returned", Attachments.read(r1.id(), pr2) == null && pr2[0].contains("damaged"));
        check("a missing id says so", Attachments.read(424242, pr2) == null && pr2[0].contains("no longer exists"));

        // ---- permissions ----
        login(viewer);
        check("read-only user can list", Attachments.list(Target.EXPENSE, e2).size() == 3);
        String[] pv = new String[1];
        check("read-only user can open a file", Attachments.read(r2.id(), pv) != null);
        check("read-only user cannot add", !Attachments.add(Target.EXPENSE, e2, file("v.pdf", pdf(60)), null).ok() && Attachments.add(Target.EXPENSE, e2, file("v.pdf", pdf(60)), null).error().contains("permission"));
        int before = one("SELECT COUNT(*) FROM attachments");
        check("read-only user cannot delete", Attachments.delete(r2.id()) != null && one("SELECT COUNT(*) FROM attachments") == before);
        login(nobody);
        check("user without access sees an empty list", Attachments.list(Target.EXPENSE, e2).isEmpty());
        check("user without access cannot open a file", Attachments.read(r2.id(), pv) == null && pv[0].contains("permission"));
        check("user without access gets no counts", Attachments.counts(Target.EXPENSE, List.of(e1, e2)).isEmpty());
        check("user without access cannot add or delete", !Attachments.add(Target.EXPENSE, e1, file("w.pdf", pdf(61)), null).ok() && Attachments.delete(r2.id()) != null);
        SessionManager.getInstance().logout();
        check("signed out: nothing visible", Attachments.list(Target.EXPENSE, e2).isEmpty());

        // ---- delete + audit ----
        login(adminU);
        check("admin deletes", Attachments.delete(r2.id()) == null && Attachments.list(Target.EXPENSE, e1).stream().noneMatch(i -> i.id() == r2.id()));
        check("deleting twice reports it is gone", Attachments.delete(r2.id()) != null);
        // successful adds above: inv, r.png, copy2, copy3(purchase), blank.pdf, contract.docx, n2.txt, at, over(second), x_y = 10; deletes: blank.pdf, r.png = 2
        AuditLog.flush();
        check("audit: 10 ATTACHMENT_ADDED rows", one("SELECT COUNT(*) FROM audit_log WHERE action='ATTACHMENT_ADDED'") == 10);
check("audit: 2 ATTACHMENT_DELETED rows", one("SELECT COUNT(*) FROM audit_log WHERE action='ATTACHMENT_DELETED'") == 2);
        check("audit row carries module and record", one("SELECT COUNT(*) FROM audit_log WHERE action='ATTACHMENT_ADDED' AND module='purchases' AND record_id=" + p1) == 1);
        check("sizeLabel", Attachments.sizeLabel(1048576).equals("1.0 MB") && Attachments.sizeLabel(340 * 1024).equals("340 KB") && Attachments.sizeLabel(10).equals("1 KB"));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
