// Leave rules against a real SQLite database. Calendar facts and day counts were worked out by hand and cross-checked in Python.
// 2026-11-02 is a Monday; 2026-12-25 a Friday; 2027-01-01 a Friday; 2028-12-25 a Monday.
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.LeaveService.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

public class LeaveServiceCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static LocalDate d(String s) { return LocalDate.parse(s); }
    static int audit(String a) throws Exception { AuditLog.flush(); return one("SELECT COUNT(*) FROM audit_log WHERE action='" + a + "'"); }
    static LeaveType type(String name) { return LeaveService.types(false).stream().filter(t -> t.name().equalsIgnoreCase(name)).findFirst().orElse(null); }
    static Set<DayOfWeek> MON_FRI = EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        // a legacy request with a free-text type, written BEFORE leave types existed as data
        sql("INSERT INTO employees (employee_number, name, status) VALUES ('E0','Legacy Larry','active')");
        int larry = one("SELECT id FROM employees WHERE employee_number='E0'");
        sql("INSERT INTO leave_requests (employee_id, leave_type, start_date, end_date, days_count, status) VALUES (" + larry + ", 'Study', '2026-03-02', '2026-03-03', 2, 'approved')");
        SchemaMigrations.runAll();
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();

        // ---- migration
        check("a free-text type already in use became a leave type, and the old request points at it", type("Study") != null && one("SELECT COUNT(*) FROM leave_requests WHERE leave_type_id=" + type("Study").id()) == 1);
        check("the six names the screens used to type in code are seeded ONCE as editable rows, with no limits", List.of("Annual", "Sick", "Maternity", "Paternity", "Casual", "Unpaid").stream().allMatch(n -> type(n) != null && type(n).daysPerYear() == null && type(n).active()));
        check("work days start as Monday to Friday; self-approval starts off", LeaveService.workDays().equals(MON_FRI) && !LeaveService.selfApprovalAllowed());
        check("the legacy request keeps its days and status", one("SELECT days_count FROM leave_requests WHERE employee_id=" + larry) == 2);

        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Hr','hr@x','h',3,'active'),('Clerk','clerk@x','h',3,'active'),('Nobody','nob@x','h',3,'active')");
        int hrU = one("SELECT id FROM users WHERE email='hr@x'"), clerkU = one("SELECT id FROM users WHERE email='clerk@x'"), nobU = one("SELECT id FROM users WHERE email='nob@x'");
        ModuleGrant rw = new ModuleGrant(true, true, true, false);
        admin.saveUserAccess(hrU, Set.of(admin.savePosition(null, "HR", "", Map.of("employees", rw), Set.of(), Set.of("approve_leave"))), null);
        admin.saveUserAccess(clerkU, Set.of(admin.savePosition(null, "Clerk", "", Map.of("employees", rw), Set.of(), Set.of())), null);
        admin.saveUserAccess(nobU, Set.of(), null);
        sql("INSERT INTO employees (employee_number, name, status, user_id) VALUES ('E1','Amina Hassan','active'," + hrU + "),('E2','Amina Hassan','active',NULL),('E3','Brian Otieno','active',NULL),('E4','Chege Mwangi','inactive',NULL)");
        int amina = one("SELECT id FROM employees WHERE employee_number='E1'"), amina2 = one("SELECT id FROM employees WHERE employee_number='E2'"), brian = one("SELECT id FROM employees WHERE employee_number='E3'"), chege = one("SELECT id FROM employees WHERE employee_number='E4'");

        // ---- setup is permissioned
        login(clerkU);
        check("without 'manage leave setup' every setup change is refused", LeaveService.saveType(null, "X", 5.0, false, true, true) != null && LeaveService.addHoliday(d("2026-11-11"), "x", false) != null && LeaveService.saveWorkDays(MON_FRI) != null
                && LeaveService.saveSelfApproval(true) != null && LeaveService.deleteType(type("Casual").id()) != null && LeaveService.deleteHoliday(1) != null && type("X") == null && LeaveService.holidays().isEmpty() && !LeaveService.selfApprovalAllowed());
        login(adminU);

        // ---- leave types
        check("blank name / 61 chars refused", LeaveService.saveType(null, "  ", 5.0, false, true, true) != null && LeaveService.saveType(null, "n".repeat(61), 5.0, false, true, true) != null);
        check("negative, 367 and NaN days refused by the service itself (the message says 0 to 366)", LeaveService.saveType(null, "Bad", -1.0, false, true, true) != null && LeaveService.saveType(null, "Bad", -1.0, false, true, true).contains("0 to 366")
                && LeaveService.saveType(null, "Bad", 367.0, false, true, true) != null && LeaveService.saveType(null, "Bad", 367.0, false, true, true).contains("0 to 366")
                && LeaveService.saveType(null, "Bad", Double.NaN, false, true, true) != null && LeaveService.saveType(null, "Bad", Double.NaN, false, true, true).contains("0 to 366") && type("Bad") == null);
        check("366 days a year is the most that is accepted", LeaveService.saveType(null, "Bad", 366.0, false, true, true) == null && LeaveService.deleteType(type("Bad").id()) == null);
        check("a duplicate name is refused by the service (says it already exists), whatever the capitals", LeaveService.saveType(null, "Annual", 5.0, false, true, true) != null && LeaveService.saveType(null, "Annual", 5.0, false, true, true).contains("already exists")
                && LeaveService.saveType(null, "ANNUAL", 5.0, false, true, true) != null && LeaveService.saveType(null, "ANNUAL", 5.0, false, true, true).contains("already exists"));
        check("Annual: 21 working days a year", LeaveService.saveType(type("Annual").id(), "Annual", 21.0, false, true, true) == null && type("Annual").daysPerYear() == 21.0);
        check("editing a type keeping its own name (different capitals) is allowed", LeaveService.saveType(type("Annual").id(), "annual", 21.0, false, true, true) == null && type("Annual") != null);
        check("Annual renamed back", LeaveService.saveType(type("Annual").id(), "Annual", 21.0, false, true, true) == null);
        check("Sick: 14 working days; Maternity: 90 CALENDAR days; Compassionate added with 5", LeaveService.saveType(type("Sick").id(), "Sick", 14.0, false, true, true) == null
                && LeaveService.saveType(type("Maternity").id(), "Maternity", 90.0, true, true, true) == null && LeaveService.saveType(null, "Compassionate", 5.0, false, true, true) == null);
        check("editing a type that does not exist says so", LeaveService.saveType(99999, "Ghost", 1.0, false, true, true) != null);
        check("an unused type is deleted; a missing one says so", LeaveService.deleteType(type("Compassionate").id()) == null && type("Compassionate") == null && LeaveService.deleteType(99999) != null);
        check("Casual (never used) deleted; running the migration again does NOT bring it back", LeaveService.deleteType(type("Casual").id()) == null && afterReseed(() -> type("Casual") == null));

        // ---- holidays and work days
        check("holiday validation: no date, blank name refused", LeaveService.addHoliday(null, "x", false) != null && LeaveService.addHoliday(d("2026-11-11"), " ", false) != null);
        check("add: Christmas (every year), New Year (every year), a one-off on 2026-11-11", LeaveService.addHoliday(d("2026-12-25"), "Christmas", true) == null && LeaveService.addHoliday(d("2027-01-01"), "New Year", true) == null && LeaveService.addHoliday(d("2026-11-11"), "One-off day", false) == null);
        Holiday christmas = LeaveService.holidays().stream().filter(h -> h.name().equals("Christmas")).findFirst().get();
        login(clerkU);
        String noDel = LeaveService.deleteHoliday(christmas.id());
        login(adminU);
        check("without the permission an EXISTING holiday cannot be deleted (and the message says why)", noDel != null && noDel.contains("permission") && LeaveService.holidays().stream().anyMatch(h -> h.id() == christmas.id()));
        check("the same holiday twice is refused; the list is by date", LeaveService.addHoliday(d("2026-12-25"), "christmas", true) != null && LeaveService.holidays().size() == 3 && LeaveService.holidays().get(0).date().equals(d("2026-11-11")));
        check("no work day chosen refused", LeaveService.saveWorkDays(Set.of()) != null && LeaveService.saveWorkDays(null) != null);
        sql("INSERT OR REPLACE INTO settings (key,value) VALUES ('work_days','0,8,x')");
        check("a malformed work-days setting falls back to Monday-Friday", LeaveService.workDays().equals(MON_FRI));
        sql("DELETE FROM settings WHERE key='work_days'");

        // ---- counting days (hand-computed; see header)
        LeaveType annual = type("Annual"), mat = type("Maternity");
        List<Holiday> hol = LeaveService.holidays();
        check("Mon 2 - Fri 6 Nov: 5 working days", LeaveService.countDays(d("2026-11-02"), d("2026-11-06"), annual, MON_FRI, hol) == 5);
        check("Mon 2 - Mon 9 Nov: 6 (the weekend is not counted)", LeaveService.countDays(d("2026-11-02"), d("2026-11-09"), annual, MON_FRI, hol) == 6);
        check("a weekend alone: 0", LeaveService.countDays(d("2026-11-07"), d("2026-11-08"), annual, MON_FRI, hol) == 0);
        check("Mon 9 - Fri 13 Nov with a one-off holiday on Wed 11: 4", LeaveService.countDays(d("2026-11-09"), d("2026-11-13"), annual, MON_FRI, hol) == 4);
        check("a CALENDAR-days type counts every day: Mon 9 - Fri 13 = 5, Mon 2 - Sun 8 = 7 (holiday and weekend included)", LeaveService.countDays(d("2026-11-09"), d("2026-11-13"), mat, MON_FRI, hol) == 5 && LeaveService.countDays(d("2026-11-02"), d("2026-11-08"), mat, MON_FRI, hol) == 7);
        check("Dec 21-31 2026 with Christmas on Fri 25: 8", LeaveService.countDays(d("2026-12-21"), d("2026-12-31"), annual, MON_FRI, hol) == 8);
        check("a yearly holiday applies in later years: 24-27 Dec 2027 (Christmas is a Saturday): 2; 22-26 Dec 2028 (Christmas is a Monday): 2", LeaveService.countDays(d("2027-12-24"), d("2027-12-27"), annual, MON_FRI, hol) == 2 && LeaveService.countDays(d("2028-12-22"), d("2028-12-26"), annual, MON_FRI, hol) == 2);
        check("a six-day work week (Mon-Sat): 2-8 Nov counts 6", LeaveService.countDays(d("2026-11-02"), d("2026-11-08"), annual, EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.SATURDAY), hol) == 6);
        check("end before start / no dates: 0", LeaveService.countDays(d("2026-11-06"), d("2026-11-02"), annual, MON_FRI, hol) == 0 && LeaveService.countDays(null, d("2026-11-02"), annual, MON_FRI, hol) == 0);
        check("a single working day: 1; a single holiday: 0", LeaveService.countDays(d("2026-11-02"), d("2026-11-02"), annual, MON_FRI, hol) == 1 && LeaveService.countDays(d("2026-12-25"), d("2026-12-25"), annual, MON_FRI, hol) == 0);
        check("saved work week Mon-Sat is used by daysFor; then back to Mon-Fri", LeaveService.saveWorkDays(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.SATURDAY)) == null && LeaveService.daysFor(annual, d("2026-11-02"), d("2026-11-08")) == 6
                && LeaveService.saveWorkDays(MON_FRI) == null && LeaveService.daysFor(annual, d("2026-11-02"), d("2026-11-08")) == 5);

        // ---- applying (Amina, Annual 21). Pending days count against the balance.
        SessionManager.getInstance().logout();
        check("signed out: cannot record leave", !LeaveService.apply(amina, annual.id(), d("2026-11-02"), d("2026-11-06"), "x").ok());
        login(nobU);
        check("a person without HR access cannot record leave", !LeaveService.apply(amina, annual.id(), d("2026-11-02"), d("2026-11-06"), "x").ok());
        login(clerkU);
        Result a1 = LeaveService.apply(amina, annual.id(), d("2026-11-02"), d("2026-11-06"), "  family  ");
        check("A1: Mon 2 - Fri 6 Nov = 5 days recorded as pending, reason trimmed", a1.ok() && LeaveService.byId(a1.id()).days() == 5 && LeaveService.byId(a1.id()).status() == Status.PENDING && "family".equals(LeaveService.byId(a1.id()).reason()));
        LeaveService.Preview pv = LeaveService.preview(amina, annual.id(), d("2026-11-09"), d("2026-11-10"));
        check("preview of Mon 9 - Tue 10 Nov: 2 days, 21 - 5 pending - 2 = 14 left, no problem", pv.problem() == null && pv.days() == 2 && pv.remainingAfter() == 14.0);
        Result a2 = LeaveService.apply(amina, annual.id(), d("2026-11-09"), d("2026-11-10"), null);
        check("A2: 9-10 Nov = 2 days", a2.ok() && LeaveService.byId(a2.id()).days() == 2);
        Balance b0 = LeaveService.balance(amina, annual.id(), 2026);
        check("balance: entitled 21, approved 0, pending 7, remaining 14", b0.entitled() == 21.0 && b0.approved() == 0 && b0.pending() == 7 && b0.remaining() == 14.0);
        Result over = LeaveService.apply(amina, annual.id(), d("2026-11-16"), d("2026-12-08"), "long");
        check("Nov 16 - Dec 8 needs 17 working days but only 14 are left: refused, naming both numbers", !over.ok() && over.error().contains("Only 14 of 21") && over.error().contains("needs 17"));
        Result ov = LeaveService.apply(amina, annual.id(), d("2026-11-06"), d("2026-11-10"), null);
        check("overlapping her waiting leave is refused, naming the dates", !ov.ok() && ov.error().contains("2026-11-02") && ov.error().contains("pending"));
        Result a3 = LeaveService.apply(amina, annual.id(), d("2026-11-16"), d("2026-11-27"), null);
        check("A3: Nov 16 - 27 = 10 days fits (14 left -> 4)", a3.ok() && LeaveService.byId(a3.id()).days() == 10 && LeaveService.balance(amina, annual.id(), 2026).remaining() == 4.0);
        check("a request of only a weekend is refused", !LeaveService.apply(amina2, annual.id(), d("2026-11-07"), d("2026-11-08"), null).ok() && LeaveService.apply(amina2, annual.id(), d("2026-11-07"), d("2026-11-08"), null).error().contains("no working days"));
        check("the last day before the first day is refused", !LeaveService.apply(amina2, annual.id(), d("2026-11-06"), d("2026-11-02"), null).ok());
        check("no dates / no type are refused", !LeaveService.apply(amina2, annual.id(), null, d("2026-11-02"), null).ok() && !LeaveService.apply(amina2, 99999, d("2026-11-02"), d("2026-11-02"), null).ok());
        check("367 days is refused, 366 allowed (a year of unpaid leave)", !LeaveService.apply(brian, type("Unpaid").id(), d("2030-01-01"), d("2031-01-02"), null).ok() && LeaveService.preview(brian, type("Unpaid").id(), d("2030-01-01"), d("2030-12-31")).problem() == null);
        check("an inactive employee cannot have leave recorded", !LeaveService.apply(chege, annual.id(), d("2026-11-02"), d("2026-11-03"), null).ok());
        login(adminU);
        boolean switchedOff = LeaveService.saveType(type("Paternity").id(), "Paternity", null, false, true, false) == null;
        login(clerkU);
        Result usedOff = LeaveService.apply(brian, type("Paternity").id(), d("2026-11-02"), d("2026-11-03"), null);
        login(adminU);
        boolean switchedOn = LeaveService.saveType(type("Paternity").id(), "Paternity", null, false, true, true) == null;
        login(clerkU);
        check("a leave type that is switched off cannot be used (and works again when switched on)", switchedOff && !usedOff.ok() && usedOff.error().contains("switched off") && switchedOn);
        Result e2 = LeaveService.apply(amina2, annual.id(), d("2026-11-02"), d("2026-11-06"), null);
        check("the other 'Amina Hassan' (same name, different person) is unaffected: her own balance is 21 - 5 = 16", e2.ok() && LeaveService.balance(amina2, annual.id(), 2026).remaining() == 16.0 && LeaveService.balance(amina, annual.id(), 2026).remaining() == 4.0);
        Result unp = LeaveService.apply(brian, type("Unpaid").id(), d("2026-11-02"), d("2026-11-13"), null);
        check("a type with no limit has no balance: Nov 2-13 = 9 working days (Nov 11 is a holiday), remaining is none", unp.ok() && LeaveService.byId(unp.id()).days() == 9 && LeaveService.balance(brian, type("Unpaid").id(), 2026).remaining() == null && LeaveService.balance(brian, type("Unpaid").id(), 2026).entitled() == null);
        Result mt = LeaveService.apply(amina2, mat.id(), d("2026-12-14"), d("2027-03-13"), "maternity");
        check("Maternity counts calendar days: 14 Dec - 13 Mar = 90 days (18 in 2026 + 72 in 2027)", mt.ok() && LeaveService.byId(mt.id()).days() == 90
                && LeaveService.balance(amina2, mat.id(), 2026).pending() == 18 && LeaveService.balance(amina2, mat.id(), 2027).pending() == 72);
        check("the 90-day entitlement is per CALENDAR YEAR: 72 left in 2026, 18 left in 2027", LeaveService.balance(amina2, mat.id(), 2026).remaining() == 72.0 && LeaveService.balance(amina2, mat.id(), 2027).remaining() == 18.0);
        Result matOver = LeaveService.apply(amina2, mat.id(), d("2027-03-14"), d("2027-04-01"), null);
        check("Mar 14 - Apr 1 2027 needs 19 calendar days but only 18 are left in 2027: refused naming 2027", !matOver.ok() && matOver.error().contains("Only 18 of 90") && matOver.error().contains("2027") && matOver.error().contains("needs 19"));
        check("Mar 14 - Mar 31 2027 (18 days) exactly fits", LeaveService.preview(amina2, mat.id(), d("2027-03-14"), d("2027-03-31")).problem() == null && LeaveService.preview(amina2, mat.id(), d("2027-03-14"), d("2027-03-31")).remainingAfter() == 0.0);
        // year boundary: Brian, Annual, 28 Dec 2026 - 5 Jan 2027, New Year is a yearly holiday
        Result yb = LeaveService.apply(brian, annual.id(), d("2026-12-28"), d("2027-01-05"), null);
        check("across New Year: 2026 takes 4 days (28-31 Dec), 2027 takes 2 (Jan 1 is a holiday; 4, 5 Jan): 6 in all", yb.ok() && LeaveService.byId(yb.id()).days() == 6
                && LeaveService.balance(brian, annual.id(), 2026).pending() == 4 && LeaveService.balance(brian, annual.id(), 2027).pending() == 2 && LeaveService.balance(brian, annual.id(), 2026).remaining() == 17.0 && LeaveService.balance(brian, annual.id(), 2027).remaining() == 19.0);
        check("preview with a leave type that does not exist: a problem, not a crash", LeaveService.preview(amina, 99999, d("2026-11-02"), d("2026-11-03")).problem() != null && LeaveService.preview(amina, 99999, d("2026-11-02"), d("2026-11-03")).problem().contains("leave type"));
        LeaveService.Preview twoYears = LeaveService.preview(larry, mat.id(), d("2026-12-01"), d("2027-04-01"));
        check("a request whose FIRST year fits (31 of 90) but whose SECOND does not (91 of 90 in 2027) is refused, naming 2027", twoYears.problem() != null && twoYears.problem().contains("2027") && twoYears.problem().contains("needs 91"));
        check("the same request ending Mar 31 (90 days in 2027) just fits", LeaveService.preview(larry, mat.id(), d("2026-12-01"), d("2027-03-31")).problem() == null);
        // Sick for the approval re-check later
        Result s1 = LeaveService.apply(brian, type("Sick").id(), d("2026-11-16"), d("2026-11-27"), null);
        check("Sick (14): Nov 16-27 = 10 days", s1.ok());
        Result s2o = LeaveService.apply(brian, type("Sick").id(), d("2026-12-07"), d("2026-12-11"), null);
        check("a second sick request of 5 would make 15 > 14: refused", !s2o.ok() && s2o.error().contains("Only 4 of 14"));
        Result s2 = LeaveService.apply(brian, type("Sick").id(), d("2026-11-30"), d("2026-12-03"), null);
        check("4 more days make exactly 14: allowed", s2.ok() && LeaveService.balance(brian, type("Sick").id(), 2026).remaining() == 0.0);

        // ---- deciding
        login(clerkU);
        check("the clerk (no approve-leave permission) cannot decide", LeaveService.decide(a1.id(), true, null) != null && LeaveService.byId(a1.id()).status() == Status.PENDING);
        login(nobU);
        check("a person with no access cannot decide", LeaveService.decide(a1.id(), true, null) != null);
        login(hrU);
        check("a missing request says so", LeaveService.decide(424242, true, null) != null);
        check("HR approves A1 (Amina is HR's OWN record: self-approval is off) -> refused: 'your own leave'", LeaveService.decide(a1.id(), true, null) != null && LeaveService.decide(a1.id(), true, null).contains("own leave"));
        check("HR approves the OTHER Amina's request (same name): the right person's leave changes", LeaveService.decide(e2.id(), true, "  ok  ") == null && LeaveService.byId(e2.id()).status() == Status.APPROVED && LeaveService.byId(a1.id()).status() == Status.PENDING);
        Leave decided = LeaveService.byId(e2.id());
        check("the decision records who, when, and the trimmed note", decided.approvedBy() == hrU && decided.reviewedAtUtc() != null && "ok".equals(decided.reviewerNote()) && decided.approvedByName() != null);
        check("deciding twice is refused saying it was already approved", LeaveService.decide(e2.id(), false, "changed my mind").contains("already approved"));
        // Amina 1's requests are decided by someone else: the administrator (not linked to her record)
        login(adminU);
        check("a refusal needs a reason (empty, 2 characters)", LeaveService.decide(a2.id(), false, "") != null && LeaveService.decide(a2.id(), false, "no") != null && LeaveService.byId(a2.id()).status() == Status.PENDING);
        check("the administrator refuses A2 with a reason", LeaveService.decide(a2.id(), false, "Short staffed that week") == null && LeaveService.byId(a2.id()).status() == Status.REJECTED && "Short staffed that week".equals(LeaveService.byId(a2.id()).reviewerNote()));
        check("a refused request frees the days: pending 10 (A1 5 + A3 10 = 15?) -> Amina: approved 0, pending 15, remaining 6", LeaveService.balance(amina, annual.id(), 2026).pending() == 15 && LeaveService.balance(amina, annual.id(), 2026).remaining() == 6.0);
        check("...and the refused dates can be asked for again (Nov 9-10 is free)", LeaveService.preview(amina, annual.id(), d("2026-11-09"), d("2026-11-10")).problem() == null);
        check("the administrator approves A1: approved 5, pending 10, remaining 6", LeaveService.decide(a1.id(), true, null) == null && LeaveService.balance(amina, annual.id(), 2026).approved() == 5 && LeaveService.balance(amina, annual.id(), 2026).pending() == 10 && LeaveService.balance(amina, annual.id(), 2026).remaining() == 6.0);
        // self-approval through the setting
        login(clerkU);
        Result a4 = LeaveService.apply(amina, annual.id(), d("2026-12-14"), d("2026-12-15"), null);
        check("A4: Dec 14-15 = 2 days", a4.ok() && LeaveService.byId(a4.id()).days() == 2);
        login(hrU);
        check("HR still cannot approve her own leave (A4)", LeaveService.decide(a4.id(), true, null) != null);
        login(adminU);
        check("the administrator switches self-approval ON", LeaveService.saveSelfApproval(true) == null && LeaveService.selfApprovalAllowed());
        login(hrU);
        check("now HR may approve her own leave", LeaveService.decide(a4.id(), true, null) == null && LeaveService.byId(a4.id()).status() == Status.APPROVED);
        login(adminU);
        check("self-approval switched OFF again", LeaveService.saveSelfApproval(false) == null && !LeaveService.selfApprovalAllowed());
        check("Amina's year: approved 7 (A1 5 + A4 2), pending 10 (A3), remaining 4", LeaveService.balance(amina, annual.id(), 2026).approved() == 7 && LeaveService.balance(amina, annual.id(), 2026).pending() == 10 && LeaveService.balance(amina, annual.id(), 2026).remaining() == 4.0);

        // approval re-check: entitlement lowered after both Sick requests were made
        check("(setup) the Sick entitlement is lowered to 10", LeaveService.saveType(type("Sick").id(), "Sick", 10.0, false, true, true) == null);
        check("approving the 10-day sick request still fits (10 <= 10)", LeaveService.decide(s1.id(), true, null) == null);
        String recheck = LeaveService.decide(s2.id(), true, null);
        check("approving the 4-day one would take Brian over 10 (10 approved + 4): refused at approval time, naming the numbers", recheck != null && recheck.contains("over the 10 days") && recheck.contains("10 already approved") && LeaveService.byId(s2.id()).status() == Status.PENDING);
        check("it can still be refused", LeaveService.decide(s2.id(), false, "Over the sick-leave limit") == null);
        // overlap re-check at approval: requests made before any overlap check existed (legacy rows) can overlap
        sql("INSERT INTO leave_requests (employee_id, leave_type, leave_type_id, start_date, end_date, days_count, status) VALUES (" + larry + ", 'Annual', " + annual.id() + ", '2026-03-03', '2026-03-04', 2, 'pending')");
        int legacyOverlap = one("SELECT id FROM leave_requests WHERE employee_id=" + larry + " AND leave_type='Annual'");
        String ovErr = LeaveService.decide(legacyOverlap, true, null);
        check("a legacy pending request that overlaps Larry's APPROVED leave (Mar 2-3) cannot be approved: refused naming the dates", ovErr != null && ovErr.contains("overlaps") && ovErr.contains("2026-03-02") && LeaveService.byId(legacyOverlap).status() == Status.PENDING);
        // lists and who is on leave
        check("list by status", LeaveService.list(Status.APPROVED, null, null).stream().allMatch(l -> l.status() == Status.APPROVED) && LeaveService.list(Status.PENDING, null, null).stream().allMatch(l -> l.status() == Status.PENDING));
        check("list by employee: only Brian's", LeaveService.list(null, brian, null).stream().allMatch(l -> l.employeeId() == brian) && LeaveService.list(null, brian, null).size() == 4);
        check("list by type: only Sick", LeaveService.list(null, null, type("Sick").id()).stream().allMatch(l -> l.typeName().equals("Sick")) && LeaveService.list(null, null, type("Sick").id()).size() == 2);
        check("newest first", LeaveService.list(null, null, null).get(0).id() > LeaveService.list(null, null, null).get(1).id());
        Set<Integer> on = LeaveService.onLeave(d("2026-11-04"));
        check("on leave on Wed 4 Nov: Amina (A1 approved) and the other Amina (approved); not Brian (unpaid is pending)", on.contains(amina) && on.contains(amina2) && !on.contains(brian));
        check("an approved leave covers its FIRST and LAST day: Amina on Mon 2 and on Fri 6 Nov, not on Fri 30 Oct nor Mon 9 Nov", LeaveService.onLeave(d("2026-11-02")).contains(amina) && LeaveService.onLeave(d("2026-11-06")).contains(amina)
                && !LeaveService.onLeave(d("2026-10-30")).contains(amina) && !LeaveService.onLeave(d("2026-11-09")).contains(amina));
        check("not on leave on Sat 7 Nov; pending A3 (Nov 16-27) does not count but Brian's approved Sick (Nov 16-27) does", !LeaveService.onLeave(d("2026-11-07")).contains(amina) && LeaveService.onLeave(d("2026-11-20")).contains(brian) && !LeaveService.onLeave(d("2026-11-20")).contains(amina));
        check("(setup) the legacy 'Study' type gets a limit of 4 days and is switched off", LeaveService.saveType(type("Study").id(), "Study", 4.0, false, true, false) == null);
        List<Balance> all = LeaveService.balances(2026);
        long limited = LeaveService.types(true).stream().filter(t -> t.daysPerYear() != null).count();
        int activePeople = one("SELECT COUNT(*) FROM employees WHERE status <> 'inactive'");
        check("balances for the year: every ACTIVE employee (4: Larry, both Aminas, Brian) x every ACTIVE type with a limit (a switched-off one is left out), none for the inactive employee", activePeople == 4 && all.stream().noneMatch(b -> "Study".equals(b.typeName())) && all.size() == activePeople * limited && all.stream().noneMatch(b -> b.employeeId() == chege));
        check("the balances table agrees with balance(): Amina / Annual remaining 4", all.stream().filter(b -> b.employeeId() == amina && b.typeName().equals("Annual")).findFirst().get().remaining() == 4.0);

        // approved days in 2026: E2 5 + A1 5 + A4 2 + Brian's sick 10 + Larry's legacy 'Study' (Mon 2 - Tue 3 Mar) 2 = 24; none approved in 2027
        check("approved days in a year across every employee and type: 2026 = 24, 2027 = 0", LeaveService.approvedDays(2026) == 24 && LeaveService.approvedDays(2027) == 0);
        // a request that arrived WITHOUT a type id (an older app version, an import, a restored backup) is still matched to its type by name
        sql("INSERT INTO leave_requests (employee_id, leave_type, start_date, end_date, days_count, status) VALUES (" + larry + ", ' Annual ', '2026-08-03', '2026-08-04', 2, 'approved')");
        check("a leave row with no type id but the text 'Annual' still counts: approved days in 2026 become 26 (24 + Mon 3 and Tue 4 Aug = 2); Larry's Annual: approved 2, waiting 2 (the legacy Mar 3-4 row), so 21 - 2 - 2 = 17 left", LeaveService.approvedDays(2026) == 26 && LeaveService.balance(larry, annual.id(), 2026).approved() == 2
                && LeaveService.balance(larry, annual.id(), 2026).pending() == 2 && LeaveService.balance(larry, annual.id(), 2026).remaining() == 17.0 && LeaveService.list(null, larry, annual.id()).size() == 2 && LeaveService.list(null, larry, type("Study").id()).size() == 1);
        // ---- deleting types and holidays
        String delUsed = LeaveService.deleteType(annual.id());
        check("a type with requests behind it cannot be deleted: the service says to switch it off", delUsed != null && delUsed.contains("Switch it off") && type("Annual") != null);
        Holiday oneOff = LeaveService.holidays().stream().filter(h -> h.name().equals("One-off day")).findFirst().get();
        check("a holiday can be deleted; deleting it again says it is gone", LeaveService.deleteHoliday(oneOff.id()) == null && LeaveService.holidays().size() == 2 && LeaveService.deleteHoliday(oneOff.id()) != null);
        check("(the one-off holiday no longer reduces days: Mon 9 - Fri 13 Nov is 5 again)", LeaveService.daysFor(annual, d("2026-11-09"), d("2026-11-13")) == 5);

        // ---- audit (hand-counted)
        // requests made: A1, A2, A3, A4, E2, unpaid(brian), maternity, year-boundary, S1, S2 = 10;  approvals: E2, A1, A4, S1 = 4;  refusals: A2, S2 = 2
        // types: added Compassionate = 1; changed: Annual, annual, Annual(back), Sick(14), Maternity, Paternity off, Paternity on, Sick(10) = 8; deleted: Compassionate, Casual = 2
        // holidays added 3, deleted 1; work days changed 2 (Mon-Sat, Mon-Fri); self-approval changed 2
        check("audit: 10 requests, 4 approvals, 2 refusals", audit("LEAVE_REQUESTED") == 10 && audit("LEAVE_APPROVED") == 4 && audit("LEAVE_REFUSED") == 2);
        check("audit: leave types 2 added (Compassionate, the 366-day test type) / 9 changed / 3 deleted (those two and Casual)", audit("LEAVE_TYPE_ADDED") == 2 && audit("LEAVE_TYPE_CHANGED") == 9 && audit("LEAVE_TYPE_DELETED") == 3);
        check("audit: holidays 3 added / 1 deleted; work days 2; self-approval 2", audit("HOLIDAY_ADDED") == 3 && audit("HOLIDAY_DELETED") == 1 && audit("WORK_DAYS_CHANGED") == 2 && audit("LEAVE_SELF_APPROVAL") == 2);
        check("the approve and manage permissions are in the catalog", SpecialPermissions.list().stream().map(SpecialPermissions.Definition::key).toList().containsAll(List.of("approve_leave", "manage_leave_setup")));

        // ---- two people deciding the SAME request at the same moment: exactly one wins (25 rounds)
        List<Integer> ids = new ArrayList<>();
        LocalDate day = d("2028-01-03");   // a Monday
        for (int k = 0; k < 25; k++) { Result r = LeaveService.apply(brian, type("Unpaid").id(), day.plusDays(7L * k), day.plusDays(7L * k), null); if (r.ok()) ids.add(r.id()); }
        check("(setup) 25 one-day requests on 25 different Mondays", ids.size() == 25);
        int bothWon = 0, noneWon = 0;
        for (int rid : ids) {
            java.util.concurrent.CyclicBarrier gate = new java.util.concurrent.CyclicBarrier(2); String[] res = new String[2];
            Thread[] th = new Thread[2];
            for (int k = 0; k < 2; k++) { final int kk = k; th[k] = new Thread(() -> { try { gate.await(); res[kk] = LeaveService.decide(rid, true, null); } catch (Exception e) { res[kk] = "error " + e; } }); th[k].start(); }
            th[0].join(); th[1].join();
            int wins = (res[0] == null ? 1 : 0) + (res[1] == null ? 1 : 0);
            if (wins == 2) bothWon++; if (wins == 0) noneWon++;
        }
        AuditLog.flush();
        check("two simultaneous decisions on one request: it is never decided twice (0 of 25 rounds), and always decided once", bothWon == 0 && noneWon == 0
                && one("SELECT COUNT(*) FROM audit_log WHERE action='LEAVE_APPROVED'") == 4 + 25);

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
    interface Supplier2 { boolean get(); }
    static boolean afterReseed(Supplier2 s) { LeaveService.ensureTables(); return s.get(); }
}
