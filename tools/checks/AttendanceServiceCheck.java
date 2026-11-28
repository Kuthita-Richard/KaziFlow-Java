// Attendance rules against a real SQLite database. Dates are relative to the real today (attendance can never be recorded in the future).
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.AttendanceService.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

public class AttendanceServiceCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static LocalTime t(String s) { return LocalTime.parse(s); }
    static int audit(String a) throws Exception { AuditLog.flush(); return one("SELECT COUNT(*) FROM audit_log WHERE action='" + a + "'"); }
    static Row row(LocalDate day, int emp) { return AttendanceService.dayReport(day).stream().filter(r -> r.employeeId() == emp).findFirst().orElse(null); }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Clerk','clerk@x','h',3,'active'),('Nobody','nob@x','h',3,'active')");
        int clerkU = one("SELECT id FROM users WHERE email='clerk@x'"), nobU = one("SELECT id FROM users WHERE email='nob@x'");
        admin.saveUserAccess(clerkU, Set.of(admin.savePosition(null, "Clerk", "", Map.of("employees", new ModuleGrant(true, true, true, false)), Set.of(), Set.of())), null);
        admin.saveUserAccess(nobU, Set.of(), null);
        sql("INSERT INTO employees (employee_number, name, status) VALUES ('E1','Amina','active'),('E2','Brian','active'),('E3','Dina','active'),('E4','Chege','inactive')");
        int amina = one("SELECT id FROM employees WHERE employee_number='E1'"), brian = one("SELECT id FROM employees WHERE employee_number='E2'"), dina = one("SELECT id FROM employees WHERE employee_number='E3'"), chege = one("SELECT id FROM employees WHERE employee_number='E4'");
        LocalDate today = LocalDate.now(), day = today.minusDays(3), day2 = today.minusDays(5), day3 = today.minusDays(4);
        // Dina has APPROVED leave from 6 days ago to 3 days ago (covers day, day2, day3)
        sql("INSERT INTO leave_requests (employee_id, leave_type, leave_type_id, start_date, end_date, days_count, status) VALUES (" + dina + ", 'Annual', " + one("SELECT id FROM leave_types WHERE name='Annual'") + ", '" + today.minusDays(6) + "', '" + day + "', 4, 'approved')");
        // ... and PENDING leave for Brian (not approved: must not count)
        sql("INSERT INTO leave_requests (employee_id, leave_type, leave_type_id, start_date, end_date, days_count, status) VALUES (" + brian + ", 'Annual', " + one("SELECT id FROM leave_types WHERE name='Annual'") + ", '" + today.minusDays(6) + "', '" + day + "', 4, 'pending')");

        login(adminU);
        // ---- the late cut-off is a setting
        check("until changed, the late cut-off is 08:30", AttendanceService.lateAfter().equals(t("08:30")));
        check("08:30 is not late; 08:31 is; no time is not", AttendanceService.statusForCheckIn(t("08:30")).equals("present") && AttendanceService.statusForCheckIn(t("08:31")).equals("late") && AttendanceService.statusForCheckIn(null).equals("present") && AttendanceService.statusForCheckIn(t("07:00")).equals("present"));
        login(clerkU);
        check("without the setup permission the cut-off cannot be changed", AttendanceService.saveLateAfter("09:00") != null && AttendanceService.lateAfter().equals(t("08:30")));
        login(adminU);
        check("a cut-off that is not a time is refused (empty, 25:99, 9:00, abc, null)", AttendanceService.saveLateAfter("") != null && AttendanceService.saveLateAfter("25:99") != null && AttendanceService.saveLateAfter("9:00") != null && AttendanceService.saveLateAfter("abc") != null && AttendanceService.saveLateAfter(null) != null && AttendanceService.lateAfter().equals(t("08:30")));
        check("the cut-off is changed to 09:00 and then follows it: 09:00 present, 09:01 late, 08:31 present", AttendanceService.saveLateAfter(" 09:00 ") == null && AttendanceService.lateAfter().equals(t("09:00")) && AttendanceService.statusForCheckIn(t("09:00")).equals("present") && AttendanceService.statusForCheckIn(t("09:01")).equals("late") && AttendanceService.statusForCheckIn(t("08:31")).equals("present"));
        sql("INSERT OR REPLACE INTO settings (key,value) VALUES ('attendance_late_after','abc')");
        check("a damaged stored cut-off falls back to 08:30", AttendanceService.lateAfter().equals(t("08:30")));
        check("cut-off back to 08:30", AttendanceService.saveLateAfter("08:30") == null && AttendanceService.lateAfter().equals(t("08:30")));

        // ---- reading a day: nothing recorded
        List<Row> rows = AttendanceService.dayReport(day);
        check("the report lists the ACTIVE employees by name (Amina, Brian, Dina) and not the inactive one", rows.size() == 3 && rows.get(0).employeeName().equals("Amina") && rows.get(1).employeeName().equals("Brian") && rows.get(2).employeeName().equals("Dina") && rows.stream().noneMatch(r -> r.employeeId() == chege));
        check("with nothing recorded, nobody is 'absent': Amina and Brian are 'not recorded' (effective null)", row(day, amina).effective() == null && !row(day, amina).recorded() && row(day, brian).effective() == null);
        check("Dina has approved leave covering the day: effective 'on-leave' (from the leave records); Brian's PENDING leave does not count", row(day, dina).onApprovedLeave() && row(day, dina).effective().equals("on-leave") && !row(day, dina).recorded() && !row(day, brian).onApprovedLeave());
        Map<String, Integer> cnt0 = AttendanceService.counts(day);
        check("counts: present 0, late 0, absent 0, on-leave 1, not recorded 2", cnt0.get("present") == 0 && cnt0.get("late") == 0 && cnt0.get("absent") == 0 && cnt0.get("on-leave") == 1 && cnt0.get("not-recorded") == 2);

        // ---- recording
        check("record Amina present 07:55 - 17:10", AttendanceService.record(amina, day, "present", t("07:55"), t("17:10"), "  on time  ") == null);
        Row ra = row(day, amina);
        check("stored: present, 07:55, 17:10, note trimmed", ra.recorded() && ra.status().equals("present") && ra.checkIn().equals(t("07:55")) && ra.checkOut().equals(t("17:10")) && "on time".equals(ra.notes()));
        int firstId = ra.id();
        check("recording the same day again UPDATES the same record (same id), now late 08:40 with no check-out", AttendanceService.record(amina, day, "late", t("08:40"), null, null) == null && row(day, amina).id() == firstId && row(day, amina).status().equals("late") && row(day, amina).checkOut() == null && row(day, amina).notes() == null
                && one("SELECT COUNT(*) FROM attendance WHERE employee_id=" + amina + " AND date='" + day + "'") == 1);
        check("recording nobody's time: present with no times is allowed (it is a statement that they were there)", AttendanceService.record(brian, day2, "present", null, null, null) == null && row(day2, brian).checkIn() == null);
        check("validation: inactive employee, no date, future day", AttendanceService.record(chege, day, "present", null, null, null) != null && AttendanceService.record(amina, null, "present", null, null, null) != null
                && AttendanceService.record(amina, today.plusDays(1), "present", null, null, null) != null && AttendanceService.record(amina, today.plusDays(1), "present", null, null, null).contains("not happened yet"));
        check("today itself can be recorded", AttendanceService.record(amina, today, "present", null, null, null) == null);
        check("a status the database does not know ('half-day') is refused, listing the valid ones", AttendanceService.record(amina, day3, "half-day", null, null, null) != null && AttendanceService.record(amina, day3, "half-day", null, null, null).contains("on-leave") && AttendanceService.record(amina, day3, null, null, null, null) != null);
        check("an absent person has no times", AttendanceService.record(amina, day3, "absent", t("08:00"), null, null) != null && AttendanceService.record(amina, day3, "absent", null, t("17:00"), null) != null);
        check("a check-out without a check-in is refused; a check-out not after the check-in is refused (earlier and equal)", AttendanceService.record(amina, day3, "present", null, t("17:00"), null) != null
                && AttendanceService.record(amina, day3, "present", t("08:00"), t("07:59"), null) != null && AttendanceService.record(amina, day3, "present", t("08:00"), t("08:00"), null) != null);
        check("a check-out one minute after the check-in is fine", AttendanceService.record(amina, day3, "present", t("08:00"), t("08:01"), null) == null);
        check("'on leave' without approved leave is refused (Brian has only PENDING leave), naming the day", AttendanceService.record(brian, day, "on-leave", null, null, null) != null && AttendanceService.record(brian, day, "on-leave", null, null, null).contains("no approved leave") && !row(day, brian).recorded());
        check("'on leave' with approved leave is accepted; with times it is refused", AttendanceService.record(dina, day, "on-leave", t("08:00"), null, null) != null && AttendanceService.record(dina, day, "on-leave", null, null, null) == null && row(day, dina).status().equals("on-leave"));
        check("'on leave' on a day approved leave does NOT cover (7 days ago is before it? no: 6 days ago is the first day, so 7 days ago is outside) is refused", AttendanceService.record(dina, today.minusDays(7), "on-leave", null, null, null) != null);
        check("someone with approved leave who comes in (called back) can be recorded present", AttendanceService.record(dina, day, "present", t("10:00"), null, "called back") == null && row(day, dina).effective().equals("present"));
        SessionManager.getInstance().logout();
        check("signed out: nothing can be recorded", AttendanceService.record(amina, day, "present", null, null, null) != null && AttendanceService.markAllPresent(day).error() != null);
        login(nobU);
        check("a person without HR access cannot record or mark all", AttendanceService.record(amina, day, "present", null, null, null) != null && AttendanceService.markAllPresent(day).error() != null);
        login(clerkU);

        // ---- check-out
        check("check-out for someone with no record: asks for the check-in first", AttendanceService.checkOut(brian, day, t("17:00")) != null && AttendanceService.checkOut(brian, day, t("17:00")).contains("check-in first"));
        check("(Brian arrives 08:00 on that day, note: front desk)", AttendanceService.record(brian, day, "present", t("08:00"), null, "front desk") == null);
        check("check-out for a day that is recorded but has NO check-in (Brian on day 2: present, no times) asks for the check-in first", AttendanceService.checkOut(brian, day2, t("17:00")) != null && AttendanceService.checkOut(brian, day2, t("17:00")).contains("check-in first") && row(day2, brian).checkOut() == null);
        check("a check-out before the check-in is refused; 17:00 is accepted and keeps the check-in and status", AttendanceService.checkOut(brian, day, t("07:00")) != null && AttendanceService.checkOut(brian, day, t("17:00")) == null
                && row(day, brian).checkIn().equals(t("08:00")) && row(day, brian).checkOut().equals(t("17:00")) && row(day, brian).status().equals("present") && "front desk".equals(row(day, brian).notes()));
        check("checking out a LATE person keeps them late (Amina, 08:40 in, late) and her check-in", AttendanceService.checkOut(amina, day, t("17:30")) == null && row(day, amina).status().equals("late") && row(day, amina).checkIn().equals(t("08:40")) && row(day, amina).checkOut().equals(t("17:30")));
        check("check-out for an absent record is refused, naming the status", AttendanceService.record(amina, day3, "absent", null, null, null) == null && AttendanceService.checkOut(amina, day3, t("17:00")).contains("absent"));
        check("check-out for an inactive/unknown employee is refused", AttendanceService.checkOut(chege, day, t("17:00")) != null && AttendanceService.checkOut(99999, day, t("17:00")) != null);

        // ---- mark all present
        AttendanceService.MarkResult m1 = AttendanceService.markAllPresent(day2);
        check("mark all on a day with only Brian recorded: Amina marked present, Dina marked on leave (approved leave), Brian already recorded", m1.error() == null && m1.marked() == 1 && m1.onLeave() == 1 && m1.alreadyRecorded() == 1);
        check("marked people have NO invented times; Dina is on-leave", row(day2, amina).status().equals("present") && row(day2, amina).checkIn() == null && row(day2, amina).checkOut() == null && row(day2, dina).status().equals("on-leave") && row(day2, brian).status().equals("present"));
        AttendanceService.MarkResult m2 = AttendanceService.markAllPresent(day2);
        check("running it again changes nothing: 0 marked, 0 on leave, 3 already recorded", m2.marked() == 0 && m2.onLeave() == 0 && m2.alreadyRecorded() == 3 && one("SELECT COUNT(*) FROM attendance WHERE date='" + day2 + "'") == 3);
        AttendanceService.MarkResult m3 = AttendanceService.markAllPresent(day3);
        check("on day 3 (Amina recorded 08:00-08:01, Dina on approved leave): Brian marked, Dina on leave, Amina left alone", m3.marked() == 1 && m3.onLeave() == 1 && m3.alreadyRecorded() == 1 && row(day3, amina).status().equals("absent") && row(day3, brian).status().equals("present"));
        check("a future day cannot be marked", AttendanceService.markAllPresent(today.plusDays(1)).error() != null && AttendanceService.markAllPresent(null).error() != null);
        Map<String, Integer> cnt2 = AttendanceService.counts(day2);
        check("counts for day 2: present 2 (Amina, Brian), on-leave 1, nothing else", cnt2.get("present") == 2 && cnt2.get("on-leave") == 1 && cnt2.get("late") == 0 && cnt2.get("absent") == 0 && cnt2.get("not-recorded") == 0);
        Map<String, Integer> cnt1 = AttendanceService.counts(day);
        check("counts for the first day: late 1 (Amina), present 2 (Brian and Dina who was called back), nothing else", cnt1.get("late") == 1 && cnt1.get("present") == 2 && cnt1.get("on-leave") == 0 && cnt1.get("absent") == 0 && cnt1.get("not-recorded") == 0);

        // ---- audit (hand-counted). recorded: Amina present, Amina late, Brian day2, Amina today, Amina day3 (08:00-08:01), Dina on-leave, Dina present, Brian present, Brian check-out, Amina absent day3 = 10
        //      mark-all: day2, day2 again, day3 = 3.   setup: 09:00 then 08:30 = 2
        check("audit: 11 recordings, 3 mark-all runs, 2 setup changes", audit("ATTENDANCE_RECORDED") == 11 && audit("ATTENDANCE_MARK_ALL") == 3 && audit("ATTENDANCE_SETUP") == 2);
        check("the setup permission is in the catalog under its broader name", SpecialPermissions.list().stream().anyMatch(d -> d.key().equals("manage_leave_setup") && d.label().contains("attendance")));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
