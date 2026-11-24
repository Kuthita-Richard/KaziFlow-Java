package com.kaziflow.services;

import com.kaziflow.database.DatabaseManager;
import com.kaziflow.models.User;
import com.kaziflow.utils.SessionManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

/**
 * Attachments — files kept with a record (a supplier invoice on a purchase, a receipt on an expense, a contract on an
 * employee). JavaFX-free so tests and exports can use it.
 *
 * <p>Stored in {@code attachments} as base64 TEXT, like product pictures: the LAN protocol cannot carry BLOBs. Every rule
 * below is enforced HERE, not in the screen, so no screen can skip it:
 * <ul>
 *   <li>the person must hold the right permission on the record's module (read to list/open, write to add, delete to remove);</li>
 *   <li>the size limit and the allowed extensions are settings ({@code attach_max_mb}, {@code attach_allowed_ext}); the size is
 *       checked on disk BEFORE the file is read;</li>
 *   <li>executable/script extensions are refused whatever the setting says;</li>
 *   <li>a PDF/PNG/JPEG must really start like one (a renamed file is refused); an empty file is refused;</li>
 *   <li>the same file cannot be attached twice to the same record (SHA-256);</li>
 *   <li>what is read back is checked against the stored SHA-256, so damage is reported, not shown;</li>
 *   <li>add and delete are written to the audit log.</li>
 * </ul>
 * What may carry attachments is {@link Target}: one place, naming the table (to check the record exists) and the module whose
 * permissions apply.
 */
public final class Attachments {
    private Attachments() {}

    /** Record kinds that can carry files. {@code table} is a literal here, never user input. */
    public enum Target {
        EXPENSE("Expense", "expenses", "finance"),
        PURCHASE("Purchase", "purchases", "purchases"),
        EMPLOYEE("Employee", "employees", "employees");
        public final String label, table, moduleId;
        Target(String label, String table, String moduleId) { this.label = label; this.table = table; this.moduleId = moduleId; }
    }

    /** What the list shows (never the content). */
    public record Info(int id, Target target, int entityId, String fileName, String mime, long sizeBytes, String sha256,
                       String note, Integer uploadedBy, String uploadedByName, String createdAtUtc) {}

    /** Outcome of add: either an id or a plain-words reason. */
    public record Result(Integer id, String error) {
        public boolean ok() { return id != null; }
        static Result fail(String why) { return new Result(null, why); }
    }

    public static final String SETTING_MAX_MB = "attach_max_mb";
    public static final String SETTING_ALLOWED = "attach_allowed_ext";
    public static final double DEFAULT_MAX_MB = 5;
    public static final String DEFAULT_ALLOWED = "pdf,png,jpg,jpeg,docx,xlsx,csv,txt";
    /** Never accepted, whatever the setting: a stored file can be opened by the next person. */
    static final Set<String> ALWAYS_REFUSED = Set.of("exe", "bat", "cmd", "com", "scr", "msi", "msp", "js", "jse", "jar", "ps1",
            "psm1", "vbs", "vbe", "wsf", "sh", "dll", "lnk", "reg", "hta", "cpl", "apk", "app", "html", "htm", "svg");

    public static Set<String> alwaysRefused() { return new TreeSet<>(ALWAYS_REFUSED); }

    private static final String DDL = "CREATE TABLE IF NOT EXISTS attachments ("
            + "id INTEGER PRIMARY KEY AUTOINCREMENT, target TEXT NOT NULL, entity_id INTEGER NOT NULL, "
            + "file_name TEXT NOT NULL, mime TEXT, size_bytes INTEGER NOT NULL, sha256 TEXT NOT NULL, content TEXT NOT NULL, "
            + "note TEXT, uploaded_by INTEGER, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
            + "UNIQUE(target, entity_id, sha256))";

    public static void ensureTable() {
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) {
            st.execute(DDL);
            st.execute("CREATE INDEX IF NOT EXISTS idx_attachments_entity ON attachments(target, entity_id)");
        } catch (SQLException e) { e.printStackTrace(); }
    }

    // ── settings ─────────────────────────────────────────────────────────────────────────────────────────────────

    public static double maxMegabytes() {
        String v = setting(SETTING_MAX_MB);
        if (v != null) { try { double d = Double.parseDouble(v.trim()); if (d > 0 && d <= 50) return d; } catch (NumberFormatException ignored) { } }
        return DEFAULT_MAX_MB;
    }

    public static Set<String> allowedExtensions() {
        String v = setting(SETTING_ALLOWED);
        Set<String> out = new LinkedHashSet<>();
        for (String e : (v == null || v.isBlank() ? DEFAULT_ALLOWED : v).split("[,\\s]+")) {
            String x = e.trim().toLowerCase(Locale.ROOT).replaceFirst("^\\.", "");
            if (!x.isEmpty() && !ALWAYS_REFUSED.contains(x)) out.add(x);
        }
        return out;
    }

    public static void saveSettings(double maxMb, String allowedCsv) {
        if (!(maxMb > 0 && maxMb <= 50)) throw new IllegalArgumentException("Maximum size must be more than 0 and at most 50 MB");
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES (?,?)")) {
            ps.setString(1, SETTING_MAX_MB); ps.setString(2, String.valueOf(maxMb)); ps.executeUpdate();
            ps.setString(1, SETTING_ALLOWED); ps.setString(2, allowedCsv == null ? "" : allowedCsv.trim()); ps.executeUpdate();
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    private static String setting(String key) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { return null; }
    }

    // ── operations ───────────────────────────────────────────────────────────────────────────────────────────────

    public static boolean canView(Target t)   { return PermissionService.getInstance().canRead(t.moduleId); }
    public static boolean canAdd(Target t)    { return PermissionService.getInstance().canWrite(t.moduleId); }
    public static boolean canRemove(Target t) { return PermissionService.getInstance().canDelete(t.moduleId); }

    public static Result add(Target t, int entityId, Path file, String note) {
        if (!canAdd(t)) return Result.fail("You do not have permission to attach files to " + t.label.toLowerCase(Locale.ROOT) + " records.");
        if (file == null || !Files.isRegularFile(file)) return Result.fail("That file cannot be found.");
        String name = file.getFileName().toString().replaceAll("[\\\\/\\p{Cntrl}]", "_").trim();
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        if (ext.isEmpty()) return Result.fail("The file has no extension, so its type cannot be checked.");
        if (ALWAYS_REFUSED.contains(ext)) return Result.fail("." + ext + " files can run code or scripts and are never accepted.");
        if (!allowedExtensions().contains(ext)) return Result.fail("." + ext + " files are not allowed here. Allowed: " + String.join(", ", allowedExtensions()) + ".");
        long size;
        try { size = Files.size(file); } catch (IOException e) { return Result.fail("The file could not be read."); }
        if (size == 0) return Result.fail("The file is empty.");
        double maxMb = maxMegabytes();
        if (size > (long) (maxMb * 1024 * 1024)) return Result.fail(String.format(Locale.ROOT, "The file is %.1f MB; the limit is %s MB.", size / 1048576.0, trim(maxMb)));
        byte[] bytes;
        try { bytes = Files.readAllBytes(file); } catch (IOException e) { return Result.fail("The file could not be read."); }
        String wrong = signatureProblem(ext, bytes);
        if (wrong != null) return Result.fail(wrong);
        if (!recordExists(t, entityId)) return Result.fail(t.label + " record " + entityId + " does not exist.");
        String sha = sha256(bytes);
        Integer by = currentUserId();
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            try (PreparedStatement dup = c.prepareStatement("SELECT file_name FROM attachments WHERE target = ? AND entity_id = ? AND sha256 = ?")) {
                dup.setString(1, t.name()); dup.setInt(2, entityId); dup.setString(3, sha);
                try (ResultSet rs = dup.executeQuery()) { if (rs.next()) return Result.fail("This file is already attached to this record as \"" + rs.getString(1) + "\"."); }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO attachments (target, entity_id, file_name, mime, size_bytes, sha256, content, note, uploaded_by) VALUES (?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, t.name()); ps.setInt(2, entityId); ps.setString(3, name); ps.setString(4, mimeFor(ext));
                ps.setLong(5, size); ps.setString(6, sha); ps.setString(7, Base64.getEncoder().encodeToString(bytes));
                ps.setString(8, note == null || note.isBlank() ? null : note.trim());
                if (by == null) ps.setNull(9, Types.INTEGER); else ps.setInt(9, by);
                ps.executeUpdate();
                try (ResultSet k = ps.getGeneratedKeys()) {
                    int id = k.next() ? k.getInt(1) : -1;
                    AuditLog.log("ATTACHMENT_ADDED", t.label + " " + entityId + ": " + name + " (" + size + " bytes)", t.moduleId, entityId);
                    return new Result(id, null);
                }
            }
        } catch (SQLException e) { e.printStackTrace(); return Result.fail("The file could not be saved."); }
    }

    /** Files on one record, newest first; no content. Empty if the person may not read this module. */
    public static List<Info> list(Target t, int entityId) {
        List<Info> out = new ArrayList<>();
        if (!canView(t)) return out;
        String sql = "SELECT a.id, a.file_name, a.mime, a.size_bytes, a.sha256, a.note, a.uploaded_by, u.name, a.created_at FROM attachments a "
                + "LEFT JOIN users u ON u.id = a.uploaded_by WHERE a.target = ? AND a.entity_id = ? ORDER BY a.created_at DESC, a.id DESC";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, t.name()); ps.setInt(2, entityId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Info(rs.getInt(1), t, entityId, rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5),
                        rs.getString(6), rs.getObject(7) == null ? null : rs.getInt(7), rs.getString(8), rs.getString(9)));
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    /** How many files each record has (one query) — for a "📎 2" badge. */
    public static Map<Integer, Integer> counts(Target t, Collection<Integer> entityIds) {
        Map<Integer, Integer> out = new HashMap<>();
        if (!canView(t) || entityIds.isEmpty()) return out;
        List<Integer> ids = new ArrayList<>(new LinkedHashSet<>(entityIds));
        for (int from = 0; from < ids.size(); from += 400) {
            List<Integer> chunk = ids.subList(from, Math.min(ids.size(), from + 400));
            StringBuilder q = new StringBuilder("SELECT entity_id, COUNT(*) FROM attachments WHERE target = ? AND entity_id IN (");
            for (int i = 0; i < chunk.size(); i++) q.append(i == 0 ? "?" : ",?");
            q.append(") GROUP BY entity_id");
            try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(q.toString())) {
                ps.setString(1, t.name());
                for (int i = 0; i < chunk.size(); i++) ps.setInt(i + 2, chunk.get(i));
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.put(rs.getInt(1), rs.getInt(2)); }
            } catch (SQLException e) { e.printStackTrace(); }
        }
        return out;
    }

    /** The file's bytes, or null with {@code problem[0]} saying why (no permission, not found, damaged). */
    public static byte[] read(int attachmentId, String[] problem) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT target, content, sha256 FROM attachments WHERE id = ?")) {
            ps.setInt(1, attachmentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) { problem[0] = "That attachment no longer exists."; return null; }
                Target t = Target.valueOf(rs.getString(1));
                if (!canView(t)) { problem[0] = "You do not have permission to open files on " + t.label.toLowerCase(Locale.ROOT) + " records."; return null; }
                byte[] b = Base64.getDecoder().decode(rs.getString(2));
                if (!sha256(b).equals(rs.getString(3))) { problem[0] = "The stored file is damaged (its checksum does not match)."; return null; }
                return b;
            }
        } catch (SQLException | IllegalArgumentException e) { problem[0] = "The file could not be read."; return null; }
    }

    public static String delete(int attachmentId) {
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            Target t; int entity; String name;
            try (PreparedStatement ps = c.prepareStatement("SELECT target, entity_id, file_name FROM attachments WHERE id = ?")) {
                ps.setInt(1, attachmentId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return "That attachment no longer exists.";
                    t = Target.valueOf(rs.getString(1)); entity = rs.getInt(2); name = rs.getString(3);
                }
            }
            if (!canRemove(t)) return "You do not have permission to delete files from " + t.label.toLowerCase(Locale.ROOT) + " records.";
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM attachments WHERE id = ?")) { ps.setInt(1, attachmentId); ps.executeUpdate(); }
            AuditLog.log("ATTACHMENT_DELETED", t.label + " " + entity + ": " + name, t.moduleId, entity);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The file could not be deleted."; }
    }

    /** Removes every file of a record that is itself being deleted. Runs on the caller's connection so it commits or rolls back with the record. No permission check: the right to delete the record decides. */
    public static void removeAllFor(Connection c, Target t, int entityId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM attachments WHERE target = ? AND entity_id = ?")) {
            ps.setString(1, t.name()); ps.setInt(2, entityId); ps.executeUpdate();
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────────────────────

    static String signatureProblem(String ext, byte[] b) {
        switch (ext) {
            case "pdf":  return startsWith(b, '%', 'P', 'D', 'F', '-') ? null : "This file is named .pdf but is not a PDF.";
            case "png":  return startsWith(b, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A) ? null : "This file is named .png but is not a PNG picture.";
            case "jpg": case "jpeg": return startsWith(b, 0xFF, 0xD8, 0xFF) ? null : "This file is named ." + ext + " but is not a JPEG picture.";
            case "docx": case "xlsx": return startsWith(b, 'P', 'K', 3, 4) ? null : "This file is named ." + ext + " but is not an Office document.";
            default: return null;
        }
    }

    private static boolean startsWith(byte[] b, int... sig) {
        if (b.length < sig.length) return false;
        for (int i = 0; i < sig.length; i++) if ((b[i] & 0xFF) != sig[i]) return false;
        return true;
    }

    static String mimeFor(String ext) {
        switch (ext) {
            case "pdf": return "application/pdf";
            case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg";
            case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xlsx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "csv": return "text/csv";
            case "txt": return "text/plain";
            default: return "application/octet-stream";
        }
    }

    private static boolean recordExists(Target t, int id) {
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + t.table + " WHERE id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        } catch (SQLException e) { return false; }
    }

    private static Integer currentUserId() {
        try { User u = SessionManager.getInstance().getCurrentUser(); return u == null ? null : u.getId(); } catch (Exception e) { return null; }
    }

    static String sha256(byte[] b) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String trim(double d) { return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d); }

    /** "1.2 MB" / "340 KB" for display. */
    public static String sizeLabel(long bytes) {
        if (bytes >= 1048576) return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        return Math.max(1, Math.round(bytes / 1024.0)) + " KB";
    }
}
