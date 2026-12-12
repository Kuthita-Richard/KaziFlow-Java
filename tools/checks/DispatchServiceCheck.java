// Dispatch (tasks handed to workers' phones) against a real SQLite database. Expectations are worked out by hand.
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.DispatchService.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

public class DispatchServiceCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static String str(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getString(1) : null; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static int audit(String a) throws Exception { AuditLog.flush(); return one("SELECT COUNT(*) FROM audit_log WHERE action='" + a + "'"); }
    static byte[] png(int total) { byte[] b = new byte[total]; byte[] h = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}; for (int i = 0; i < total; i++) b[i] = i < 8 ? h[i] : (byte) (i % 251); return b; }
    static int seq = 0;
    static String rid() { return "req-" + (++seq); }
    static int newTask(int type, String title, int worker) { Result r = DispatchService.create(type, title, null, "Mama Njeri", "0711 222 333", "Kisumu, Milimani", "sale", 42L, worker, null, null); if (!r.ok()) throw new IllegalStateException(r.error()); return r.id(); }
    static int pairPhone(int emp, String name) {
        String[] err = new String[1]; String code = DispatchService.createPairingCode(emp, err); if (code == null) throw new IllegalStateException(err[0]);
        Pairing p = DispatchService.pair(code, name); if (!p.ok()) throw new IllegalStateException(p.error()); return DispatchService.authenticate(p.token()).deviceId();
    }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Desk','desk@x','h',3,'active'),('Setup','setup@x','h',3,'active'),('Nobody','nob@x','h',3,'active')");
        int deskU = one("SELECT id FROM users WHERE email='desk@x'"), setupU = one("SELECT id FROM users WHERE email='setup@x'"), nobU = one("SELECT id FROM users WHERE email='nob@x'");
        ModuleGrant rw = new ModuleGrant(true, true, true, false);
        admin.saveUserAccess(deskU, Set.of(admin.savePosition(null, "Desk", "", Map.of("employees", rw), Set.of(), Set.of("assign_tasks"))), null);
        admin.saveUserAccess(setupU, Set.of(admin.savePosition(null, "Setup", "", Map.of("employees", rw), Set.of(), Set.of("manage_dispatch_setup"))), null);
        admin.saveUserAccess(nobU, Set.of(), null);
        sql("INSERT INTO employees (employee_number, name, status) VALUES ('E1','Wafula Barasa','active'),('E2','Njoki Kariuki','active'),('E3','Otieno Ouma','inactive')");
        int wafula = one("SELECT id FROM employees WHERE employee_number='E1'"), njoki = one("SELECT id FROM employees WHERE employee_number='E2'"), otieno = one("SELECT id FROM employees WHERE employee_number='E3'");

        // ---- task types (data)
        login(nobU);
        check("task types start empty (nothing is typed in code); without permission none can be made", DispatchService.types(false).isEmpty() && DispatchService.saveType(null, "Delivery", true, true) != null && DispatchService.types(false).isEmpty());
        login(adminU);
        check("blank / 61-character names refused", DispatchService.saveType(null, " ", true, true) != null && DispatchService.saveType(null, "n".repeat(61), true, true) != null);
        check("Delivery (signature required) and Loading (no signature) are added", DispatchService.saveType(null, "Delivery", true, true) == null && DispatchService.saveType(null, "Loading", false, true) == null && DispatchService.types(false).size() == 2);
        String dup = DispatchService.saveType(null, "DELIVERY", false, true);
        check("a duplicate name is refused by the service ('already exists')", dup != null && dup.contains("already exists"));
        int delivery = DispatchService.types(false).stream().filter(t -> t.name().equals("Delivery")).findFirst().get().id(), loading = DispatchService.types(false).stream().filter(t -> t.name().equals("Loading")).findFirst().get().id();
        check("Delivery needs a signature, Loading does not", DispatchService.types(false).stream().filter(t -> t.id() == delivery).findFirst().get().requiresSignature() && !DispatchService.types(false).stream().filter(t -> t.id() == loading).findFirst().get().requiresSignature());
        check("a type nobody used is deleted; deleting it again says it is gone", DispatchService.saveType(null, "Spare", true, true) == null && DispatchService.deleteType(DispatchService.types(false).stream().filter(t -> t.name().equals("Spare")).findFirst().get().id()) == null && DispatchService.deleteType(99999) != null);
        check("a missing type cannot be edited", DispatchService.saveType(99999, "Ghost", true, true) != null);

        // ---- creating tasks (the desk)
        login(nobU);
        check("a person without 'assign tasks' cannot create one", !DispatchService.create(delivery, "x", null, null, null, null, null, null, wafula, null, null).ok());
        login(deskU);
        check("no such type refused", !DispatchService.create(99999, "x", null, null, null, null, null, null, wafula, null, null).ok());
        login(adminU);
        DispatchService.saveType(loading, "Loading", false, false);
        login(deskU);
        check("a switched-off type cannot be used (the message says so)", DispatchService.create(loading, "x", null, null, null, null, null, null, wafula, null, null).error().contains("switched off"));
        login(adminU); DispatchService.saveType(loading, "Loading", false, true); login(deskU);
        check("title: blank and 121 characters refused", !DispatchService.create(delivery, "  ", null, null, null, null, null, null, wafula, null, null).ok() && !DispatchService.create(delivery, "t".repeat(121), null, null, null, null, null, null, wafula, null, null).ok());
        check("priority other than normal/urgent is refused by the service itself (the message names the choices)", !DispatchService.create(delivery, "x", null, null, null, null, null, null, wafula, "asap", null).ok() && DispatchService.create(delivery, "x", null, null, null, null, null, null, wafula, "asap", null).error().contains("normal or urgent"));
        check("an unknown worker and an INACTIVE worker are refused", !DispatchService.create(delivery, "x", null, null, null, null, null, null, 99999, null, null).ok() && !DispatchService.create(delivery, "x", null, null, null, null, null, null, otieno, null, null).ok());
        check("nothing was created by the refusals", one("SELECT COUNT(*) FROM dispatch_tasks") == 0);
        Result r1 = DispatchService.create(delivery, "  Deliver 20 bags of cement  ", " gate 3 ", "  Mama Njeri ", "0711 222 333", "Kisumu, Milimani", "sale", 42L, wafula, null, null);
        check("the first task is TSK-0001: trimmed title, assigned, normal priority, version 1", r1.ok() && DispatchService.byId(r1.id()).number().equals("TSK-0001") && DispatchService.byId(r1.id()).title().equals("Deliver 20 bags of cement") && DispatchService.byId(r1.id()).status() == Status.ASSIGNED
                && DispatchService.byId(r1.id()).priority().equals("normal") && DispatchService.byId(r1.id()).version() == 1 && DispatchService.byId(r1.id()).customerName().equals("Mama Njeri") && DispatchService.byId(r1.id()).refType().equals("sale") && DispatchService.byId(r1.id()).refId() == 42L && DispatchService.byId(r1.id()).details().equals("gate 3"));
        int t2 = newTask(delivery, "Deliver paint", wafula), t3 = newTask(loading, "Load truck KDA 123X", wafula);
        check("numbers run on gaplessly: TSK-0002, TSK-0003", DispatchService.byId(t2).number().equals("TSK-0002") && DispatchService.byId(t3).number().equals("TSK-0003"));
        check("the task history starts with who assigned it and to whom", DispatchService.events(r1.id()).size() == 1 && DispatchService.events(r1.id()).get(0).action().equals("assigned") && DispatchService.events(r1.id()).get(0).actor().equals("desk:" + deskU) && DispatchService.events(r1.id()).get(0).note().contains("Wafula Barasa"));

        // ---- phones: pairing and tokens
        String[] err = new String[1];
        login(deskU);
        check("the desk (no 'manage worker phones') cannot make a pairing code", DispatchService.createPairingCode(wafula, err) == null && err[0].contains("permission"));
        login(setupU);
        check("a pairing code cannot be made for an inactive worker", DispatchService.createPairingCode(otieno, err) == null);
        String code1 = DispatchService.createPairingCode(wafula, err);
        check("a pairing code is 6 digits and is stored only as a hash", code1 != null && code1.matches("\\d{6}") && one("SELECT COUNT(*) FROM mobile_pairing_codes WHERE code_hash = '" + code1 + "'") == 0);
        check("a phone with no name cannot pair", !DispatchService.pair(code1, " ").ok());
        Pairing bad = DispatchService.pair("000000".equals(code1) ? "111111" : "000000", "Tecno Spark");
        check("a wrong code is refused", !bad.ok() && bad.error().contains("wrong or has expired"));
        Pairing p1 = DispatchService.pair(code1, "  Wafula's Tecno  ");
        check("the right code pairs the phone and returns a long random token", p1.ok() && p1.token().length() >= 40 && p1.employeeId() == wafula);
        check("the token itself is NOT stored: only its 64-character hash", one("SELECT COUNT(*) FROM mobile_devices WHERE token_hash = '" + p1.token() + "'") == 0 && one("SELECT COUNT(*) FROM mobile_devices WHERE length(token_hash) = 64") == 1);
        check("the phone's name is trimmed", DispatchService.devices().get(0).deviceName().equals("Wafula's Tecno"));
        check("a code works once: using it again is refused", !DispatchService.pair(code1, "Another phone").ok());
        String code2 = DispatchService.createPairingCode(njoki, err); sql("UPDATE mobile_pairing_codes SET expires_at = datetime('now','-1 minutes') WHERE employee_id = " + njoki);
        check("an expired code is refused", !DispatchService.pair(code2, "Njoki's phone").ok());
        Auth au = DispatchService.authenticate(p1.token());
        check("authenticate: a good token gives the device and the worker; it is stamped as seen", au.ok() && au.employeeId() == wafula && DispatchService.devices().get(0).lastSeenAtUtc() != null);
        sql("UPDATE mobile_devices SET last_seen_at = '2020-01-01 00:00:00' WHERE id = " + au.deviceId());
        check("authenticate stamps 'last seen' with the current time (it was reset to 2020 first)", DispatchService.authenticate(p1.token()).ok() && DispatchService.devices().stream().filter(d -> d.id() == au.deviceId()).findFirst().get().lastSeenAtUtc().compareTo("2026-01-01") > 0);
        check("authenticate: unknown, short and empty tokens are refused", !DispatchService.authenticate("x".repeat(43)).ok() && !DispatchService.authenticate("short").ok() && !DispatchService.authenticate(null).ok() && !DispatchService.authenticate("").ok());
        int d1 = au.deviceId();
        int d2 = pairPhone(njoki, "Njoki's Samsung");
        sql("DELETE FROM mobile_pair_failures");
        String wrong = "123456";
        String good = DispatchService.createPairingCode(wafula, err); if (good.equals(wrong)) wrong = "654321";
        sql("DELETE FROM mobile_pair_failures");
        for (int i = 0; i < 5; i++) DispatchService.pair(wrong, "Guesser");
        Pairing locked = DispatchService.pair(good, "Real phone");
        check("after 5 wrong codes pairing is paused: even the RIGHT code is refused with 'too many wrong codes'", !locked.ok() && locked.error().contains("Too many"));
        sql("DELETE FROM mobile_pair_failures");
        check("...and works again once the pause is over (the failures aged out)", DispatchService.pair(good, "Real phone").ok());
        int d3 = pairPhone(wafula, "Old phone");
        login(deskU);
        check("the desk cannot remove a phone", DispatchService.revokeDevice(d3) != null && DispatchService.devices().stream().filter(d -> d.id() == d3).findFirst().get().active());
        login(setupU);
        String oldToken; { String code = DispatchService.createPairingCode(wafula, err); oldToken = DispatchService.pair(code, "Phone to lose").token(); }
        int lostId = DispatchService.authenticate(oldToken).deviceId();
        check("revoking a phone works once", DispatchService.revokeDevice(lostId) == null && DispatchService.revokeDevice(lostId) != null && DispatchService.revokeDevice(99999) != null);
        Auth revoked = DispatchService.authenticate(oldToken);
        check("a removed phone is refused ('removed')", !revoked.ok() && revoked.error().contains("removed"));
        String sleepCode = DispatchService.createPairingCode(njoki, err); String sleepToken = DispatchService.pair(sleepCode, "Sleeper").token();
        sql("UPDATE employees SET status='inactive' WHERE id=" + njoki);
        check("a phone whose worker was made inactive is refused", !DispatchService.authenticate(sleepToken).ok() && DispatchService.authenticate(sleepToken).error().contains("no longer active"));
        sql("UPDATE employees SET status='active' WHERE id=" + njoki);

        // ---- the worker's lifecycle (Wafula, phone d1)
        check("start before accepting is refused: 'Accept the task first.'", DispatchService.workerStart(d1, wafula, r1.id(), rid()).message().equals("Accept the task first."));
        check("complete before accepting is refused too", DispatchService.workerComplete(d1, wafula, r1.id(), "Mama", null, png(100), null, null, rid()).message().equals("Accept the task first."));
        String acc = rid();
        Outcome o1 = DispatchService.workerAccept(d1, wafula, r1.id(), acc);
        check("accept: OK, status accepted, accepted time set, version 2", o1.ok() && o1.code().equals("OK") && !o1.replayed() && o1.task().status() == Status.ACCEPTED && o1.task().acceptedAtUtc() != null && o1.task().version() == 2);
        Outcome o1b = DispatchService.workerAccept(d1, wafula, r1.id(), acc);
        check("the SAME request again (a lost reply, a retry) gives the same answer, marked replayed, and changes nothing: version stays 2, one 'accept' event", o1b.ok() && o1b.replayed() && o1b.task().version() == 2 && DispatchService.events(r1.id()).stream().filter(e -> e.action().equals("accept")).count() == 1);
        Outcome o1c = DispatchService.workerAccept(d1, wafula, r1.id(), rid());
        check("a NEW request to accept an accepted task is refused: 'accepted'", !o1c.ok() && o1c.code().equals("BAD_STATE") && o1c.message().contains("accepted"));
        String failedId = rid();
        Outcome f1 = DispatchService.workerAccept(d1, wafula, r1.id(), failedId);
        Outcome f2 = DispatchService.workerAccept(d1, wafula, r1.id(), failedId);
        check("a request that FAILED is replayed as the same failure (same code, same message, marked replayed)", !f1.ok() && !f2.ok() && f2.replayed() && !f1.replayed() && f1.code().equals(f2.code()) && f1.message().equals(f2.message()));
        Outcome nf = DispatchService.workerAccept(d1, wafula, 99999, rid());
        check("a task that does not exist: NOT_FOUND", !nf.ok() && nf.code().equals("NOT_FOUND"));
        Outcome ny = DispatchService.workerAccept(d2, njoki, r1.id(), rid());
        check("another worker cannot touch Wafula's task: NOT_YOURS, nothing changed", !ny.ok() && ny.code().equals("NOT_YOURS") && DispatchService.byId(r1.id()).status() == Status.ACCEPTED
                && !DispatchService.workerComplete(d2, njoki, r1.id(), "x", null, png(100), null, null, rid()).ok() && !DispatchService.workerDecline(d2, njoki, r1.id(), "not mine", rid()).ok());
        check("request ids are required and limited to 80 characters", DispatchService.workerStart(d1, wafula, r1.id(), " ").code().equals("INVALID") && DispatchService.workerStart(d1, wafula, r1.id(), "r".repeat(81)).code().equals("INVALID") && DispatchService.workerStart(d1, wafula, r1.id(), null).code().equals("INVALID"));
        Outcome st = DispatchService.workerStart(d1, wafula, r1.id(), rid());
        check("start: in progress, started time set", st.ok() && st.task().status() == Status.IN_PROGRESS && st.task().startedAtUtc() != null);
        check("complete without a signature is refused (Delivery needs one)", DispatchService.workerComplete(d1, wafula, r1.id(), "Mama Njeri", null, null, null, null, rid()).message().contains("signature"));
        check("complete with an empty signature is refused", DispatchService.workerComplete(d1, wafula, r1.id(), "Mama Njeri", null, new byte[0], null, null, rid()).code().equals("INVALID"));
        check("complete with a signature but no name of the person who signed is refused", DispatchService.workerComplete(d1, wafula, r1.id(), "  ", null, png(500), null, null, rid()).message().contains("name"));
        check("a signature that is not a PNG is refused", DispatchService.workerComplete(d1, wafula, r1.id(), "Mama", null, "not a picture at all".getBytes(), null, null, rid()).message().contains("PNG"));
        check("a signature over 300 KB is refused", DispatchService.workerComplete(d1, wafula, r1.id(), "Mama", null, png(300 * 1024 + 1), null, null, rid()).message().contains("too large"));
        check("none of the refusals changed the task", DispatchService.byId(r1.id()).status() == Status.IN_PROGRESS && DispatchService.byId(r1.id()).completedAtUtc() == null);
        byte[] sig = png(2048); String cid = rid();
        Outcome oc = DispatchService.workerComplete(d1, wafula, r1.id(), "  Mama Njeri ", "  left at the gate  ", sig, -0.0917, 34.7680, cid);
        check("complete with signature and name: completed, completed time, name and note trimmed, signature kept", oc.ok() && oc.task().status() == Status.COMPLETED && oc.task().completedAtUtc() != null && oc.task().recipientName().equals("Mama Njeri") && oc.task().completionNote().equals("left at the gate") && oc.task().hasSignature());
        check("the position the phone reported is stored", Math.abs(Double.parseDouble(str("SELECT completed_lat FROM dispatch_tasks WHERE id=" + r1.id())) - (-0.0917)) < 1e-9 && Math.abs(Double.parseDouble(str("SELECT completed_lon FROM dispatch_tasks WHERE id=" + r1.id())) - 34.7680) < 1e-9);
        login(deskU);
        check("the desk can see the signature picture, byte for byte", Arrays.equals(DispatchService.signature(r1.id()), sig) && DispatchService.signature(t2) == null);
        login(nobU);
        check("a person with no access cannot read the signature", DispatchService.signature(r1.id()) == null);
        login(deskU);
        check("completing again with a new request is refused; replaying the same request is replayed and changes nothing", !DispatchService.workerComplete(d1, wafula, r1.id(), "Mama", null, sig, null, null, rid()).ok()
                && DispatchService.workerComplete(d1, wafula, r1.id(), "Mama Njeri", "left at the gate", sig, -0.0917, 34.7680, cid).replayed() && DispatchService.byId(r1.id()).version() == 4);
        String cancelDone = DispatchService.cancel(r1.id(), "changed my mind"), reassignDone = DispatchService.reassign(r1.id(), njoki);
        check("a completed task cannot be cancelled or reassigned, and the messages say it is completed", cancelDone != null && cancelDone.contains("already completed") && reassignDone != null && reassignDone.contains("completed") && reassignDone.contains("cannot be reassigned") && DispatchService.byId(r1.id()).assignedTo() == wafula);
        DispatchService.workerAccept(d1, wafula, t3, rid());
        Outcome ol = DispatchService.workerComplete(d1, wafula, t3, null, null, null, null, null, rid());
        check("Loading needs no signature or name: completes straight from accepted, no signature stored", ol.ok() && !ol.task().hasSignature() && ol.task().recipientName() == null && ol.task().status() == Status.COMPLETED);
        check("declining needs a reason (empty, 2 characters)", DispatchService.workerDecline(d1, wafula, t2, "", rid()).code().equals("INVALID") && DispatchService.workerDecline(d1, wafula, t2, "no", rid()).code().equals("INVALID") && DispatchService.byId(t2).status() == Status.ASSIGNED);
        Outcome od = DispatchService.workerDecline(d1, wafula, t2, "  Truck broke down  ", rid());
        check("decline with a reason: declined, reason kept trimmed", od.ok() && od.task().status() == Status.DECLINED && od.task().reason().equals("Truck broke down"));
        check("a declined task cannot be accepted or started by the same worker", !DispatchService.workerAccept(d1, wafula, t2, rid()).ok() && !DispatchService.workerStart(d1, wafula, t2, rid()).ok());
        login(nobU);
        check("a person without 'assign tasks' cannot reassign or cancel", DispatchService.reassign(t2, njoki) != null && DispatchService.cancel(t2, "no longer needed") != null);
        login(deskU);
        check("reassigning to an inactive or unknown worker is refused", DispatchService.reassign(t2, otieno) != null && DispatchService.reassign(t2, 99999) != null && DispatchService.reassign(99999, njoki) != null);
        check("the desk reassigns the declined task to Njoki: assigned again, to her, reason cleared, acceptance cleared, version grew", DispatchService.reassign(t2, njoki) == null && DispatchService.byId(t2).assignedTo() == njoki && DispatchService.byId(t2).status() == Status.ASSIGNED && DispatchService.byId(t2).reason() == null && DispatchService.byId(t2).acceptedAtUtc() == null && DispatchService.byId(t2).version() == 3);
        check("the old worker can no longer act on it: NOT_YOURS", DispatchService.workerAccept(d1, wafula, t2, rid()).code().equals("NOT_YOURS"));
        check("Njoki accepts and starts it", DispatchService.workerAccept(d2, njoki, t2, rid()).ok() && DispatchService.workerStart(d2, njoki, t2, rid()).ok());
        check("an in-progress task cannot be reassigned (the message names the worker)", DispatchService.reassign(t2, wafula) != null && DispatchService.reassign(t2, wafula).contains("Njoki Kariuki"));
        int t7 = newTask(loading, "Move shelves", wafula);
        DispatchService.workerAccept(d1, wafula, t7, rid());
        check("a task Wafula had ACCEPTED, when reassigned to Njoki: assigned again and the old acceptance time is cleared", DispatchService.byId(t7).acceptedAtUtc() != null && DispatchService.reassign(t7, njoki) == null && DispatchService.byId(t7).status() == Status.ASSIGNED && DispatchService.byId(t7).acceptedAtUtc() == null && DispatchService.byId(t7).assignedTo() == njoki);
        check("an urgent task is stored as urgent", DispatchService.create(delivery, "Urgent drug delivery", null, null, null, null, null, null, wafula, "  URGENT ", null).ok() && DispatchService.list(null, null).stream().anyMatch(x -> x.title().equals("Urgent drug delivery") && x.priority().equals("urgent")));
        int t8 = newTask(delivery, "Deliver doors", wafula);
        DispatchService.workerAccept(d1, wafula, t8, rid());
        check("a worker can decline a task he had already ACCEPTED (something came up), with a reason", DispatchService.workerDecline(d1, wafula, t8, "Vehicle needs repair", rid()).ok() && DispatchService.byId(t8).status() == Status.DECLINED);
        int t9 = newTask(delivery, "Deliver windows", wafula);
        DispatchService.workerAccept(d1, wafula, t9, rid());
        Outcome exact = DispatchService.workerComplete(d1, wafula, t9, "Mama Wanjiku", null, png(300 * 1024), null, null, rid());
        check("a signature of EXACTLY 300 KB is accepted (the limit is 'over 300 KB')", exact.ok() && exact.task().hasSignature() && DispatchService.signature(t9) != null && DispatchService.signature(t9).length == 300 * 1024);
        int t4 = newTask(delivery, "Deliver tiles", wafula);
        check("cancel needs a reason (empty, 2 characters)", DispatchService.cancel(t4, "") != null && DispatchService.cancel(t4, "no") != null && DispatchService.byId(t4).status() == Status.ASSIGNED);
        DispatchService.workerAccept(d1, wafula, t4, rid());
        check("the desk cancels an accepted task with a reason", DispatchService.cancel(t4, "  Customer cancelled the order ") == null && DispatchService.byId(t4).status() == Status.CANCELLED && DispatchService.byId(t4).reason().equals("Customer cancelled the order"));
        Outcome afterCancel = DispatchService.workerComplete(d1, wafula, t4, "Mama", null, png(100), null, null, rid());
        check("a worker cannot complete a cancelled task: BAD_STATE, 'cancelled'", !afterCancel.ok() && afterCancel.code().equals("BAD_STATE") && afterCancel.message().contains("cancelled"));
        check("cancelling twice is refused", DispatchService.cancel(t4, "again please") != null && DispatchService.cancel(99999, "no such task") != null);
        String shared = "shared-request-id"; int t5 = newTask(loading, "Move pallets", njoki), t6 = newTask(loading, "Move crates", wafula);
        check("the same request id from two different phones is not confused: each gets its own result", DispatchService.workerAccept(d2, njoki, t5, shared).ok() && DispatchService.workerAccept(d1, wafula, t6, shared).ok() && DispatchService.byId(t5).status() == Status.ACCEPTED && DispatchService.byId(t6).status() == Status.ACCEPTED);

        // ---- what a phone syncs
        List<Task> wAll = DispatchService.tasksFor(wafula, null);
        check("Wafula's phone sees only HIS tasks (never Njoki's)", wAll.stream().allMatch(t -> t.assignedTo() == wafula) && wAll.stream().noneMatch(t -> t.id() == t2 || t.id() == t5));
        check("they include finished, cancelled and refused ones from the last 30 days (the phone must learn of them)", wAll.stream().anyMatch(t -> t.id() == r1.id() && t.status() == Status.COMPLETED) && wAll.stream().anyMatch(t -> t.id() == t4 && t.status() == Status.CANCELLED));
        sql("UPDATE dispatch_tasks SET updated_at = datetime('now','-40 days') WHERE id = " + r1.id());
        check("a task finished more than 30 days ago is left out of a first sync", DispatchService.tasksFor(wafula, null).stream().noneMatch(t -> t.id() == r1.id()));
        sql("UPDATE dispatch_tasks SET updated_at = '2026-01-01 00:00:00' WHERE id = " + t3);
        sql("UPDATE dispatch_tasks SET updated_at = '2026-06-01 00:00:01' WHERE id = " + t4);
        List<Task> since = DispatchService.tasksFor(wafula, "2026-06-01 00:00:00");
        check("a later sync returns only what changed AFTER the given time", since.stream().anyMatch(t -> t.id() == t4) && since.stream().noneMatch(t -> t.id() == t3));
        check("a sync with the exact time of the last change returns nothing older or equal", DispatchService.tasksFor(wafula, "2026-06-01 00:00:01").stream().noneMatch(t -> t.id() == t4));
        sql("UPDATE dispatch_tasks SET updated_at = '2026-06-02 12:00:00' WHERE id = " + t6);
        sql("UPDATE dispatch_tasks SET updated_at = '2026-06-01 08:00:00' WHERE id = " + t9);
        sql("UPDATE dispatch_tasks SET updated_at = '2026-01-02 00:00:00' WHERE assigned_to = " + wafula + " AND id NOT IN (" + t4 + "," + t9 + "," + t6 + ")");   // isolate the three tasks under test
        List<Task> ordered = DispatchService.tasksFor(wafula, "2026-06-01 00:00:00");
        check("results come OLDEST change first: 06-01 00:00:01 (tiles), 06-01 08:00:00 (windows), 06-02 12:00:00 (crates), so the phone can keep the last time it saw", ordered.size() == 3 && ordered.get(0).id() == t4 && ordered.get(1).id() == t9 && ordered.get(2).id() == t6);
        check("desk list: filter by status; filter by worker (10 tasks so far; Njoki has the reassigned paint task, her pallets and the shelves)", DispatchService.list(null, null).size() == 10 && DispatchService.list(Status.COMPLETED, null).stream().allMatch(t -> t.status() == Status.COMPLETED)
                && DispatchService.list(null, njoki).stream().allMatch(t -> t.assignedTo() == njoki) && DispatchService.list(null, njoki).size() == 3);
        login(adminU);
        String delUsed = DispatchService.deleteType(delivery);
        check("a task type that tasks use cannot be deleted (it says to switch it off)", delUsed != null && delUsed.contains("Switch it off"));

        // ---- two phones racing for one task
        login(deskU);
        int bothWon = 0, noneWon = 0;
        for (int k = 0; k < 20; k++) {
            int race = newTask(loading, "Race " + k, wafula);
            CyclicBarrier gate = new CyclicBarrier(2); boolean[] ok = new boolean[2]; Thread[] th = new Thread[2];
            for (int q = 0; q < 2; q++) { final int qq = q; th[q] = new Thread(() -> { try { gate.await(); ok[qq] = DispatchService.workerAccept(d1, wafula, race, "race-" + race + "-" + qq).ok(); } catch (Exception e) { ok[qq] = false; } }); th[q].start(); }
            th[0].join(); th[1].join();
            int wins = (ok[0] ? 1 : 0) + (ok[1] ? 1 : 0); if (wins == 2) bothWon++; if (wins == 0) noneWon++;
        }
        check("two simultaneous accepts of one task: exactly one wins, every time (20 rounds)", bothWon == 0 && noneWon == 0);
        int dupRounds = 0;
        for (int k = 0; k < 15; k++) {
            int race = newTask(loading, "Replay " + k, wafula); String same = "same-" + race;
            CyclicBarrier gate = new CyclicBarrier(2); Outcome[] out = new Outcome[2]; Thread[] th = new Thread[2];
            for (int q = 0; q < 2; q++) { final int qq = q; th[q] = new Thread(() -> { try { gate.await(); out[qq] = DispatchService.workerAccept(d1, wafula, race, same); } catch (Exception e) { out[qq] = null; } }); th[q].start(); }
            th[0].join(); th[1].join();
            long applied = Arrays.stream(out).filter(o -> o != null && o.ok() && !o.replayed()).count(), replayed = Arrays.stream(out).filter(o -> o != null && o.ok() && o.replayed()).count();
            if (applied == 1 && replayed == 1 && DispatchService.events(race).stream().filter(e -> e.action().equals("accept")).count() == 1) dupRounds++;
        }
        check("the SAME request sent twice at the same moment (a retry racing its own first try): applied once, the other is a replay, one event (15 rounds)", dupRounds == 15);

        // ---- audit (hand-counted)
        check("audit: task types 3 added (Delivery, Loading, Spare) / 2 changed / 1 deleted", audit("TASK_TYPE_ADDED") == 3 && audit("TASK_TYPE_CHANGED") == 2 && audit("TASK_TYPE_DELETED") == 1);
        check("audit: pairing codes, pairings and revocations are recorded", audit("PHONE_PAIRED") >= 5 && audit("PHONE_REVOKED") == 1 && audit("PHONE_PAIRING_CODE") >= 6);
        check("audit: the lifecycle is recorded (assigned, accept, decline, complete, cancelled, reassigned x2)", audit("TASK_ASSIGNED") >= 6 && audit("TASK_ACCEPT") >= 4 && audit("TASK_DECLINE") == 2 && audit("TASK_COMPLETE") == 3 && audit("TASK_CANCELLED") == 1 && audit("TASK_REASSIGNED") == 2);
        check("the task permissions are in the catalog", SpecialPermissions.list().stream().map(SpecialPermissions.Definition::key).toList().containsAll(List.of("assign_tasks", "manage_dispatch_setup")));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
