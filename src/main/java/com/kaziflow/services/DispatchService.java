package com.kaziflow.services;

import com.kaziflow.database.DatabaseManager;
import com.kaziflow.models.User;
import com.kaziflow.utils.SessionManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;

/**
 * DispatchService — hand a job to a worker, let the worker accept it and finish it with proof, without the two meeting.
 * (A delivery handed to a loader; a patient visit handed to a nurse; a repair handed to a technician.) JavaFX-free; every rule
 * is enforced here, so the desk screens and the phone gateway cannot differ.
 *
 * <h3>Lifecycle</h3>
 * {@code assigned -> accepted -> in_progress -> completed}, with {@code declined} (the worker says no, with a reason; the desk
 * reassigns) and {@code cancelled} (the desk withdraws it, with a reason). Completed and cancelled tasks are final. A task type
 * (data: "Delivery", "Loading", "Ward round"...) says whether completing it needs a signature; a signature needs the name of the
 * person who signed.
 *
 * <h3>Who may do what</h3>
 * The desk needs the {@code assign_tasks} permission (create, reassign, cancel). A worker acts only through a paired phone: they
 * see and change only THEIR OWN tasks. Pairing and revoking phones needs {@code manage_dispatch_setup}.
 *
 * <h3>Phones and tokens</h3>
 * A phone is paired with a one-time 6-digit code (valid 10 minutes, used once) shown on the desk screen; pairing returns a long
 * random token ONCE. Only the SHA-256 of the token is stored, so a copy of the database does not let anyone act as a worker. A
 * revoked phone or an inactive employee is refused. After 5 wrong codes in 10 minutes pairing is paused (so the code cannot be
 * guessed). Phones can be offline: every worker action carries a request id and replaying it (a lost reply, a retry) returns the
 * SAME answer and changes nothing twice.
 *
 * <p>Every change is audited and written to the task's own history ({@link #events}).
 */
public final class DispatchService {
    private DispatchService() {}

    public static final String ASSIGN = "assign_tasks", MANAGE = "manage_dispatch_setup";
    public static final int PAIR_CODE_MINUTES = 10, PAIR_MAX_FAILURES = 5, MAX_SIGNATURE_BYTES = 300 * 1024, MAX_TITLE = 120, SYNC_DAYS = 30;
    public static final List<String> PRIORITIES = List.of("normal", "urgent");
    private static final SecureRandom RANDOM = new SecureRandom();

    public enum Status { ASSIGNED, ACCEPTED, IN_PROGRESS, COMPLETED, DECLINED, CANCELLED;
        public String db() { return name().toLowerCase(Locale.ROOT); }
        public static Status of(String s) { return valueOf(s.toUpperCase(Locale.ROOT)); } }

    public record TaskType(int id, String name, boolean requiresSignature, boolean active) {}
    public record Task(int id, String number, int typeId, String typeName, boolean requiresSignature, String title, String details, String customerName, String customerPhone,
                       String address, String refType, Long refId, int assignedTo, String assignedToName, Integer assignedBy, Status status, String priority, String dueAtUtc,
                       String createdAtUtc, String updatedAtUtc, String acceptedAtUtc, String startedAtUtc, String completedAtUtc, String reason, String completionNote,
                       String recipientName, boolean hasSignature, int version) {}
    public record Event(String atUtc, String actor, String action, String note) {}
    public record Device(int id, int employeeId, String employeeName, String deviceName, String pairedAtUtc, String lastSeenAtUtc, String revokedAtUtc) {
        public boolean active() { return revokedAtUtc == null; } }
    public record Result(Integer id, String error) { public boolean ok() { return id != null; } static Result fail(String w) { return new Result(null, w); } }
    /** The answer to a worker's action; {@code replayed} = this request id had been handled before and nothing was done again. */
    public record Outcome(boolean ok, String code, String message, Task task, boolean replayed) {}
    public record Pairing(String token, int employeeId, String error) { public boolean ok() { return token != null; } }
    public record Auth(int deviceId, int employeeId, String error) { public boolean ok() { return error == null; } }

    // ── tables ───────────────────────────────────────────────────────────────────────────────────────────────────

    public static void ensureTables() {
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS dispatch_task_types (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL COLLATE NOCASE UNIQUE, "
                    + "requires_signature INTEGER NOT NULL DEFAULT 1, active INTEGER NOT NULL DEFAULT 1)");
            st.execute("CREATE TABLE IF NOT EXISTS dispatch_tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, task_number TEXT NOT NULL UNIQUE, type_id INTEGER NOT NULL REFERENCES dispatch_task_types(id), "
                    + "title TEXT NOT NULL, details TEXT, customer_name TEXT, customer_phone TEXT, address TEXT, ref_type TEXT, ref_id INTEGER, "
                    + "assigned_to INTEGER NOT NULL REFERENCES employees(id), assigned_by INTEGER, "
                    + "status TEXT NOT NULL DEFAULT 'assigned' CHECK(status IN ('assigned','accepted','in_progress','completed','declined','cancelled')), "
                    + "priority TEXT NOT NULL DEFAULT 'normal' CHECK(priority IN ('normal','urgent')), due_at TIMESTAMP, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, accepted_at TIMESTAMP, started_at TIMESTAMP, completed_at TIMESTAMP, "
                    + "reason TEXT, completion_note TEXT, recipient_name TEXT, signature_png TEXT, completed_lat REAL, completed_lon REAL, version INTEGER NOT NULL DEFAULT 1)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_dispatch_worker ON dispatch_tasks(assigned_to, updated_at)");
            st.execute("CREATE TABLE IF NOT EXISTS dispatch_events (id INTEGER PRIMARY KEY AUTOINCREMENT, task_id INTEGER NOT NULL REFERENCES dispatch_tasks(id), at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, actor TEXT NOT NULL, action TEXT NOT NULL, note TEXT)");
            st.execute("CREATE TABLE IF NOT EXISTS mobile_devices (id INTEGER PRIMARY KEY AUTOINCREMENT, employee_id INTEGER NOT NULL REFERENCES employees(id), device_name TEXT NOT NULL, "
                    + "token_hash TEXT NOT NULL UNIQUE, paired_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, last_seen_at TIMESTAMP, revoked_at TIMESTAMP)");
            st.execute("CREATE TABLE IF NOT EXISTS mobile_pairing_codes (id INTEGER PRIMARY KEY AUTOINCREMENT, code_hash TEXT NOT NULL, employee_id INTEGER NOT NULL REFERENCES employees(id), "
                    + "created_by INTEGER, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, expires_at TIMESTAMP NOT NULL, used_at TIMESTAMP)");
            st.execute("CREATE TABLE IF NOT EXISTS mobile_pair_failures (id INTEGER PRIMARY KEY AUTOINCREMENT, at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE IF NOT EXISTS dispatch_requests (request_id TEXT NOT NULL, device_id INTEGER NOT NULL, task_id INTEGER, action TEXT NOT NULL, ok INTEGER NOT NULL, code TEXT NOT NULL, message TEXT, "
                    + "at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (device_id, request_id))");
        } catch (SQLException e) { e.printStackTrace(); }
        try {
            SpecialPermissions.register(ASSIGN, "Assign tasks to workers", "Hand a job (delivery, visit, repair...) to a worker, reassign it or cancel it.");
            SpecialPermissions.register(MANAGE, "Manage task types and worker phones", "Edit task types; pair and revoke worker phones.");
        } catch (SQLException e) { /* registered on the next start */ }
    }

    // ── task types (data) ────────────────────────────────────────────────────────────────────────────────────────

    public static List<TaskType> types(boolean activeOnly) {
        List<TaskType> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, name, requires_signature, active FROM dispatch_task_types" + (activeOnly ? " WHERE active = 1" : "") + " ORDER BY name COLLATE NOCASE")) {
            while (rs.next()) out.add(new TaskType(rs.getInt(1), rs.getString(2), rs.getInt(3) == 1, rs.getInt(4) == 1));
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    public static String saveType(Integer id, String name, boolean requiresSignature, boolean active) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage task types.";
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || n.length() > 60) return "Give the task type a name (up to 60 characters).";
        for (TaskType t : types(false)) if (t.name().equalsIgnoreCase(n) && (id == null || t.id() != id)) return "A task type called \"" + t.name() + "\" already exists.";
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            if (id == null) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO dispatch_task_types (name, requires_signature, active) VALUES (?,?,?)")) {
                    ps.setString(1, n); ps.setInt(2, requiresSignature ? 1 : 0); ps.setInt(3, active ? 1 : 0); ps.executeUpdate();
                }
                AuditLog.log("TASK_TYPE_ADDED", n + (requiresSignature ? " (signature required)" : " (no signature)"), "employees", null);
            } else {
                try (PreparedStatement ps = c.prepareStatement("UPDATE dispatch_task_types SET name=?, requires_signature=?, active=? WHERE id=?")) {
                    ps.setString(1, n); ps.setInt(2, requiresSignature ? 1 : 0); ps.setInt(3, active ? 1 : 0); ps.setInt(4, id);
                    if (ps.executeUpdate() == 0) return "That task type no longer exists.";
                }
                AuditLog.log("TASK_TYPE_CHANGED", n + (requiresSignature ? " (signature required)" : " (no signature)") + (active ? "" : ", switched off"), "employees", id);
            }
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The task type could not be saved."; }
    }

    public static String deleteType(int id) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage task types.";
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM dispatch_tasks WHERE type_id = ?")) {
                ps.setInt(1, id); try (ResultSet rs = ps.executeQuery()) { if (rs.next() && rs.getInt(1) > 0) return "Tasks exist of this type, so it cannot be deleted. Switch it off instead."; }
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM dispatch_task_types WHERE id = ?")) { ps.setInt(1, id); if (ps.executeUpdate() == 0) return "That task type no longer exists."; }
            AuditLog.log("TASK_TYPE_DELETED", "Task type " + id, "employees", id);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The task type could not be deleted."; }
    }

    // ── the desk: create, reassign, cancel ───────────────────────────────────────────────────────────────────────

    public static Result create(int typeId, String title, String details, String customerName, String customerPhone, String address, String refType, Long refId, int assignedTo, String priority, String dueAtUtc) {
        if (!PermissionService.getInstance().canPerform(ASSIGN)) return Result.fail("You do not have permission to assign tasks.");
        TaskType t = typeOf(typeId);
        if (t == null) return Result.fail("Choose a task type.");
        if (!t.active()) return Result.fail("The task type \"" + t.name() + "\" is switched off.");
        String ti = title == null ? "" : title.trim();
        if (ti.isEmpty() || ti.length() > MAX_TITLE) return Result.fail("Give the task a short title (up to " + MAX_TITLE + " characters).");
        String pr = priority == null || priority.isBlank() ? "normal" : priority.trim().toLowerCase(Locale.ROOT);
        if (!PRIORITIES.contains(pr)) return Result.fail("Priority must be normal or urgent.");
        String worker = activeEmployeeName(assignedTo);
        if (worker == null) return Result.fail("That worker does not exist or is no longer active.");
        Integer by = currentUserId();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            c.setAutoCommit(false);
            try {
                String number = NumberSequence.next(c, NumberSequence.DocType.DISPATCH_TASK);   // first statement: takes the write lock
                int id;
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO dispatch_tasks (task_number, type_id, title, details, customer_name, customer_phone, address, ref_type, ref_id, assigned_to, assigned_by, priority, due_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, number); ps.setInt(2, typeId); ps.setString(3, ti); ps.setString(4, clean(details)); ps.setString(5, clean(customerName)); ps.setString(6, clean(customerPhone)); ps.setString(7, clean(address));
                    ps.setString(8, clean(refType)); if (refId == null) ps.setNull(9, Types.INTEGER); else ps.setLong(9, refId);
                    ps.setInt(10, assignedTo); if (by == null) ps.setNull(11, Types.INTEGER); else ps.setInt(11, by); ps.setString(12, pr); ps.setString(13, clean(dueAtUtc));
                    ps.executeUpdate();
                    try (ResultSet k = ps.getGeneratedKeys()) { k.next(); id = k.getInt(1); }
                }
                event(c, id, "desk:" + (by == null ? "?" : by), "assigned", "to " + worker);
                c.commit();
                AuditLog.log("TASK_ASSIGNED", number + " (" + t.name() + "): " + ti + " → " + worker, "employees", id);
                return new Result(id, null);
            } catch (SQLException e) { c.rollback(); throw e; }
        } catch (SQLException e) { e.printStackTrace(); return Result.fail("The task could not be saved, so nothing was assigned."); }
    }

    /** Hand a task that is not finished to another worker (after a refusal, or because plans changed). */
    public static String reassign(int taskId, int newWorker) {
        if (!PermissionService.getInstance().canPerform(ASSIGN)) return "You do not have permission to assign tasks.";
        String worker = activeEmployeeName(newWorker);
        if (worker == null) return "That worker does not exist or is no longer active.";
        Task t = byId(taskId);
        if (t == null) return "That task no longer exists.";
        if (t.status() == Status.COMPLETED || t.status() == Status.CANCELLED) return "That task is " + t.status().db() + " and cannot be reassigned.";
        if (t.status() == Status.IN_PROGRESS) return "That task is already in progress with " + t.assignedToName() + ".";
        return mutate(taskId, "desk:" + currentUserId(), "reassigned", "to " + worker, "UPDATE dispatch_tasks SET assigned_to = ?, status = 'assigned', reason = NULL, accepted_at = NULL, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND status IN ('assigned','accepted','declined')",
                ps -> { ps.setInt(1, newWorker); ps.setInt(2, taskId); }, "TASK_REASSIGNED", t.number() + " → " + worker);
    }

    public static String cancel(int taskId, String reason) {
        if (!PermissionService.getInstance().canPerform(ASSIGN)) return "You do not have permission to assign tasks.";
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 3) return "Say why it is cancelled (a few words).";
        Task t = byId(taskId);
        if (t == null) return "That task no longer exists.";
        if (t.status() == Status.COMPLETED || t.status() == Status.CANCELLED) return "That task is already " + t.status().db() + ".";
        return mutate(taskId, "desk:" + currentUserId(), "cancelled", why, "UPDATE dispatch_tasks SET status = 'cancelled', reason = ?, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND status IN ('assigned','accepted','in_progress','declined')",
                ps -> { ps.setString(1, why); ps.setInt(2, taskId); }, "TASK_CANCELLED", t.number() + " — " + why);
    }

    // ── the worker (through the phone gateway) ───────────────────────────────────────────────────────────────────

    public static Outcome workerAccept(int deviceId, int employeeId, int taskId, String requestId) {
        return worker(deviceId, employeeId, taskId, requestId, "accept", t -> t.status() == Status.ASSIGNED ? null : "This task is " + label(t.status()) + ", so it cannot be accepted.",
                "UPDATE dispatch_tasks SET status = 'accepted', accepted_at = CURRENT_TIMESTAMP, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND assigned_to = ? AND status = 'assigned'", null, null);
    }

    public static Outcome workerDecline(int deviceId, int employeeId, int taskId, String reason, String requestId) {
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 3) return new Outcome(false, "INVALID", "Say why you cannot do it (a few words).", null, false);
        return worker(deviceId, employeeId, taskId, requestId, "decline", t -> t.status() == Status.ASSIGNED || t.status() == Status.ACCEPTED ? null : "This task is " + label(t.status()) + ", so it cannot be declined.",
                "UPDATE dispatch_tasks SET status = 'declined', reason = ?, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND assigned_to = ? AND status IN ('assigned','accepted')", why, null);
    }

    public static Outcome workerStart(int deviceId, int employeeId, int taskId, String requestId) {
        return worker(deviceId, employeeId, taskId, requestId, "start", t -> t.status() == Status.ACCEPTED ? null : t.status() == Status.ASSIGNED ? "Accept the task first." : "This task is " + label(t.status()) + ", so it cannot be started.",
                "UPDATE dispatch_tasks SET status = 'in_progress', started_at = CURRENT_TIMESTAMP, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND assigned_to = ? AND status = 'accepted'", null, null);
    }

    /** Finish a task. A type that needs a signature needs the signature (a PNG) and the name of the person who signed. */
    public static Outcome workerComplete(int deviceId, int employeeId, int taskId, String recipientName, String note, byte[] signaturePng, Double lat, Double lon, String requestId) {
        Task t0 = byId(taskId);
        String sig = null;
        if (t0 != null && t0.assignedTo() == employeeId && (t0.status() == Status.ACCEPTED || t0.status() == Status.IN_PROGRESS)) {
            String rn = recipientName == null ? "" : recipientName.trim();
            if (t0.requiresSignature()) {
                if (signaturePng == null || signaturePng.length == 0) return new Outcome(false, "INVALID", "This kind of task needs the signature of the person receiving it.", t0, false);
                if (rn.isEmpty()) return new Outcome(false, "INVALID", "Enter the name of the person who signed.", t0, false);
                if (!isPng(signaturePng)) return new Outcome(false, "INVALID", "The signature must be a PNG picture.", t0, false);
                if (signaturePng.length > MAX_SIGNATURE_BYTES) return new Outcome(false, "INVALID", "The signature picture is too large (over " + (MAX_SIGNATURE_BYTES / 1024) + " KB).", t0, false);
                sig = Base64.getEncoder().encodeToString(signaturePng);
            }
        }
        final String sigF = sig; final String rn = recipientName == null || recipientName.isBlank() ? null : recipientName.trim(); final String nt = clean(note);
        return worker(deviceId, employeeId, taskId, requestId, "complete", t -> t.status() == Status.ACCEPTED || t.status() == Status.IN_PROGRESS ? null : t.status() == Status.ASSIGNED ? "Accept the task first." : "This task is " + label(t.status()) + ", so it cannot be completed.",
                "UPDATE dispatch_tasks SET status = 'completed', completed_at = CURRENT_TIMESTAMP, recipient_name = ?, completion_note = ?, signature_png = ?, completed_lat = ?, completed_lon = ?, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND assigned_to = ? AND status IN ('accepted','in_progress')",
                null, ps -> { ps.setString(1, rn); ps.setString(2, nt); ps.setString(3, sigF); if (lat == null) ps.setNull(4, Types.REAL); else ps.setDouble(4, lat); if (lon == null) ps.setNull(5, Types.REAL); else ps.setDouble(5, lon); ps.setInt(6, taskId); ps.setInt(7, employeeId); });
    }

    interface Check { String problem(Task t); }
    interface Binder { void bind(PreparedStatement ps) throws SQLException; }

    private static Outcome worker(int deviceId, int employeeId, int taskId, String requestId, String action, Check check, String sql, String reason, Binder custom) {
        if (requestId == null || requestId.isBlank() || requestId.length() > 80) return new Outcome(false, "INVALID", "A request id is required.", null, false);
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            exec(c, "BEGIN IMMEDIATE");
            try {
                try (PreparedStatement ps = c.prepareStatement("SELECT ok, code, message FROM dispatch_requests WHERE device_id = ? AND request_id = ?")) {
                    ps.setInt(1, deviceId); ps.setString(2, requestId);
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { exec(c, "COMMIT"); return new Outcome(rs.getInt(1) == 1, rs.getString(2), rs.getString(3), byId(taskId), true); } }
                }
                Task t = byId(taskId);
                Outcome out;
                if (t == null) out = new Outcome(false, "NOT_FOUND", "That task does not exist.", null, false);
                else if (t.assignedTo() != employeeId) out = new Outcome(false, "NOT_YOURS", "That task is not assigned to you.", null, false);
                else {
                    String problem = check.problem(t);
                    if (problem != null) out = new Outcome(false, "BAD_STATE", problem, t, false);
                    else {
                        try (PreparedStatement ps = c.prepareStatement(sql)) {
                            if (custom != null) custom.bind(ps);
                            else if (reason != null) { ps.setString(1, reason); ps.setInt(2, taskId); ps.setInt(3, employeeId); }
                            else { ps.setInt(1, taskId); ps.setInt(2, employeeId); }
                            if (ps.executeUpdate() == 0) out = new Outcome(false, "BAD_STATE", "The task changed while you were doing this; refresh and look again.", byId(taskId), false);
                            else {
                                event(c, taskId, "worker:" + employeeId, action, reason);
                                out = new Outcome(true, "OK", action + " recorded", null, false);   // the task is read back AFTER the commit (a read from another connection now would still see the old state)
                            }
                        }
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO dispatch_requests (request_id, device_id, task_id, action, ok, code, message) VALUES (?,?,?,?,?,?,?)")) {
                    ps.setString(1, requestId); ps.setInt(2, deviceId); ps.setInt(3, taskId); ps.setString(4, action); ps.setInt(5, out.ok() ? 1 : 0); ps.setString(6, out.code()); ps.setString(7, out.message()); ps.executeUpdate();
                }
                exec(c, "COMMIT");
                if (out.ok() && out.task() == null) out = new Outcome(true, out.code(), out.message(), byId(taskId), false);
                if (out.ok()) AuditLog.log("TASK_" + action.toUpperCase(Locale.ROOT), out.task().number() + " by " + out.task().assignedToName(), "employees", taskId);
                return out;
            } catch (SQLException e) { try { exec(c, "ROLLBACK"); } catch (SQLException ignored) { } throw e; }
        } catch (SQLException e) { e.printStackTrace(); return new Outcome(false, "ERROR", "The action could not be saved; try again.", null, false); }
    }

    // ── reading ──────────────────────────────────────────────────────────────────────────────────────────────────

    private static final String SELECT = "SELECT t.id, t.task_number, t.type_id, ty.name, ty.requires_signature, t.title, t.details, t.customer_name, t.customer_phone, t.address, t.ref_type, t.ref_id, "
            + "t.assigned_to, e.name, t.assigned_by, t.status, t.priority, t.due_at, t.created_at, t.updated_at, t.accepted_at, t.started_at, t.completed_at, t.reason, t.completion_note, "
            + "t.recipient_name, t.signature_png IS NOT NULL, t.version FROM dispatch_tasks t JOIN dispatch_task_types ty ON ty.id = t.type_id JOIN employees e ON e.id = t.assigned_to ";

    public static Task byId(int id) { List<Task> l = query(" WHERE t.id = ?", ps -> ps.setInt(1, id)); return l.isEmpty() ? null : l.get(0); }

    /** Desk view: newest change first; either filter may be null. */
    public static List<Task> list(Status status, Integer worker) {
        StringBuilder w = new StringBuilder(" WHERE 1=1");
        if (status != null) w.append(" AND t.status = '").append(status.db()).append("'");
        if (worker != null) w.append(" AND t.assigned_to = ").append((int) worker);
        return query(w + " ORDER BY t.updated_at DESC, t.id DESC", null);
    }

    /**
     * What a worker's phone needs: their own tasks changed after {@code sinceUtc} (all unfinished ones and those finished in the last
     * {@value #SYNC_DAYS} days when null). Cancelled and declined tasks are included so the phone learns of them.
     */
    public static List<Task> tasksFor(int employeeId, String sinceUtc) {
        if (sinceUtc == null || sinceUtc.isBlank())
            return query(" WHERE t.assigned_to = ? AND (t.status NOT IN ('completed','cancelled','declined') OR t.updated_at >= datetime('now', '-" + SYNC_DAYS + " days')) ORDER BY t.updated_at, t.id", ps -> ps.setInt(1, employeeId));
        return query(" WHERE t.assigned_to = ? AND t.updated_at > ? ORDER BY t.updated_at, t.id", ps -> { ps.setInt(1, employeeId); ps.setString(2, sinceUtc); });
    }

    public static List<Event> events(int taskId) {
        List<Event> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT at, actor, action, note FROM dispatch_events WHERE task_id = ? ORDER BY id")) {
            ps.setInt(1, taskId); try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(new Event(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4))); }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    /** The signature picture of a finished task, for the desk (null if none or no permission). */
    public static byte[] signature(int taskId) {
        if (!PermissionService.getInstance().canPerform(ASSIGN) && !PermissionService.getInstance().canRead("employees")) return null;
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT signature_png FROM dispatch_tasks WHERE id = ?")) {
            ps.setInt(1, taskId); try (ResultSet rs = ps.executeQuery()) { return rs.next() && rs.getString(1) != null ? Base64.getDecoder().decode(rs.getString(1)) : null; }
        } catch (SQLException | IllegalArgumentException e) { return null; }
    }

    private static List<Task> query(String tail, Binder b) {
        List<Task> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(SELECT + tail)) {
            if (b != null) b.bind(ps);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Task(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getInt(5) == 1, rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10),
                        rs.getString(11), rs.getObject(12) == null ? null : rs.getLong(12), rs.getInt(13), rs.getString(14), rs.getObject(15) == null ? null : rs.getInt(15), Status.of(rs.getString(16)), rs.getString(17),
                        rs.getString(18), rs.getString(19), rs.getString(20), rs.getString(21), rs.getString(22), rs.getString(23), rs.getString(24), rs.getString(25), rs.getString(26), rs.getInt(27) == 1, rs.getInt(28)));
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    // ── phones: pairing, tokens, revoking ────────────────────────────────────────────────────────────────────────

    /** @return the 6-digit code to type on the phone (shown once; valid 10 minutes), or null with the reason in {@code error[0]}. */
    public static String createPairingCode(int employeeId, String[] error) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) { error[0] = "You do not have permission to pair worker phones."; return null; }
        if (activeEmployeeName(employeeId) == null) { error[0] = "That worker does not exist or is no longer active."; return null; }
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO mobile_pairing_codes (code_hash, employee_id, created_by, expires_at) VALUES (?,?,?, datetime('now', '+" + PAIR_CODE_MINUTES + " minutes'))")) {
            ps.setString(1, sha256(code)); ps.setInt(2, employeeId); Integer by = currentUserId(); if (by == null) ps.setNull(3, Types.INTEGER); else ps.setInt(3, by);
            ps.executeUpdate();
            AuditLog.log("PHONE_PAIRING_CODE", "Pairing code made for " + activeEmployeeName(employeeId), "employees", employeeId);
            return code;
        } catch (SQLException e) { e.printStackTrace(); error[0] = "The code could not be made."; return null; }
    }

    /** The phone sends the code and its name; the answer carries the token ONCE. */
    public static Pairing pair(String code, String deviceName) {
        String dn = deviceName == null ? "" : deviceName.trim();
        if (dn.isEmpty() || dn.length() > 60) return new Pairing(null, 0, "Give this phone a name (up to 60 characters).");
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            exec(c, "BEGIN IMMEDIATE");
            try {
                int fails;
                try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM mobile_pair_failures WHERE at >= datetime('now', '-" + PAIR_CODE_MINUTES + " minutes')")) { rs.next(); fails = rs.getInt(1); }
                if (fails >= PAIR_MAX_FAILURES) { exec(c, "COMMIT"); return new Pairing(null, 0, "Too many wrong codes. Wait a few minutes and ask for a new code."); }
                Integer pairingId = null; int employee = 0;
                if (code != null && code.matches("\\d{6}")) {
                    try (PreparedStatement ps = c.prepareStatement("SELECT id, employee_id FROM mobile_pairing_codes WHERE code_hash = ? AND used_at IS NULL AND expires_at > datetime('now') ORDER BY id DESC LIMIT 1")) {
                        ps.setString(1, sha256(code)); try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { pairingId = rs.getInt(1); employee = rs.getInt(2); } }
                    }
                }
                if (pairingId == null || activeEmployeeName(employee) == null) {
                    c.createStatement().execute("INSERT INTO mobile_pair_failures DEFAULT VALUES"); exec(c, "COMMIT");
                    return new Pairing(null, 0, "That code is wrong or has expired. Ask the desk for a new one.");
                }
                byte[] raw = new byte[32]; RANDOM.nextBytes(raw);
                String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO mobile_devices (employee_id, device_name, token_hash, last_seen_at) VALUES (?,?,?, CURRENT_TIMESTAMP)")) { ps.setInt(1, employee); ps.setString(2, dn); ps.setString(3, sha256(token)); ps.executeUpdate(); }
                try (PreparedStatement ps = c.prepareStatement("UPDATE mobile_pairing_codes SET used_at = CURRENT_TIMESTAMP WHERE id = ?")) { ps.setInt(1, pairingId); ps.executeUpdate(); }
                exec(c, "COMMIT");
                AuditLog.log("PHONE_PAIRED", dn + " for " + activeEmployeeName(employee), "employees", employee);
                return new Pairing(token, employee, null);
            } catch (SQLException e) { try { exec(c, "ROLLBACK"); } catch (SQLException ignored) { } throw e; }
        } catch (SQLException e) { e.printStackTrace(); return new Pairing(null, 0, "Pairing failed; try again."); }
    }

    /** Checks a token. A revoked phone, an unknown token or an inactive employee is refused; a good one is stamped as seen. */
    public static Auth authenticate(String token) {
        if (token == null || token.length() < 20 || token.length() > 100) return new Auth(0, 0, "Unknown phone.");
        int id, emp; String revokedAt;
        // read FIRST and finish reading before any write: a write on a connection that still has a read open fails at once
        // (SQLITE_BUSY_SNAPSHOT) when another connection, such as the audit-log writer, commits in between
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT id, employee_id, revoked_at FROM mobile_devices WHERE token_hash = ?")) {
            ps.setString(1, sha256(token));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return new Auth(0, 0, "Unknown phone.");
                id = rs.getInt(1); emp = rs.getInt(2); revokedAt = rs.getString(3);
            }
        } catch (SQLException e) { e.printStackTrace(); return new Auth(0, 0, "Could not check this phone."); }
        if (revokedAt != null) return new Auth(0, 0, "This phone was removed. Pair it again.");
        if (activeEmployeeName(emp) == null) return new Auth(0, 0, "This worker is no longer active.");
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement up = c.prepareStatement("UPDATE mobile_devices SET last_seen_at = CURRENT_TIMESTAMP WHERE id = ?")) {
            up.setInt(1, id); up.executeUpdate();
        } catch (SQLException e) { e.printStackTrace(); /* the phone is still genuine; only the "last seen" stamp was missed */ }
        return new Auth(id, emp, null);
    }

    public static List<Device> devices() {
        List<Device> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT d.id, d.employee_id, e.name, d.device_name, d.paired_at, d.last_seen_at, d.revoked_at FROM mobile_devices d JOIN employees e ON e.id = d.employee_id ORDER BY d.id DESC")) {
            while (rs.next()) out.add(new Device(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)));
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    public static String revokeDevice(int deviceId) {
        if (!PermissionService.getInstance().canPerform(MANAGE)) return "You do not have permission to manage worker phones.";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("UPDATE mobile_devices SET revoked_at = CURRENT_TIMESTAMP WHERE id = ? AND revoked_at IS NULL")) {
            ps.setInt(1, deviceId);
            if (ps.executeUpdate() == 0) return "That phone does not exist or was already removed.";
            AuditLog.log("PHONE_REVOKED", "Phone " + deviceId, "employees", deviceId);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The phone could not be removed."; }
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────────────────────

    private static String mutate(int taskId, String actor, String action, String note, String sql, Binder b, String auditAction, String auditText) {
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            exec(c, "BEGIN IMMEDIATE");
            try {
                try (PreparedStatement ps = c.prepareStatement(sql)) { b.bind(ps); if (ps.executeUpdate() == 0) { exec(c, "ROLLBACK"); return "The task changed while you were doing this; look at it again."; } }
                event(c, taskId, actor, action, note);
                exec(c, "COMMIT");
            } catch (SQLException e) { try { exec(c, "ROLLBACK"); } catch (SQLException ignored) { } throw e; }
            AuditLog.log(auditAction, auditText, "employees", taskId);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The change could not be saved."; }
    }

    private static void event(Connection c, int taskId, String actor, String action, String note) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO dispatch_events (task_id, actor, action, note) VALUES (?,?,?,?)")) { ps.setInt(1, taskId); ps.setString(2, actor); ps.setString(3, action); ps.setString(4, note); ps.executeUpdate(); }
    }

    private static void exec(Connection c, String sql) throws SQLException { try (Statement st = c.createStatement()) { st.execute(sql); } }

    private static TaskType typeOf(int id) { for (TaskType t : types(false)) if (t.id() == id) return t; return null; }

    private static String activeEmployeeName(int id) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT name FROM employees WHERE id = ? AND status <> 'inactive'")) {
            ps.setInt(1, id); try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { return null; }
    }

    private static boolean isPng(byte[] b) { return b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A; }
    private static String label(Status s) { return s == Status.IN_PROGRESS ? "in progress" : s.db(); }
    private static String clean(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static Integer currentUserId() { try { User u = SessionManager.getInstance().getCurrentUser(); return u == null ? null : u.getId(); } catch (Exception e) { return null; } }

    static String sha256(String s) {
        try { StringBuilder sb = new StringBuilder(); for (byte x : MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))) sb.append(String.format("%02x", x)); return sb.toString(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
