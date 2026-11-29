package com.kaziflow.services;

import com.kaziflow.database.DatabaseManager;

import java.sql.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * AttendanceService — who was at work on a day. JavaFX-free; the rules are enforced here, not in the screens.
 *
 * <ul>
 *   <li>A day with no record is <b>"not recorded"</b>, never "absent": absence is something a person records, not something
 *       inferred from silence. An employee with approved leave covering the day shows as on leave (from the leave records).</li>
 *   <li>"On leave" can only be recorded for a day that approved leave covers; a day in the future cannot be recorded.</li>
 *   <li>Check-in / check-out times are only ever what a person entered. "Mark all present" marks people present with NO times
 *       (it does not pretend everyone arrived now), marks people with approved leave as on leave, and leaves anyone already recorded alone.</li>
 *   <li>"Late" is not typed here: it is a check-in after the cut-off, a setting ({@code attendance_late_after}, 08:30 until changed).</li>
 *   <li>Saving a day again updates the same record (no replace-and-renumber); every recording is audited.</li>
 * </ul>
 * Not available: half days (the table's status list has no such value).
 */
public final class AttendanceService {
    private AttendanceService() {}

    public static final String SETTING_LATE_AFTER = "attendance_late_after";
    public static final LocalTime DEFAULT_LATE_AFTER = LocalTime.of(8, 30);
    public static final List<String> STATUSES = List.of("present", "late", "absent", "on-leave");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    /** One employee on one day. {@code status} is null when nothing is recorded; {@code effective} adds "on-leave" from approved leave. */
    public record Row(int id, int employeeId, String employeeName, String department, LocalDate date, String status, LocalTime checkIn, LocalTime checkOut,
                      String notes, boolean onApprovedLeave) {
        public boolean recorded() { return id > 0; }
        /** present / late / absent / on-leave, or null = not recorded. */
        public String effective() { return status != null ? status : onApprovedLeave ? "on-leave" : null; }
    }

    public record MarkResult(int marked, int onLeave, int alreadyRecorded, String error) {}

    // ── the late cut-off ─────────────────────────────────────────────────────────────────────────────────────────

    public static LocalTime lateAfter() {
        String v = setting(SETTING_LATE_AFTER);
        if (v != null) { try { return LocalTime.parse(v.trim(), HHMM); } catch (Exception ignored) { } }
        return DEFAULT_LATE_AFTER;
    }

    /** @return null when saved, else why not. */
    public static String saveLateAfter(String hhmm) {
        if (!PermissionService.getInstance().canPerform(LeaveService.MANAGE)) return "You do not have permission to change attendance setup.";
        LocalTime t = parseHHMM(hhmm);
        if (t == null) return "Enter the time as hours and minutes, for example 08:30.";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES (?,?)")) {
            ps.setString(1, SETTING_LATE_AFTER); ps.setString(2, t.format(HHMM)); ps.executeUpdate();
            AuditLog.log("ATTENDANCE_SETUP", "Late after " + t.format(HHMM), "employees", null);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The setting could not be saved."; }
    }

    /** "08:30" -> 08:30; null when it is not hours and minutes (two-digit hour, as saved). */
    public static LocalTime parseHHMM(String text) {
        try { return LocalTime.parse(text == null ? "" : text.trim(), HHMM); } catch (Exception e) { return null; }
    }

    /** What a check-in time means: present up to and including the cut-off, late after it. */
    public static String statusForCheckIn(LocalTime checkIn) { return checkIn != null && checkIn.isAfter(lateAfter()) ? "late" : "present"; }

    // ── reading a day ────────────────────────────────────────────────────────────────────────────────────────────

    /** Every active employee for the day, recorded or not, by name. */
    public static List<Row> dayReport(LocalDate date) {
        Set<Integer> onLeave = LeaveService.onLeave(date);
        List<Row> out = new ArrayList<>();
        String sql = "SELECT e.id, e.name, d.name, a.id, a.status, a.check_in, a.check_out, a.notes FROM employees e LEFT JOIN departments d ON d.id = e.department_id "
                + "LEFT JOIN attendance a ON a.employee_id = e.id AND a.date = ? WHERE e.status <> 'inactive' ORDER BY e.name COLLATE NOCASE, e.id";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, date.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int aid = rs.getObject(4) == null ? 0 : rs.getInt(4);
                    out.add(new Row(aid, rs.getInt(1), rs.getString(2), rs.getString(3), date, aid == 0 ? null : rs.getString(5), time(rs.getString(6)), time(rs.getString(7)), rs.getString(8), onLeave.contains(rs.getInt(1))));
                }
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    /** Headcount by what each person effectively is that day: present, late, absent, on-leave, and "not recorded". */
    public static Map<String, Integer> counts(LocalDate date) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String s : STATUSES) m.put(s, 0);
        m.put("not-recorded", 0);
        for (Row r : dayReport(date)) m.merge(r.effective() == null ? "not-recorded" : r.effective(), 1, Integer::sum);
        return m;
    }

    // ── recording ────────────────────────────────────────────────────────────────────────────────────────────────

    /** @return null when saved, else why not. */
    public static String record(int employeeId, LocalDate date, String status, LocalTime checkIn, LocalTime checkOut, String notes) {
        if (!PermissionService.getInstance().canWrite("employees")) return "You do not have permission to record attendance.";
        String name = activeEmployeeName(employeeId);
        if (name == null) return "That employee does not exist or is no longer active.";
        if (date == null) return "Choose the date.";
        if (date.isAfter(LocalDate.now())) return "Attendance cannot be recorded for a day that has not happened yet.";
        if (status == null || !STATUSES.contains(status)) return "The status must be one of: " + String.join(", ", STATUSES) + ".";
        boolean away = "absent".equals(status) || "on-leave".equals(status);
        if (away && (checkIn != null || checkOut != null)) return "A person recorded as " + status + " has no check-in or check-out time.";
        if ("on-leave".equals(status) && !LeaveService.onLeave(date).contains(employeeId)) return name + " has no approved leave covering " + date + ", so they cannot be recorded as on leave.";
        if (checkOut != null && checkIn == null) return "Enter the check-in time before a check-out time.";
        if (checkOut != null && !checkOut.isAfter(checkIn)) return "The check-out time must be after the check-in time.";
        String sql = "INSERT INTO attendance (employee_id, date, status, check_in, check_out, notes) VALUES (?,?,?,?,?,?) "
                + "ON CONFLICT(employee_id, date) DO UPDATE SET status = excluded.status, check_in = excluded.check_in, check_out = excluded.check_out, notes = excluded.notes";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, employeeId); ps.setString(2, date.toString()); ps.setString(3, status);
            ps.setString(4, checkIn == null ? null : checkIn.format(HHMM)); ps.setString(5, checkOut == null ? null : checkOut.format(HHMM));
            ps.setString(6, notes == null || notes.isBlank() ? null : notes.trim());
            ps.executeUpdate();
            AuditLog.log("ATTENDANCE_RECORDED", name + " " + date + ": " + status + (checkIn == null ? "" : " in " + checkIn.format(HHMM)) + (checkOut == null ? "" : " out " + checkOut.format(HHMM)), "employees", employeeId);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The attendance could not be saved."; }
    }

    /** Sets the check-out time of a day that already has a check-in. */
    public static String checkOut(int employeeId, LocalDate date, LocalTime time) {
        for (Row r : dayReport(date)) {
            if (r.employeeId() != employeeId) continue;
            if ("absent".equals(r.status()) || "on-leave".equals(r.status())) return r.employeeName() + " is recorded as " + r.status() + ".";
            if (!r.recorded() || r.checkIn() == null) return "Record " + r.employeeName() + "'s check-in first.";
            return record(employeeId, date, r.status(), r.checkIn(), time, r.notes());
        }
        return "That employee does not exist or is no longer active.";
    }

    /**
     * Marks everyone not yet recorded for the day: approved leave -> on leave, everyone else -> present with no times. Anyone already
     * recorded is left as they are.
     */
    public static MarkResult markAllPresent(LocalDate date) {
        if (!PermissionService.getInstance().canWrite("employees")) return new MarkResult(0, 0, 0, "You do not have permission to record attendance.");
        if (date == null) return new MarkResult(0, 0, 0, "Choose the date.");
        if (date.isAfter(LocalDate.now())) return new MarkResult(0, 0, 0, "Attendance cannot be recorded for a day that has not happened yet.");
        int marked = 0, onLeave = 0, already = 0;
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            c.createStatement().execute("BEGIN IMMEDIATE");
            try {
                for (Row r : dayReport(date)) {
                    if (r.recorded()) { already++; continue; }
                    String st = r.onApprovedLeave() ? "on-leave" : "present";
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO attendance (employee_id, date, status) VALUES (?,?,?)")) {
                        ps.setInt(1, r.employeeId()); ps.setString(2, date.toString()); ps.setString(3, st); ps.executeUpdate();
                    }
                    if (r.onApprovedLeave()) onLeave++; else marked++;
                }
                c.createStatement().execute("COMMIT");
            } catch (SQLException e) { try { c.createStatement().execute("ROLLBACK"); } catch (SQLException ignored) { } throw e; }
            AuditLog.log("ATTENDANCE_MARK_ALL", date + ": " + marked + " marked present, " + onLeave + " on approved leave, " + already + " already recorded", "employees", null);
            return new MarkResult(marked, onLeave, already, null);
        } catch (SQLException e) { e.printStackTrace(); return new MarkResult(0, 0, 0, "The attendance could not be saved, so nothing was changed."); }
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────────────────────

    private static LocalTime time(String s) { try { return s == null ? null : LocalTime.parse(s.length() > 5 ? s.substring(0, 5) : s); } catch (Exception e) { return null; } }

    private static String activeEmployeeName(int id) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT name FROM employees WHERE id = ? AND status <> 'inactive'")) {
            ps.setInt(1, id); try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { return null; }
    }

    private static String setting(String key) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
            ps.setString(1, key); try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { return null; }
    }
}
