package com.kaziflow.services;

import com.kaziflow.database.DatabaseManager;
import com.kaziflow.models.User;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * LeaveService — leave as DATA with the rules in one place. JavaFX-free; every rule is enforced here, not in a screen.
 *
 * <ul>
 *   <li><b>Leave types</b> are rows (name, days per year or none, paid, counts calendar days or working days). Nothing about a
 *       type is typed in code. A type with no days-per-year has no limit (unpaid leave, say).</li>
 *   <li><b>Days</b> of a request are counted from its dates by one function: working days (the days of the week the business
 *       works, a setting, minus public holidays, a table) unless the type counts calendar days (maternity, say).</li>
 *   <li><b>Balances</b> are not stored: entitlement minus the approved and the still-waiting days that fall in the calendar year,
 *       recomputed from the requests (a request across New Year counts in each year it touches). Waiting requests count against the
 *       balance so the same days cannot be asked for twice.</li>
 *   <li>A request cannot overlap the same person's other waiting/approved leave, cannot have zero countable days, and cannot go
 *       over the balance. A decision needs the approve-leave permission, a refusal needs a reason, nobody decides their own
 *       leave (unless the setting says so), the balance is checked again at approval, and a request is decided once.</li>
 *   <li>Everything is audited.</li>
 * </ul>
 * Not covered: carrying unused days into next year, pro-rata entitlement for new staff, half days, a public holiday that falls on
 * a Sunday moving to the Monday (add the Monday as its own holiday), withdrawing a request.
 */
public final class LeaveService {
    private LeaveService() {}

    public static final String APPROVE = "approve_leave", MANAGE = "manage_leave_setup";
    public static final String SETTING_WORK_DAYS = "work_days", SETTING_SELF = "leave_allow_self_approval", SETTING_SEEDED = "leave_types_seeded";
    /** Days of the week the business works when nothing is set (ISO numbers, Monday = 1). */
    public static final String DEFAULT_WORK_DAYS = "1,2,3,4,5";
    /** The names the two leave screens used to type in code; seeded ONCE as editable rows, with no entitlements. */
    private static final List<String> STARTER_NAMES = List.of("Annual", "Sick", "Maternity", "Paternity", "Casual", "Unpaid");
    public static final int MAX_SPAN_DAYS = 366;

    public record LeaveType(int id, String name, Double daysPerYear, boolean calendarDays, boolean paid, boolean active) {}
    public record Holiday(int id, LocalDate date, String name, boolean yearly) {}
    public enum Status { PENDING, APPROVED, REJECTED;
        String db() { return name().toLowerCase(Locale.ROOT); }
        static Status of(String s) { return valueOf(s.toUpperCase(Locale.ROOT)); } }
    public record Leave(int id, int employeeId, String employeeName, int typeId, String typeName, LocalDate start, LocalDate end, int days, String reason,
                        Status status, Integer approvedBy, String approvedByName, String reviewerNote, String reviewedAtUtc, String createdAtUtc) {}
    public record Balance(int employeeId, String employeeName, int typeId, String typeName, Double entitled, int approved, int pending, Double remaining) {}
    public record Result(Integer id, String error) { public boolean ok() { return id != null; } static Result fail(String w) { return new Result(null, w); } }
    /** What a request would be, without saving it: the dialog shows this as the person types. */
    public record Preview(int days, Double remainingAfter, String problem) {}

    // ── tables ───────────────────────────────────────────────────────────────────────────────────────────────────

    public static void ensureTables() {
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS leave_types (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL COLLATE NOCASE UNIQUE, "
                    + "days_per_year REAL CHECK(days_per_year IS NULL OR (days_per_year >= 0 AND days_per_year <= 366)), calendar_days INTEGER NOT NULL DEFAULT 0, "
                    + "paid INTEGER NOT NULL DEFAULT 1, active INTEGER NOT NULL DEFAULT 1, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE IF NOT EXISTS public_holidays (id INTEGER PRIMARY KEY AUTOINCREMENT, holiday_date DATE NOT NULL, name TEXT NOT NULL, "
                    + "yearly INTEGER NOT NULL DEFAULT 0, UNIQUE(holiday_date, name))");
            Set<String> have = new HashSet<>();
            try (ResultSet rs = st.executeQuery("PRAGMA table_info(leave_requests)")) { while (rs.next()) have.add(rs.getString("name")); }
            if (!have.contains("leave_type_id")) st.execute("ALTER TABLE leave_requests ADD COLUMN leave_type_id INTEGER REFERENCES leave_types(id)");
            if (!have.contains("reviewer_note")) st.execute("ALTER TABLE leave_requests ADD COLUMN reviewer_note TEXT");
            if (!have.contains("reviewed_at")) st.execute("ALTER TABLE leave_requests ADD COLUMN reviewed_at TIMESTAMP");
            // every free-text type already used becomes a row, so no existing request loses its type
            st.execute("INSERT OR IGNORE INTO leave_types (name) SELECT DISTINCT TRIM(leave_type) FROM leave_requests WHERE leave_type IS NOT NULL AND TRIM(leave_type) <> ''");
            st.execute("UPDATE leave_requests SET leave_type_id = (SELECT id FROM leave_types WHERE name = TRIM(leave_requests.leave_type)) WHERE leave_type_id IS NULL");
            boolean seeded;
            try (ResultSet rs = st.executeQuery("SELECT 1 FROM settings WHERE key = '" + SETTING_SEEDED + "'")) { seeded = rs.next(); }
            if (!seeded) {
                for (String n : STARTER_NAMES) st.execute("INSERT OR IGNORE INTO leave_types (name) VALUES ('" + n + "')");
                st.execute("INSERT OR REPLACE INTO settings (key, value) VALUES ('" + SETTING_SEEDED + "', '1')");
            }
        } catch (SQLException e) { e.printStackTrace(); }
        try {
            SpecialPermissions.register(APPROVE, "Approve leave", "Approve or refuse leave requests.");
            SpecialPermissions.register(MANAGE, "Manage leave and attendance setup", "Edit leave types, entitlements, public holidays, working days and the late cut-off.");
        } catch (SQLException e) { /* registered on the next start */ }
    }

    // ── setup: leave types ───────────────────────────────────────────────────────────────────────────────────────

    public static List<LeaveType> types(boolean activeOnly) {
        List<LeaveType> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, name, days_per_year, calendar_days, paid, active FROM leave_types" + (activeOnly ? " WHERE active = 1" : "") + " ORDER BY name COLLATE NOCASE")) {
            while (rs.next()) out.add(new LeaveType(rs.getInt(1), rs.getString(2), rs.getObject(3) == null ? null : rs.getDouble(3), rs.getInt(4) == 1, rs.getInt(5) == 1, rs.getInt(6) == 1));
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    public static LeaveType type(int id) { for (LeaveType t : types(false)) if (t.id() == id) return t; return null; }

    /** @return null when saved, else why not. */
    public static String saveType(Integer id, String name, Double daysPerYear, boolean calendarDays, boolean paid, boolean active) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage leave setup.";
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || n.length() > 60) return "Give the leave type a name (up to 60 characters).";
        if (daysPerYear != null && (!(daysPerYear >= 0) || daysPerYear > 366 || Double.isNaN(daysPerYear))) return "Days per year must be from 0 to 366, or empty for no limit.";
        for (LeaveType t : types(false)) if (t.name().equalsIgnoreCase(n) && (id == null || t.id() != id)) return "A leave type called \"" + t.name() + "\" already exists.";
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            if (id == null) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO leave_types (name, days_per_year, calendar_days, paid, active) VALUES (?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    bind(ps, n, daysPerYear, calendarDays, paid, active); ps.executeUpdate();
                    int nid = -1; try (ResultSet k = ps.getGeneratedKeys()) { if (k.next()) nid = k.getInt(1); }
                    AuditLog.log("LEAVE_TYPE_ADDED", describe(n, daysPerYear, calendarDays, paid, active), "employees", nid);
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement("UPDATE leave_types SET name=?, days_per_year=?, calendar_days=?, paid=?, active=? WHERE id=?")) {
                    bind(ps, n, daysPerYear, calendarDays, paid, active); ps.setInt(6, id);
                    if (ps.executeUpdate() == 0) return "That leave type no longer exists.";
                    AuditLog.log("LEAVE_TYPE_CHANGED", describe(n, daysPerYear, calendarDays, paid, active), "employees", id);
                }
            }
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The leave type could not be saved."; }
    }

    private static void bind(PreparedStatement ps, String n, Double d, boolean cal, boolean paid, boolean active) throws SQLException {
        ps.setString(1, n); if (d == null) ps.setNull(2, Types.REAL); else ps.setDouble(2, d);
        ps.setInt(3, cal ? 1 : 0); ps.setInt(4, paid ? 1 : 0); ps.setInt(5, active ? 1 : 0);
    }

    private static String describe(String n, Double d, boolean cal, boolean paid, boolean active) {
        return n + ": " + (d == null ? "no limit" : trim(d) + " days a year") + (cal ? ", calendar days" : ", working days") + (paid ? ", paid" : ", unpaid") + (active ? "" : ", switched off");
    }

    /** A type nobody used is deleted; a type with requests behind it is switched off instead. */
    public static String deleteType(int id) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage leave setup.";
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM leave_requests WHERE leave_type_id = ?")) {
                ps.setInt(1, id);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next() && rs.getInt(1) > 0) return "Leave has been requested under this type, so it cannot be deleted. Switch it off instead."; }
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM leave_types WHERE id = ?")) { ps.setInt(1, id); if (ps.executeUpdate() == 0) return "That leave type no longer exists."; }
            AuditLog.log("LEAVE_TYPE_DELETED", "Leave type " + id, "employees", id);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The leave type could not be deleted."; }
    }

    // ── setup: holidays, work days, self-approval ────────────────────────────────────────────────────────────────

    public static List<Holiday> holidays() {
        List<Holiday> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, holiday_date, name, yearly FROM public_holidays ORDER BY holiday_date, name")) {
            while (rs.next()) { try { out.add(new Holiday(rs.getInt(1), LocalDate.parse(rs.getString(2).substring(0, 10)), rs.getString(3), rs.getInt(4) == 1)); } catch (Exception ignored) { } }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    public static String addHoliday(LocalDate date, String name, boolean yearly) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage leave setup.";
        String n = name == null ? "" : name.trim();
        if (date == null) return "Choose the date.";
        if (n.isEmpty() || n.length() > 80) return "Give the holiday a name (up to 80 characters).";
        for (Holiday h : holidays()) if (h.date().equals(date) && h.name().equalsIgnoreCase(n)) return "That holiday is already listed.";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("INSERT INTO public_holidays (holiday_date, name, yearly) VALUES (?,?,?)")) {
            ps.setString(1, date.toString()); ps.setString(2, n); ps.setInt(3, yearly ? 1 : 0); ps.executeUpdate();
            AuditLog.log("HOLIDAY_ADDED", n + " " + date + (yearly ? " (every year)" : ""), "employees", null);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The holiday could not be saved."; }
    }

    public static String deleteHoliday(int id) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage leave setup.";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("DELETE FROM public_holidays WHERE id = ?")) {
            ps.setInt(1, id); if (ps.executeUpdate() == 0) return "That holiday no longer exists.";
            AuditLog.log("HOLIDAY_DELETED", "Holiday " + id, "employees", id);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The holiday could not be deleted."; }
    }

    /** The days of the week the business works (a setting; Monday to Friday when nothing is set). */
    public static Set<DayOfWeek> workDays() {
        String v = setting(SETTING_WORK_DAYS);
        Set<DayOfWeek> out = parseWorkDays(v == null || v.isBlank() ? DEFAULT_WORK_DAYS : v);
        return out.isEmpty() ? parseWorkDays(DEFAULT_WORK_DAYS) : out;
    }

    static Set<DayOfWeek> parseWorkDays(String csv) {
        Set<DayOfWeek> out = new TreeSet<>();
        for (String p : csv.split("[,\\s]+")) { try { int n = Integer.parseInt(p.trim()); if (n >= 1 && n <= 7) out.add(DayOfWeek.of(n)); } catch (NumberFormatException ignored) { } }
        return out;
    }

    public static String saveWorkDays(Set<DayOfWeek> days) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage leave setup.";
        if (days == null || days.isEmpty()) return "Choose at least one working day.";
        StringBuilder sb = new StringBuilder(); for (DayOfWeek d : new TreeSet<>(days)) { if (sb.length() > 0) sb.append(','); sb.append(d.getValue()); }
        put(SETTING_WORK_DAYS, sb.toString());
        AuditLog.log("WORK_DAYS_CHANGED", "Working days: " + sb, "employees", null);
        return null;
    }

    public static boolean selfApprovalAllowed() { return "1".equals(setting(SETTING_SELF)); }

    public static String saveSelfApproval(boolean allowed) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage leave setup.";
        put(SETTING_SELF, allowed ? "1" : "0");
        AuditLog.log("LEAVE_SELF_APPROVAL", allowed ? "People may approve their own leave" : "People may not approve their own leave", "employees", null);
        return null;
    }

    // ── counting days ────────────────────────────────────────────────────────────────────────────────────────────

    /** Days of [start, end] that count for this type: every day for a calendar-days type, else working days that are not public holidays. */
    public static int countDays(LocalDate start, LocalDate end, LeaveType type, Set<DayOfWeek> workDays, Collection<Holiday> holidays) {
        if (start == null || end == null) return 0;   // (end before start: the loop below simply does not run)
        int n = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            if (type.calendarDays()) { n++; continue; }
            if (workDays.contains(d.getDayOfWeek()) && !isHoliday(d, holidays)) n++;
        }
        return n;
    }

    static boolean isHoliday(LocalDate d, Collection<Holiday> holidays) {
        for (Holiday h : holidays) {
            if (h.date().equals(d)) return true;
            if (h.yearly() && h.date().getMonth() == d.getMonth() && h.date().getDayOfMonth() == d.getDayOfMonth()) return true;
        }
        return false;
    }

    /** The countable days of a request that fall in one calendar year. */
    static int daysInYear(LocalDate start, LocalDate end, int year, LeaveType type, Set<DayOfWeek> wd, Collection<Holiday> hol) {
        LocalDate a = start.isBefore(LocalDate.of(year, 1, 1)) ? LocalDate.of(year, 1, 1) : start;
        LocalDate b = end.isAfter(LocalDate.of(year, 12, 31)) ? LocalDate.of(year, 12, 31) : end;
        return countDays(a, b, type, wd, hol);
    }

    public static int daysFor(LeaveType type, LocalDate start, LocalDate end) { return countDays(start, end, type, workDays(), holidays()); }

    // ── requests ─────────────────────────────────────────────────────────────────────────────────────────────────

    /** What this request would come to and whether it would be refused, without saving anything. */
    public static Preview preview(int employeeId, int typeId, LocalDate start, LocalDate end) {
        LeaveType t = type(typeId);
        if (t == null) return new Preview(0, null, "Choose a leave type.");
        if (start == null || end == null) return new Preview(0, null, "Choose the first and last day.");
        if (end.isBefore(start)) return new Preview(0, null, "The last day is before the first day.");
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_SPAN_DAYS) return new Preview(0, null, "A leave request cannot be longer than a year.");
        Set<DayOfWeek> wd = workDays(); List<Holiday> hol = holidays();
        int days = countDays(start, end, t, wd, hol);
        if (days == 0) return new Preview(0, null, "Those dates have no " + (t.calendarDays() ? "days" : "working days") + " to count (weekends and public holidays are not counted for this type).");
        String overlap = overlapProblem(employeeId, start, end, null, false);
        if (overlap != null) return new Preview(days, null, overlap);
        Double after = null;
        if (t.daysPerYear() != null) {
            Double worst = null;
            for (int y = start.getYear(); y <= end.getYear(); y++) {
                int need = daysInYear(start, end, y, t, wd, hol);
                if (need == 0) continue;
                Balance b = balance(employeeId, typeId, y);
                double left = b.remaining() == null ? Double.MAX_VALUE : b.remaining();
                if (need > left) return new Preview(days, left - need, "Only " + trim(Math.max(0, left)) + " of " + trim(t.daysPerYear()) + " days of " + t.name() + " are left for " + y + " (this request needs " + need + ").");
                double rem = left - need;
                if (worst == null || rem < worst) worst = rem;
            }
            after = worst;
        }
        return new Preview(days, after, null);
    }

    public static Result apply(int employeeId, int typeId, LocalDate start, LocalDate end, String reason) {
        if (!PermissionService.getInstance().canWrite("employees")) return Result.fail("You do not have permission to record leave.");
        String emp = employeeName(employeeId, true);
        if (emp == null) return Result.fail("That employee does not exist or is no longer active.");
        LeaveType t = type(typeId);
        if (t == null) return Result.fail("Choose a leave type.");
        if (!t.active()) return Result.fail("The leave type \"" + t.name() + "\" is switched off.");
        Preview p = preview(employeeId, typeId, start, end);
        if (p.problem() != null) return Result.fail(p.problem());
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO leave_requests (employee_id, leave_type, leave_type_id, start_date, end_date, days_count, reason, status) VALUES (?,?,?,?,?,?,?, 'pending')", Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, employeeId); ps.setString(2, t.name()); ps.setInt(3, typeId); ps.setString(4, start.toString()); ps.setString(5, end.toString());
            ps.setInt(6, p.days()); ps.setString(7, reason == null || reason.isBlank() ? null : reason.trim());
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) {
                int id = k.next() ? k.getInt(1) : -1;
                AuditLog.log("LEAVE_REQUESTED", emp + ": " + t.name() + " " + start + " to " + end + " (" + p.days() + " days)", "employees", id);
                return new Result(id, null);
            }
        } catch (SQLException e) { e.printStackTrace(); return Result.fail("The request could not be saved."); }
    }

    /** @return null when recorded, else why not. */
    public static String decide(int id, boolean approve, String note) {
        Leave l = byId(id);
        if (l == null) return "That request no longer exists.";
        if (l.status() != Status.PENDING) return "That request was already " + l.status().db() + ".";
        User me = currentUser();
        if (me == null) return "Sign in first.";
        if (!PermissionService.getInstance().canPerform(APPROVE)) return "You do not have permission to decide leave requests.";
        if (!selfApprovalAllowed() && ownEmployee(me.getId(), l.employeeId())) return "You cannot decide your own leave; someone else must.";
        String why = note == null ? "" : note.trim();
        if (!approve && why.length() < 3) return "Say why it is refused (a few words).";
        if (approve) {
            String overlap = overlapProblem(l.employeeId(), l.start(), l.end(), l.id(), true);
            if (overlap != null) return overlap;
            LeaveType t = type(l.typeId());
            if (t != null && t.daysPerYear() != null) {
                Set<DayOfWeek> wd = workDays(); List<Holiday> hol = holidays();
                for (int y = l.start().getYear(); y <= l.end().getYear(); y++) {
                    int need = daysInYear(l.start(), l.end(), y, t, wd, hol);
                    if (need == 0) continue;
                    int already = usedDays(l.employeeId(), l.typeId(), y, EnumSet.of(Status.APPROVED), wd, hol, t);
                    if (already + need > t.daysPerYear()) return "Approving would take " + l.employeeName() + " over the " + trim(t.daysPerYear()) + " days of " + t.name() + " for " + y + " (" + already + " already approved, this needs " + need + ").";
                }
            }
        }
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(
                "UPDATE leave_requests SET status = ?, approved_by = ?, reviewer_note = ?, reviewed_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'pending'")) {
            ps.setString(1, approve ? "approved" : "rejected"); ps.setInt(2, me.getId()); ps.setString(3, why.isEmpty() ? null : why); ps.setInt(4, id);
            if (ps.executeUpdate() == 0) return "Someone else decided this request first.";
            AuditLog.log(approve ? "LEAVE_APPROVED" : "LEAVE_REFUSED", l.employeeName() + ": " + l.typeName() + " " + l.start() + " to " + l.end() + (why.isEmpty() ? "" : " — " + why), "employees", id);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The decision could not be saved."; }
    }

    // ── reading ──────────────────────────────────────────────────────────────────────────────────────────────────

    private static final String SELECT = "SELECT lr.id, lr.employee_id, e.name, COALESCE(lr.leave_type_id, (SELECT id FROM leave_types WHERE name = TRIM(lr.leave_type)), 0), COALESCE(t.name, lr.leave_type), lr.start_date, lr.end_date, lr.days_count, lr.reason, "
            + "lr.status, lr.approved_by, u.name, lr.reviewer_note, lr.reviewed_at, lr.created_at FROM leave_requests lr JOIN employees e ON e.id = lr.employee_id "
            + "LEFT JOIN leave_types t ON t.id = lr.leave_type_id LEFT JOIN users u ON u.id = lr.approved_by ";

    /** Requests, newest first; any filter may be null. */
    public static List<Leave> list(Status status, Integer employeeId, Integer typeId) {
        StringBuilder w = new StringBuilder(" WHERE 1=1");
        if (status != null) w.append(" AND lr.status = '").append(status.db()).append("'");
        if (employeeId != null) w.append(" AND lr.employee_id = ").append((int) employeeId);
        if (typeId != null) w.append(" AND COALESCE(lr.leave_type_id, (SELECT id FROM leave_types WHERE name = TRIM(lr.leave_type))) = ").append((int) typeId);   // a row without a type id is matched by its type name
        return query(w + " ORDER BY lr.created_at DESC, lr.id DESC");
    }

    public static Leave byId(int id) { List<Leave> l = query(" WHERE lr.id = " + id); return l.isEmpty() ? null : l.get(0); }

    private static List<Leave> query(String tail) {
        List<Leave> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(SELECT + tail)) {
            while (rs.next()) {
                try {
                    out.add(new Leave(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getInt(4), rs.getString(5), LocalDate.parse(rs.getString(6).substring(0, 10)), LocalDate.parse(rs.getString(7).substring(0, 10)),
                            rs.getInt(8), rs.getString(9), Status.of(rs.getString(10)), rs.getObject(11) == null ? null : rs.getInt(11), rs.getString(12), rs.getString(13), rs.getString(14), rs.getString(15)));
                } catch (Exception skip) { /* a row with an unreadable date is not shown rather than crashing the list */ }
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    // ── balances ─────────────────────────────────────────────────────────────────────────────────────────────────

    public static Balance balance(int employeeId, int typeId, int year) {
        LeaveType t = type(typeId);
        String name = employeeName(employeeId, false);
        if (t == null) return new Balance(employeeId, name, typeId, null, null, 0, 0, null);
        Set<DayOfWeek> wd = workDays(); List<Holiday> hol = holidays();
        int approved = usedDays(employeeId, typeId, year, EnumSet.of(Status.APPROVED), wd, hol, t);
        int pending = usedDays(employeeId, typeId, year, EnumSet.of(Status.PENDING), wd, hol, t);
        Double entitled = t.daysPerYear();
        return new Balance(employeeId, name, typeId, t.name(), entitled, approved, pending, entitled == null ? null : entitled - approved - pending);
    }

    /** Everyone active × every active type that has a limit, for one calendar year. */
    public static List<Balance> balances(int year) {
        List<Balance> out = new ArrayList<>();
        List<LeaveType> limited = types(true).stream().filter(t -> t.daysPerYear() != null).toList();
        for (Map.Entry<Integer, String> e : activeEmployees().entrySet()) for (LeaveType t : limited) out.add(balance(e.getKey(), t.id(), year));
        return out;
    }

    private static int usedDays(int employeeId, int typeId, int year, Set<Status> statuses, Set<DayOfWeek> wd, Collection<Holiday> hol, LeaveType t) {
        int sum = 0;
        for (Leave l : list(null, employeeId, typeId)) {
            if (!statuses.contains(l.status())) continue;
            sum += daysInYear(l.start(), l.end(), year, t, wd, hol);
        }
        return sum;
    }

    /** Countable days of all APPROVED leave that fall in one calendar year (every type, every employee). */
    public static int approvedDays(int year) {
        Set<DayOfWeek> wd = workDays(); List<Holiday> hol = holidays();
        Map<Integer, LeaveType> types = new HashMap<>();
        for (LeaveType t : types(false)) types.put(t.id(), t);
        int sum = 0;
        for (Leave l : list(Status.APPROVED, null, null)) { LeaveType t = types.get(l.typeId()); if (t != null) sum += daysInYear(l.start(), l.end(), year, t, wd, hol); }
        return sum;
    }

    /** Employee ids with approved leave covering this date. */
    public static Set<Integer> onLeave(LocalDate date) {
        Set<Integer> out = new HashSet<>();
        for (Leave l : list(Status.APPROVED, null, null)) if (!date.isBefore(l.start()) && !date.isAfter(l.end())) out.add(l.employeeId());
        return out;
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────────────────────

    private static String overlapProblem(int employeeId, LocalDate start, LocalDate end, Integer exceptId, boolean approvedOnly) {
        List<Leave> theirs = new ArrayList<>(list(null, employeeId, null));
        theirs.sort(Comparator.comparing(Leave::start).thenComparingInt(Leave::id));   // name the EARLIEST conflict, so the message is the same every time
        for (Leave l : theirs) {
            if (exceptId != null && l.id() == exceptId) continue;
            if (l.status() == Status.REJECTED || (approvedOnly && l.status() != Status.APPROVED)) continue;
            if (!end.isBefore(l.start()) && !start.isAfter(l.end()))
                return "This overlaps " + l.employeeName() + "'s " + l.typeName() + " leave from " + l.start() + " to " + l.end() + " (" + l.status().db() + ").";
        }
        return null;
    }

    /** Names (by name) of the active employees among these ids. */
    public static List<String> activeNames(Collection<Integer> ids) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Integer, String> e : activeEmployees().entrySet()) if (ids.contains(e.getKey())) out.add(e.getValue());
        return out;
    }

    private static boolean ownEmployee(int userId, int employeeId) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT 1 FROM employees WHERE id = ? AND user_id = ?")) {
            ps.setInt(1, employeeId); ps.setInt(2, userId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        } catch (SQLException e) { return false; }
    }

    private static String employeeName(int id, boolean mustBeActive) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT name, status FROM employees WHERE id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) { if (!rs.next()) return null; if (mustBeActive && "inactive".equals(rs.getString(2))) return null; return rs.getString(1); }
        } catch (SQLException e) { return null; }
    }

    /** Active employees (id -> name), by name. A person marked on-leave is still an employee. */
    static Map<Integer, String> activeEmployees() {
        Map<Integer, String> out = new LinkedHashMap<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name FROM employees WHERE status <> 'inactive' ORDER BY name COLLATE NOCASE")) {
            while (rs.next()) out.put(rs.getInt(1), rs.getString(2));
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    private static User currentUser() { try { return SessionManager.getInstance().getCurrentUser(); } catch (Exception e) { return null; } }

    private static String setting(String key) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
            ps.setString(1, key); try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { return null; }
    }

    private static void put(String key, String value) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES (?,?)")) {
            ps.setString(1, key); ps.setString(2, value); ps.executeUpdate();
        } catch (SQLException e) { e.printStackTrace(); }
    }

    /** 16 / 16.5 — whole numbers without a decimal point. */
    public static String trim(double d) { return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d); }
}
