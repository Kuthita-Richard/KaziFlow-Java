// Approvals engine against a real SQLite database. Every expectation is worked out by hand (see comments).
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.Approvals.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;

import java.sql.*;
import java.util.*;

public class ApprovalsCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }
    static int audit(String action) throws Exception { AuditLog.flush(); return one("SELECT COUNT(*) FROM audit_log WHERE action='" + action + "'"); }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        SpecialPermissions.register("approve_big", "Approve very large purchases", "test");

        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Clerk','clerk@x','h',3,'active'),('Manager','mgr@x','h',3,'active'),('Director','dir@x','h',3,'active'),('Nobody','nob@x','h',3,'active')");
        int clerk = one("SELECT id FROM users WHERE email='clerk@x'"), mgr = one("SELECT id FROM users WHERE email='mgr@x'"), dir = one("SELECT id FROM users WHERE email='dir@x'"), nob = one("SELECT id FROM users WHERE email='nob@x'");
        ModuleGrant rw = new ModuleGrant(true, true, true, false);
        admin.saveUserAccess(clerk, Set.of(admin.savePosition(null, "Clerk", "", Map.of("purchases", rw, "inventory", rw), Set.of(), Set.of())), null);
        admin.saveUserAccess(mgr, Set.of(admin.savePosition(null, "Manager", "", Map.of("purchases", rw, "inventory", rw), Set.of(), Set.of("approve_purchase_receive", "approve_stock_count"))), null);
        admin.saveUserAccess(dir, Set.of(admin.savePosition(null, "Director", "", Map.of("purchases", rw), Set.of(), Set.of("approve_big"))), null);
        admin.saveUserAccess(nob, Set.of(), null);

        // ---- permission catalog ----
        Set<String> keys = new HashSet<>(); for (SpecialPermissions.Definition d : SpecialPermissions.list()) keys.add(d.key());
        check("the engine registered its default approver permissions and the rule-management permission",
                keys.containsAll(Set.of("approve_purchase_receive", "approve_stock_count", "manage_approval_rules")));

        // ---- rules: permission + validation ----
        login(clerk);
        check("a person without 'manage approval rules' cannot add a rule", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "x", 100, "approve_purchase_receive", false, true) != null && Approvals.rules().isEmpty());
        login(adminU);
        check("rules start empty (nothing is hardcoded)", Approvals.rules().isEmpty());
        check("blank name refused", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "  ", 100, "approve_purchase_receive", false, true) != null);
        check("81-character name refused", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "n".repeat(81), 100, "approve_purchase_receive", false, true) != null);
        check("negative amount refused", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "n", -1, "approve_purchase_receive", false, true) != null);
        String nanErr = Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "n", Double.NaN, "approve_purchase_receive", false, true);
        check("NaN amount refused by the engine itself (says it must be a number), not by a database constraint", nanErr != null && nanErr.contains("must be a number"));
        check("infinite amount refused", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "n", Double.POSITIVE_INFINITY, "approve_purchase_receive", false, true) != null);
        check("amount above 1e12 refused", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "n", 2e12, "approve_purchase_receive", false, true) != null);
        check("unknown approver permission refused", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "n", 100, "no_such_permission", false, true) != null);
        check("no subject refused", Approvals.saveRule(null, null, "n", 100, "approve_purchase_receive", false, true) != null);
        check("none of the refused rules was saved", Approvals.rules().isEmpty());

        check("add rule A: purchases from 10,000, approver 'approve_purchase_receive'", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "Large purchases", 10000, "approve_purchase_receive", false, true) == null);
        check("a second active rule at the same amount for the same action is refused", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "Dup", 10000, "approve_big", false, true) != null);
        check("...but allowed for the same amount on ANOTHER action", Approvals.saveRule(null, Subject.STOCK_COUNT, "Stock counts", 5000, "approve_stock_count", true, true) == null);
        check("...and allowed when the new one is switched off", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "Dup off", 10000, "approve_big", false, false) == null);
        check("add an INACTIVE rule at a lower amount (5,000): it must never apply", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "Off at 5k", 5000, "approve_big", false, false) == null);
        int ruleA = one("SELECT id FROM approval_rules WHERE name='Large purchases'"), ruleOff = one("SELECT id FROM approval_rules WHERE name='Dup off'");
        check("editing a rule to its own amount is not a duplicate of itself", Approvals.saveRule(ruleA, Subject.PURCHASE_RECEIVE, "Large purchases", 10000, "approve_purchase_receive", false, true) == null);
        check("switching the off rule ON at the same amount is refused (it would duplicate rule A)", Approvals.saveRule(ruleOff, Subject.PURCHASE_RECEIVE, "Dup off", 10000, "approve_big", false, true) != null);
        check("editing a rule that does not exist says so", Approvals.saveRule(99999, Subject.PURCHASE_RECEIVE, "x", 1, "approve_purchase_receive", false, true) != null);

        // ---- ruleFor boundaries, in cents. Only rule A (>= 10,000.00) is active for purchases ----
        check("9,999.99 needs no approval", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 9999.99) == null);
        check("9,999.994 (rounds to 9,999.99) needs none", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 9999.994) == null);
        check("exactly 10,000.00 needs approval (the threshold itself is included)", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 10000.00).id() == ruleA);
        check("9,999.995 (rounds to 10,000.00) needs approval", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 9999.995) != null);
        check("0.1+0.2 style float noise cannot move a threshold: 10000.000000000002 still needs approval", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 10000.000000000002) != null);
        check("the inactive rule is ignored (at its own 5,000 and between 5,000 and 10,000 nothing applies)", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 10000).id() == ruleA && Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 5000) == null && Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 7000) == null);
        check("stock count rule is separate: 5,000 needs it, 4,999.99 does not", Approvals.ruleFor(Subject.STOCK_COUNT, 5000) != null && Approvals.ruleFor(Subject.STOCK_COUNT, 4999.99) == null);
        check("a purchase of 5,000 does not trigger the stock rule or any rule", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 5000) == null);
        check("the rules list holds all four (one inactive twice), none lost", Approvals.rules().size() == 4);

        // ---- gate with no request ----
        Gate g0 = Approvals.check(Subject.PURCHASE_RECEIVE, 1, 9999.99);
        check("below threshold: not required, cleared", g0.outcome() == Outcome.NOT_REQUIRED && g0.cleared());
        Gate g1 = Approvals.check(Subject.PURCHASE_RECEIVE, 1, 12000);
        check("at 12,000 with no request: NEEDED, not cleared, message names the rule and the amount", g1.outcome() == Outcome.NEEDED && !g1.cleared() && g1.message().contains("Large purchases") && g1.message().contains("KES 12,000"));

        // ---- requesting ----
        SessionManager.getInstance().logout();
        Result signedOut = Approvals.request(Subject.PURCHASE_RECEIVE, 1, 12000, "x");
        check("signed out: cannot request, and is told to sign in", !signedOut.ok() && signedOut.error().contains("Sign in"));
        login(nob);
        check("a person with no access to purchases cannot request", !Approvals.request(Subject.PURCHASE_RECEIVE, 1, 12000, "x").ok());
        login(clerk);
        check("no amount / zero / negative / NaN / infinite: refused", !Approvals.request(Subject.PURCHASE_RECEIVE, 1, 0, "x").ok() && !Approvals.request(Subject.PURCHASE_RECEIVE, 1, -5, "x").ok()
                && !Approvals.request(Subject.PURCHASE_RECEIVE, 1, Double.NaN, "x").ok() && !Approvals.request(Subject.PURCHASE_RECEIVE, 1, Double.POSITIVE_INFINITY, "x").ok());
        check("below the threshold there is nothing to request", !Approvals.request(Subject.PURCHASE_RECEIVE, 1, 9999.99, "x").ok());
        Result q1 = Approvals.request(Subject.PURCHASE_RECEIVE, 1, 12000, "  Cement from Bamburi  ");
        check("clerk requests approval for purchase 1 at 12,000", q1.ok());
        check("a second request for the same record while waiting is refused", !Approvals.request(Subject.PURCHASE_RECEIVE, 1, 12000, "again").ok());
        Gate g2 = Approvals.check(Subject.PURCHASE_RECEIVE, 1, 12000);
        check("gate: PENDING, not cleared", g2.outcome() == Outcome.PENDING && !g2.cleared());
        Request r1 = Approvals.history(Subject.PURCHASE_RECEIVE, 1).get(0);
        check("request stores amount, trimmed summary, requester, a rule snapshot", r1.amount() == 12000 && "Cement from Bamburi".equals(r1.summary()) && r1.requestedBy() == clerk && r1.ruleMinAmount() == 10000 && "approve_purchase_receive".equals(r1.approverAction()) && !r1.allowSelfApproval() && r1.status() == Status.PENDING);
        check("the same record id under ANOTHER subject is independent", Approvals.check(Subject.STOCK_COUNT, 1, 6000).outcome() == Outcome.NEEDED);

        // ---- deciding: who may ----
        check("the clerk (no approver permission) cannot decide", Approvals.decide(q1.id(), true, null) != null && Approvals.check(Subject.PURCHASE_RECEIVE, 1, 12000).outcome() == Outcome.PENDING);
        login(nob);
        check("a person with no permissions cannot decide", Approvals.decide(q1.id(), true, null) != null);
        login(dir);
        check("the director holds only 'approve_big', not this rule's permission: cannot decide", Approvals.decide(q1.id(), true, null) != null);
        login(mgr);
        check("a missing request id says so", Approvals.decide(424242, true, null) != null);
        check("the manager holds the permission and decides: approved", Approvals.decide(q1.id(), true, "  fine  ") == null);
        Gate g3 = Approvals.check(Subject.PURCHASE_RECEIVE, 1, 12000);
        check("gate: APPROVED and cleared, message names the approver", g3.outcome() == Outcome.APPROVED && g3.cleared() && g3.message().contains("Manager"));
        Request r1b = Approvals.history(Subject.PURCHASE_RECEIVE, 1).get(0);
        check("decision recorded: status, decider, trimmed note", r1b.status() == Status.APPROVED && r1b.decidedBy() == mgr && "fine".equals(r1b.note()) && r1b.decidedAtUtc() != null);
        String twice = Approvals.decide(q1.id(), false, "changed my mind");
        check("deciding twice is refused, saying it was already approved", twice != null && twice.contains("already approved") && Approvals.history(Subject.PURCHASE_RECEIVE, 1).get(0).status() == Status.APPROVED);
        login(clerk);
        check("requesting again for an already-approved, still-covered amount is refused", !Approvals.request(Subject.PURCHASE_RECEIVE, 1, 12000, "x").ok());

        // ---- an approval covers its amount, not more ----
        check("a LOWER amount (still above threshold) is still covered", Approvals.check(Subject.PURCHASE_RECEIVE, 1, 10500).outcome() == Outcome.APPROVED);
        check("a lower amount below the threshold needs nothing", Approvals.check(Subject.PURCHASE_RECEIVE, 1, 9000).outcome() == Outcome.NOT_REQUIRED);
        Gate rise = Approvals.check(Subject.PURCHASE_RECEIVE, 1, 12000.01);
        check("one cent MORE than approved: NEEDED again, message says it rose", rise.outcome() == Outcome.NEEDED && rise.message().contains("approved at KES 12,000"));
        check("a new request is allowed once the amount rose", Approvals.request(Subject.PURCHASE_RECEIVE, 1, 12000.01, "price went up").ok());
        login(mgr);
        int q1b = Approvals.history(Subject.PURCHASE_RECEIVE, 1).get(0).id();
        check("manager approves the higher amount", Approvals.decide(q1b, true, null) == null && Approvals.check(Subject.PURCHASE_RECEIVE, 1, 12000.01).outcome() == Outcome.APPROVED);

        // ---- tiering: a higher tier added later does not inherit a lower approval ----
        login(clerk);
        Result q2 = Approvals.request(Subject.PURCHASE_RECEIVE, 2, 120000, "Big order");
        login(mgr);
        check("purchase 2 (120,000) is only under rule A today; manager approves", Approvals.decide(q2.id(), true, null) == null && Approvals.check(Subject.PURCHASE_RECEIVE, 2, 120000).outcome() == Outcome.APPROVED);
        login(adminU);
        check("add tier B: from 100,000, approver 'approve_big'", Approvals.saveRule(null, Subject.PURCHASE_RECEIVE, "Very large purchases", 100000, "approve_big", false, true) == null);
        int ruleB = one("SELECT id FROM approval_rules WHERE name='Very large purchases'");
        check("120,000 now maps to tier B, 99,999.99 still to tier A", Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 120000).id() == ruleB && Approvals.ruleFor(Subject.PURCHASE_RECEIVE, 99999.99).id() == ruleA);
        Gate tier = Approvals.check(Subject.PURCHASE_RECEIVE, 2, 120000);
        check("the old approval (made under tier A) no longer covers 120,000 even at the same amount", tier.outcome() == Outcome.NEEDED && !tier.cleared());
        login(clerk);
        Result q2b = Approvals.request(Subject.PURCHASE_RECEIVE, 2, 120000, "Big order again");
        check("a new request is allowed and snapshots tier B", q2b.ok() && Approvals.history(Subject.PURCHASE_RECEIVE, 2).get(0).approverAction().equals("approve_big") && Approvals.history(Subject.PURCHASE_RECEIVE, 2).get(0).ruleMinAmount() == 100000);
        login(mgr);
        check("the manager (tier A approver) cannot decide a tier B request", Approvals.decide(q2b.id(), true, null) != null);
        login(dir);
        check("the director can", Approvals.decide(q2b.id(), true, null) == null && Approvals.check(Subject.PURCHASE_RECEIVE, 2, 120000).outcome() == Outcome.APPROVED);

        // ---- rejection ----
        login(clerk);
        Result q3 = Approvals.request(Subject.PURCHASE_RECEIVE, 3, 15000, "Paint");
        login(mgr);
        check("a rejection without a reason is refused (empty, 2 characters)", Approvals.decide(q3.id(), false, "") != null && Approvals.decide(q3.id(), false, " no ") != null
                && Approvals.check(Subject.PURCHASE_RECEIVE, 3, 15000).outcome() == Outcome.PENDING);
        check("a rejection with a reason is recorded", Approvals.decide(q3.id(), false, "Over budget this month") == null);
        Gate rej = Approvals.check(Subject.PURCHASE_RECEIVE, 3, 15000);
        check("gate: REJECTED, not cleared, the reason is in the message", rej.outcome() == Outcome.REJECTED && !rej.cleared() && rej.message().contains("Over budget this month"));
        login(clerk);
        check("after a rejection a new request is allowed", Approvals.request(Subject.PURCHASE_RECEIVE, 3, 15000, "Paint, cheaper supplier").ok());
        int q3b = Approvals.history(Subject.PURCHASE_RECEIVE, 3).get(0).id();

        // ---- cancel ----
        login(mgr);
        check("only the requester can withdraw a request", Approvals.cancel(q3b) != null && Approvals.history(Subject.PURCHASE_RECEIVE, 3).get(0).status() == Status.PENDING);
        login(clerk);
        check("the requester withdraws while it is waiting", Approvals.cancel(q3b) == null && Approvals.history(Subject.PURCHASE_RECEIVE, 3).get(0).status() == Status.CANCELLED);
        check("gate after a withdrawal: NEEDED", Approvals.check(Subject.PURCHASE_RECEIVE, 3, 15000).outcome() == Outcome.NEEDED);
        check("a withdrawn request cannot be withdrawn or decided again", Approvals.cancel(q3b) != null);
        login(mgr);
        check("...nor decided", Approvals.decide(q3b, true, null) != null);
        check("withdrawing a decided request is refused", (login2(clerk) | true) && Approvals.cancel(q1.id()) != null);

        // ---- self approval ----
        login(mgr);
        Result qs = Approvals.request(Subject.PURCHASE_RECEIVE, 4, 20000, "Manager's own purchase");
        check("a manager can request", qs.ok());
        check("rule A forbids deciding your own request", Approvals.decide(qs.id(), true, null) != null && Approvals.check(Subject.PURCHASE_RECEIVE, 4, 20000).outcome() == Outcome.PENDING);
        Result qc = Approvals.request(Subject.STOCK_COUNT, 7, 8000, "Count #7");
        check("the stock-count rule allows self-approval (a one-person shop)", qc.ok() && Approvals.decide(qc.id(), true, null) == null && Approvals.check(Subject.STOCK_COUNT, 7, 8000).outcome() == Outcome.APPROVED);

        // ---- snapshot: editing a rule does not change a request already made ----
        login(clerk);
        Result q5 = Approvals.request(Subject.PURCHASE_RECEIVE, 5, 30000, "Tiles");
        login(adminU);
        check("rule A is changed to need 'approve_big' and 20,000", Approvals.saveRule(ruleA, Subject.PURCHASE_RECEIVE, "Large purchases", 20000, "approve_big", false, true) == null);
        login(dir);
        check("the pending request keeps ITS snapshot: the director (new approver) cannot decide it", Approvals.decide(q5.id(), true, null) != null);
        login(mgr);
        check("...the manager (the approver when it was made) can", Approvals.decide(q5.id(), true, null) == null);

        // ---- lists ----
        login(clerk);
        Result q6 = Approvals.request(Subject.PURCHASE_RECEIVE, 6, 150000, "Roofing");     // tier B now (>=100,000)
        check("(setup) request 6 pending under tier B", q6.ok());
        login(mgr);
        List<Request> inMgr = Approvals.inbox();
        check("manager's inbox: pending requests he may decide, never his own purchase 4 (self not allowed)", inMgr.stream().noneMatch(r -> r.recordId() == 4 && r.subject() == Subject.PURCHASE_RECEIVE)
                && inMgr.stream().noneMatch(r -> r.recordId() == 6) && inMgr.stream().allMatch(r -> r.status() == Status.PENDING));
        login(dir);
        check("director's inbox holds request 6 (tier B) and nothing he cannot decide", Approvals.inbox().stream().anyMatch(r -> r.recordId() == 6) && Approvals.inbox().stream().allMatch(r -> r.approverAction().equals("approve_big")));
        login(clerk);
        check("the clerk's inbox is empty (no approver permission)", Approvals.inbox().isEmpty());
        List<Request> mine = Approvals.mine();
        check("mine() holds only the clerk's own requests, newest first", !mine.isEmpty() && mine.stream().allMatch(r -> r.requestedBy() == clerk) && mine.get(0).id() == q6.id()
                && mine.stream().map(Request::id).sorted(Comparator.reverseOrder()).toList().equals(mine.stream().map(Request::id).toList()));
        login(adminU);
        check("the super-admin sees every pending request he did not make, including purchase 4", Approvals.inbox().stream().anyMatch(r -> r.recordId() == 4 && r.subject() == Subject.PURCHASE_RECEIVE) && Approvals.inbox().stream().anyMatch(r -> r.recordId() == 6));
        check("history of purchase 1 is newest first (2 requests)", Approvals.history(Subject.PURCHASE_RECEIVE, 1).size() == 2 && Approvals.history(Subject.PURCHASE_RECEIVE, 1).get(0).amount() == 12000.01);

        // ---- delete rules ----
        check("a rule with requests behind it cannot be deleted", Approvals.deleteRule(ruleA) != null && Approvals.rules().stream().anyMatch(r -> r.id() == ruleA));
        check("an unused rule can be deleted", Approvals.deleteRule(ruleOff) == null && Approvals.rules().stream().noneMatch(r -> r.id() == ruleOff));
        check("deleting it again says it is gone", Approvals.deleteRule(ruleOff) != null);
        login(clerk);
        login(adminU);
        check("(setup) an unused spare rule", Approvals.saveRule(null, Subject.STOCK_COUNT, "Spare", 777, "approve_stock_count", false, true) == null);
        int spare = one("SELECT id FROM approval_rules WHERE name='Spare'");
        login(clerk);
        String noPerm = Approvals.deleteRule(spare);
        check("a person without the permission cannot delete even an UNUSED rule (and is told why)", noPerm != null && noPerm.contains("permission") && one("SELECT COUNT(*) FROM approval_rules WHERE id=" + spare) == 1);
        login(adminU);
        check("the administrator deletes the spare rule", Approvals.deleteRule(spare) == null && one("SELECT COUNT(*) FROM approval_rules WHERE id=" + spare) == 0);

        // ---- misc ----
        check("money(): whole amounts without decimals, others with two", Approvals.money(12500).equals("KES 12,500") && Approvals.money(12500.5).equals("KES 12,500.50") && Approvals.money(0.4).equals("KES 0.40") && Approvals.money(1234567).equals("KES 1,234,567"));

        // ---- audit (hand-counted): requests made: q1, q1b, q2, q2b, q3, q3b, qs, qc, q5, q6 = 10; approvals: q1, q1b, q2, q2b(dir), qc, q5 = 6; rejection: q3 = 1; cancel: q3b = 1
        //      rules added: A, stock, dup-off, off-at-5k, B, spare = 6; rules changed: A edited to itself, A edited to 20,000 = 2; deleted: dup-off, spare = 2
        check("audit: 10 requests, 6 approvals, 1 rejection, 1 cancellation", audit("APPROVAL_REQUESTED") == 10 && audit("APPROVAL_APPROVED") == 6 && audit("APPROVAL_REJECTED") == 1 && audit("APPROVAL_CANCELLED") == 1);
        check("audit: 6 rules added, 2 changed, 2 deleted", audit("APPROVAL_RULE_ADDED") == 6 && audit("APPROVAL_RULE_CHANGED") == 2 && audit("APPROVAL_RULE_DELETED") == 2);
        check("a refused action writes nothing: still exactly one pending request for purchase 4", one("SELECT COUNT(*) FROM approval_requests WHERE subject='PURCHASE_RECEIVE' AND record_id=4 AND status='pending'") == 1);

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
    static boolean login2(int id) { login(id); return true; }
}
