package com.kaziflow.services;

import com.kaziflow.database.DatabaseManager;
import com.kaziflow.models.User;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.util.*;

/**
 * Approvals — "this needs a second person's yes before it happens". JavaFX-free; every rule is enforced HERE so no screen
 * can skip it.
 *
 * <p><b>Model.</b> A {@link Subject} is an action that has a real, separate effect and a money amount (receiving a purchase
 * order adds stock and a payable; applying a stock count rewrites stock). An approval RULE (data, editable) says: from this
 * amount up, this action needs approval by someone holding this special permission. Rules are tiered: the rule with the
 * highest threshold not above the amount applies. A REQUEST is made for one record at one amount; it carries a snapshot of the
 * rule (approver permission, threshold, self-approval) so editing a rule later never rewrites a past decision.
 *
 * <p><b>Gate.</b> The code that performs the action asks {@link #check}: no rule applies, or the latest request is approved
 * and still covers the amount, means go; otherwise it does not. An approval stops covering a record when the amount rises
 * above what was approved, or into a higher tier.
 *
 * <p><b>Rules of the house.</b>
 * <ul>
 *   <li>who may decide is a special permission (data-driven catalog, {@link SpecialPermissions}); the engine registers the
 *       default one per subject, and {@link #decide} is its enforcement point;</li>
 *   <li>nobody approves their own request unless the rule says so (a one-person shop turns that on per rule);</li>
 *   <li>a rejection needs a reason; a request is decided once; two people deciding at once cannot both win;</li>
 *   <li>every request, decision, cancellation and rule change is written to the audit log.</li>
 * </ul>
 * Not covered here: payroll runs, SACCO loans, purchase returns and leave keep their own status flows.
 */
public final class Approvals {
    private Approvals() {}

    /** What can be gated. The table of RULES is data; this is the set of call sites that actually ask {@link #check}. */
    public enum Subject {
        PURCHASE_RECEIVE("Receive a purchase order", "purchases", "approve_purchase_receive", "Approve receiving large purchase orders"),
        STOCK_COUNT("Apply a stock count", "inventory", "approve_stock_count", "Approve large stock count adjustments");
        public final String label, moduleId, defaultAction, actionLabel;
        Subject(String label, String moduleId, String defaultAction, String actionLabel) {
            this.label = label; this.moduleId = moduleId; this.defaultAction = defaultAction; this.actionLabel = actionLabel;
        }
    }

    public enum Status { PENDING, APPROVED, REJECTED, CANCELLED;
        String db() { return name().toLowerCase(Locale.ROOT); }
        static Status of(String s) { return valueOf(s.toUpperCase(Locale.ROOT)); } }

    public static final String MANAGE_RULES = "manage_approval_rules";

    public record Rule(int id, Subject subject, String name, double minAmount, String approverAction, boolean allowSelfApproval, boolean active) {}

    public record Request(int id, Subject subject, long recordId, double amount, String summary, Integer ruleId, String approverAction,
                          double ruleMinAmount, boolean allowSelfApproval, Status status, Integer requestedBy, String requestedByName,
                          String requestedAtUtc, Integer decidedBy, String decidedByName, String decidedAtUtc, String note) {}

    public enum Outcome { NOT_REQUIRED, APPROVED, PENDING, REJECTED, NEEDED }

    /** The answer to "may this go ahead?". {@code message} is plain words for the person. */
    public record Gate(Outcome outcome, Rule rule, Request request, String message) {
        public boolean cleared() { return outcome == Outcome.NOT_REQUIRED || outcome == Outcome.APPROVED; }
    }

    public record Result(Integer id, String error) {
        public boolean ok() { return id != null; }
        static Result fail(String why) { return new Result(null, why); }
    }

    // ── tables ───────────────────────────────────────────────────────────────────────────────────────────────────

    public static void ensureTable() {
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS approval_rules (id INTEGER PRIMARY KEY AUTOINCREMENT, subject TEXT NOT NULL, name TEXT NOT NULL, "
                    + "min_amount REAL NOT NULL CHECK(min_amount >= 0), approver_action TEXT NOT NULL, allow_self INTEGER NOT NULL DEFAULT 0, "
                    + "active INTEGER NOT NULL DEFAULT 1, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE IF NOT EXISTS approval_requests (id INTEGER PRIMARY KEY AUTOINCREMENT, subject TEXT NOT NULL, record_id INTEGER NOT NULL, "
                    + "amount REAL NOT NULL, summary TEXT, rule_id INTEGER, approver_action TEXT NOT NULL, rule_min_amount REAL NOT NULL, allow_self INTEGER NOT NULL DEFAULT 0, "
                    + "status TEXT NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','approved','rejected','cancelled')), "
                    + "requested_by INTEGER, requested_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, decided_by INTEGER, decided_at TIMESTAMP, decision_note TEXT)");
            st.execute("CREATE UNIQUE INDEX IF NOT EXISTS ux_approval_one_pending ON approval_requests(subject, record_id) WHERE status = 'pending'");
            st.execute("CREATE INDEX IF NOT EXISTS idx_approval_record ON approval_requests(subject, record_id)");
        } catch (SQLException e) { e.printStackTrace(); }
        registerPermissions();
    }

    /** The default approver permission of each subject and the rule-management permission (their enforcement points are decide / saveRule). */
    public static void registerPermissions() {
        try {
            for (Subject s : Subject.values()) SpecialPermissions.register(s.defaultAction, s.actionLabel, "Decide approval requests for: " + s.label.toLowerCase(Locale.ROOT) + ".");
            SpecialPermissions.register(MANAGE_RULES, "Manage approval rules", "Set from which amount an action needs approval, and who approves it.");
        } catch (SQLException e) { /* the permission catalog is created with the permission tables; the next start registers them */ }
    }

    // ── rules ────────────────────────────────────────────────────────────────────────────────────────────────────

    public static List<Rule> rules() {
        List<Rule> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, subject, name, min_amount, approver_action, allow_self, active FROM approval_rules ORDER BY subject, min_amount, id")) {
            while (rs.next()) { Subject s = subjectOf(rs.getString(2)); if (s != null) out.add(new Rule(rs.getInt(1), s, rs.getString(3), rs.getDouble(4), rs.getString(5), rs.getInt(6) == 1, rs.getInt(7) == 1)); }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    /** The rule that applies at this amount: the active one with the highest threshold not above it, or null. */
    public static Rule ruleFor(Subject subject, double amount) {
        long cents = cents(amount);
        Rule best = null;
        for (Rule r : rules()) {
            if (r.subject() != subject || !r.active() || cents(r.minAmount()) > cents) continue;
            if (best == null || cents(r.minAmount()) > cents(best.minAmount())) best = r;
        }
        return best;
    }

    /** @return null when saved, else the reason. */
    public static String saveRule(Integer id, Subject subject, String name, double minAmount, String approverAction, boolean allowSelf, boolean active) {
        if (!PermissionService.getInstance().canPerform(MANAGE_RULES)) return "You do not have permission to manage approval rules.";
        String n = name == null ? "" : name.trim();
        if (subject == null) return "Choose what the rule applies to.";
        if (n.isEmpty() || n.length() > 80) return "Give the rule a name (up to 80 characters).";
        if (!(minAmount >= 0) || Double.isInfinite(minAmount) || minAmount > 1e12) return "The amount must be a number from 0 up to 1,000,000,000,000.";
        boolean known = false;
        for (SpecialPermissions.Definition d : SpecialPermissions.list()) if (d.key().equals(approverAction)) known = true;
        if (!known) return "Choose who may approve: that permission does not exist.";
        for (Rule r : rules()) {
            if (r.subject() == subject && active && r.active() && cents(r.minAmount()) == cents(minAmount) && (id == null || r.id() != id))
                return "Another active rule for this action already starts at the same amount (\"" + r.name() + "\").";
        }
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            if (id == null) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO approval_rules (subject, name, min_amount, approver_action, allow_self, active) VALUES (?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, subject.name()); ps.setString(2, n); ps.setDouble(3, minAmount); ps.setString(4, approverAction); ps.setInt(5, allowSelf ? 1 : 0); ps.setInt(6, active ? 1 : 0);
                    ps.executeUpdate();
                    int newId = -1; try (ResultSet k = ps.getGeneratedKeys()) { if (k.next()) newId = k.getInt(1); }
                    AuditLog.log("APPROVAL_RULE_ADDED", describe(subject, n, minAmount, approverAction, allowSelf, active), "settings", newId);
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement("UPDATE approval_rules SET subject=?, name=?, min_amount=?, approver_action=?, allow_self=?, active=? WHERE id=?")) {
                    ps.setString(1, subject.name()); ps.setString(2, n); ps.setDouble(3, minAmount); ps.setString(4, approverAction); ps.setInt(5, allowSelf ? 1 : 0); ps.setInt(6, active ? 1 : 0); ps.setInt(7, id);
                    if (ps.executeUpdate() == 0) return "That rule no longer exists.";
                    AuditLog.log("APPROVAL_RULE_CHANGED", describe(subject, n, minAmount, approverAction, allowSelf, active), "settings", id);
                }
            }
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The rule could not be saved."; }
    }

    /** Deletes a rule nobody has used; a rule with requests behind it is switched off instead. */
    public static String deleteRule(int id) {
        if (!PermissionService.getInstance().canPerform(MANAGE_RULES)) return "You do not have permission to manage approval rules.";
        try (Connection c = DatabaseManager.getInstance().getConnection()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM approval_requests WHERE rule_id = ?")) {
                ps.setInt(1, id);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next() && rs.getInt(1) > 0) return "Requests were made under this rule, so it cannot be deleted. Switch it off instead."; }
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM approval_rules WHERE id = ?")) {
                ps.setInt(1, id);
                if (ps.executeUpdate() == 0) return "That rule no longer exists.";
            }
            AuditLog.log("APPROVAL_RULE_DELETED", "Rule " + id, "settings", id);
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The rule could not be deleted."; }
    }

    // ── gate ─────────────────────────────────────────────────────────────────────────────────────────────────────

    public static Gate check(Subject subject, long recordId, double amount) {
        Rule rule = ruleFor(subject, amount);
        if (rule == null) return new Gate(Outcome.NOT_REQUIRED, null, null, "No approval is needed.");
        Request latest = latest(subject, recordId);
        String amt = money(amount);
        if (latest == null || latest.status() == Status.CANCELLED)
            return new Gate(Outcome.NEEDED, rule, latest, "This needs approval (" + subject.label.toLowerCase(Locale.ROOT) + " of " + amt + "; rule \"" + rule.name() + "\").");
        switch (latest.status()) {
            case PENDING:
                return new Gate(Outcome.PENDING, rule, latest, "Waiting for approval (requested for " + money(latest.amount()) + ").");
            case REJECTED:
                return new Gate(Outcome.REJECTED, rule, latest, "Approval was refused" + (latest.note() == null ? "." : ": " + latest.note()) + " Ask again if circumstances changed.");
            default: // APPROVED
                boolean sameOrLess = cents(amount) <= cents(latest.amount());
                boolean tierOk = cents(rule.minAmount()) <= cents(latest.ruleMinAmount());
                if (sameOrLess && tierOk) return new Gate(Outcome.APPROVED, rule, latest, "Approved" + (latest.decidedByName() == null ? "." : " by " + latest.decidedByName() + "."));
                return new Gate(Outcome.NEEDED, rule, latest, "It was approved at " + money(latest.amount()) + " but is now " + amt + ", so it needs a new approval.");
        }
    }

    // ── requests ─────────────────────────────────────────────────────────────────────────────────────────────────

    public static Result request(Subject subject, long recordId, double amount, String summary) {
        if (currentUserId() == null) return Result.fail("Sign in first.");
        if (!PermissionService.getInstance().canWrite(subject.moduleId)) return Result.fail("You do not have permission to do this, so you cannot ask for approval of it.");
        if (!(amount > 0) || Double.isInfinite(amount)) return Result.fail("There is no amount to approve.");
        Rule rule = ruleFor(subject, amount);
        if (rule == null) return Result.fail("No approval is needed at this amount.");
        Request latest = latest(subject, recordId);
        if (latest != null && latest.status() == Status.PENDING) return Result.fail("A request for this is already waiting for approval.");
        if (latest != null && latest.status() == Status.APPROVED && check(subject, recordId, amount).outcome() == Outcome.APPROVED)
            return Result.fail("This is already approved.");
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO approval_requests (subject, record_id, amount, summary, rule_id, approver_action, rule_min_amount, allow_self, requested_by) VALUES (?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, subject.name()); ps.setLong(2, recordId); ps.setDouble(3, amount);
            ps.setString(4, summary == null || summary.isBlank() ? null : summary.trim());
            ps.setInt(5, rule.id()); ps.setString(6, rule.approverAction()); ps.setDouble(7, rule.minAmount()); ps.setInt(8, rule.allowSelfApproval() ? 1 : 0); ps.setInt(9, currentUserId());
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) {
                int id = k.next() ? k.getInt(1) : -1;
                AuditLog.log("APPROVAL_REQUESTED", subject.label + " " + recordId + " for " + money(amount) + (summary == null ? "" : " — " + summary.trim()), subject.moduleId, (int) Math.min(Integer.MAX_VALUE, recordId));
                return new Result(id, null);
            }
        } catch (SQLException e) {
            if (String.valueOf(e.getMessage()).contains("UNIQUE")) return Result.fail("A request for this is already waiting for approval.");
            e.printStackTrace(); return Result.fail("The request could not be saved.");
        }
    }

    /** @return null when recorded, else the reason. A rejection needs a reason. */
    public static String decide(int requestId, boolean approve, String note) {
        Request r = byId(requestId);
        if (r == null) return "That request no longer exists.";
        if (r.status() != Status.PENDING) return "That request was already " + r.status().db() + ".";
        Integer me = currentUserId();
        if (me == null) return "Sign in first.";
        if (!PermissionService.getInstance().canPerform(r.approverAction())) return "You do not have permission to decide this request.";
        if (!r.allowSelfApproval() && Objects.equals(me, r.requestedBy())) return "You cannot decide your own request; someone else must.";
        String why = note == null ? "" : note.trim();
        if (!approve && why.length() < 3) return "Say why it is refused (a few words).";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(
                "UPDATE approval_requests SET status = ?, decided_by = ?, decided_at = CURRENT_TIMESTAMP, decision_note = ? WHERE id = ? AND status = 'pending'")) {
            ps.setString(1, approve ? "approved" : "rejected"); ps.setInt(2, me); ps.setString(3, why.isEmpty() ? null : why); ps.setInt(4, requestId);
            if (ps.executeUpdate() == 0) return "Someone else decided this request first.";
            AuditLog.log(approve ? "APPROVAL_APPROVED" : "APPROVAL_REJECTED", r.subject().label + " " + r.recordId() + " for " + money(r.amount()) + (why.isEmpty() ? "" : " — " + why), r.subject().moduleId, (int) Math.min(Integer.MAX_VALUE, r.recordId()));
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The decision could not be saved."; }
    }

    /** The person who asked can withdraw while it is still waiting. */
    public static String cancel(int requestId) {
        Request r = byId(requestId);
        if (r == null) return "That request no longer exists.";
        if (r.status() != Status.PENDING) return "That request was already " + r.status().db() + ".";
        if (!Objects.equals(currentUserId(), r.requestedBy())) return "Only the person who asked can withdraw a request.";
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement("UPDATE approval_requests SET status='cancelled', decided_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'pending'")) {
            ps.setInt(1, requestId);
            if (ps.executeUpdate() == 0) return "Someone decided this request first.";
            AuditLog.log("APPROVAL_CANCELLED", r.subject().label + " " + r.recordId(), r.subject().moduleId, (int) Math.min(Integer.MAX_VALUE, r.recordId()));
            return null;
        } catch (SQLException e) { e.printStackTrace(); return "The request could not be withdrawn."; }
    }

    // ── lists ────────────────────────────────────────────────────────────────────────────────────────────────────

    /** Waiting requests this person may decide (their own appear only where the rule lets them decide them). */
    public static List<Request> inbox() {
        Integer me = currentUserId();
        List<Request> out = new ArrayList<>();
        for (Request r : query("WHERE r.status = 'pending' ORDER BY r.requested_at, r.id", null))
            if (PermissionService.getInstance().canPerform(r.approverAction()) && (r.allowSelfApproval() || !Objects.equals(me, r.requestedBy()))) out.add(r);
        return out;
    }

    /** Requests this person made, newest first (at most 200). */
    public static List<Request> mine() {
        Integer me = currentUserId();
        if (me == null) return new ArrayList<>();
        return query("WHERE r.requested_by = ? ORDER BY r.id DESC LIMIT 200", ps -> ps.setInt(1, me));
    }

    /** Everything decided or waiting for one record, newest first. */
    public static List<Request> history(Subject subject, long recordId) {
        return query("WHERE r.subject = ? AND r.record_id = ? ORDER BY r.id DESC", ps -> { ps.setString(1, subject.name()); ps.setLong(2, recordId); });
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────────────────────

    interface Binder { void bind(PreparedStatement ps) throws SQLException; }

    private static final String SELECT = "SELECT r.id, r.subject, r.record_id, r.amount, r.summary, r.rule_id, r.approver_action, r.rule_min_amount, r.allow_self, r.status, "
            + "r.requested_by, ru.name, r.requested_at, r.decided_by, du.name, r.decided_at, r.decision_note FROM approval_requests r "
            + "LEFT JOIN users ru ON ru.id = r.requested_by LEFT JOIN users du ON du.id = r.decided_by ";

    private static List<Request> query(String tail, Binder b) {
        List<Request> out = new ArrayList<>();
        try (Connection c = DatabaseManager.getInstance().getConnection(); PreparedStatement ps = c.prepareStatement(SELECT + tail)) {
            if (b != null) b.bind(ps);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Subject s = subjectOf(rs.getString(2)); if (s == null) continue;
                    out.add(new Request(rs.getInt(1), s, rs.getLong(3), rs.getDouble(4), rs.getString(5), rs.getObject(6) == null ? null : rs.getInt(6), rs.getString(7),
                            rs.getDouble(8), rs.getInt(9) == 1, Status.of(rs.getString(10)), rs.getObject(11) == null ? null : rs.getInt(11), rs.getString(12), rs.getString(13),
                            rs.getObject(14) == null ? null : rs.getInt(14), rs.getString(15), rs.getString(16), rs.getString(17)));
                }
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return out;
    }

    private static Request byId(int id) { List<Request> l = query("WHERE r.id = ?", ps -> ps.setInt(1, id)); return l.isEmpty() ? null : l.get(0); }

    private static Request latest(Subject s, long recordId) { List<Request> l = history(s, recordId); return l.isEmpty() ? null : l.get(0); }

    private static Subject subjectOf(String s) { try { return Subject.valueOf(s); } catch (Exception e) { return null; } }

    private static Integer currentUserId() { try { User u = SessionManager.getInstance().getCurrentUser(); return u == null ? null : u.getId(); } catch (Exception e) { return null; } }

    static long cents(double amount) { return Math.round(amount * 100.0); }

    /** "KES 12,500" / "KES 12,500.50" — whole amounts without decimals. */
    public static String money(double amount) {
        return cents(amount) % 100 == 0 ? String.format(Locale.ROOT, "KES %,d", cents(amount) / 100) : String.format(Locale.ROOT, "KES %,.2f", amount);
    }

    private static String describe(Subject s, String name, double min, String action, boolean self, boolean active) {
        return s.label + ": \"" + name + "\" from " + money(min) + ", approver permission " + action + (self ? ", self-approval allowed" : "") + (active ? "" : ", switched off");
    }
}
