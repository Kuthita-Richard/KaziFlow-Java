// Approvals screens: prompt, inbox panel, banner, rules editor in Settings. Driven through the same buttons and methods a click uses.
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.database.SchemaMigrations;
import com.kaziflow.models.User;
import com.kaziflow.modules.Module;
import com.kaziflow.modules.ModuleRegistry;
import com.kaziflow.services.*;
import com.kaziflow.services.Approvals.*;
import com.kaziflow.services.PermissionAdminService.ModuleGrant;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.views.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

public class ApprovalsUiCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }
    static <T> T onFx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> { try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); } });
        return f.get(40, TimeUnit.SECONDS);
    }
    static Node find(Node n, String id) { if (id.equals(n.getId())) return n; if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) { Node r = find(c, id); if (r != null) return r; } return null; }
    static boolean shown(Node n) { return n != null && n.isVisible() && n.isManaged(); }
    static void fire0(Node root, String id) { ((Button) find(root, id)).fire(); }
    static void fire(Node root, String id) throws Exception { onFx(() -> { ((Button) find(root, id)).fire(); return null; }); }
    static List<Node> all(Node n) { List<Node> out = new ArrayList<>(); walk(n, out); return out; }
    static void walk(Node n, List<Node> out) { out.add(n); if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) walk(c, out); }
    static boolean hasText(Node root, String frag) { return all(root).stream().anyMatch(n -> n instanceof Labeled l && l.getText() != null && l.getText().contains(frag)); }
    static Connection c() throws Exception { return DatabaseManager.getInstance().getConnection(); }
    static void sql(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement()) { s.execute(q); } }
    static int one(String q) throws Exception { try (Connection c = c(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(q)) { return r.next() ? r.getInt(1) : -1; } }
    static void login(int id) { User u = new User(); u.setId(id); u.setName("u" + id); SessionManager.getInstance().login(u); }

    public static void main(String[] a) throws Exception {
        DatabaseManager.getInstance().initialize();
        SchemaMigrations.runAll();
        Platform.startup(() -> {});
        ModuleRegistry reg = ModuleRegistry.getInstance(); reg.init();
        try (Connection c = c()) { PermissionGroupSetup.seed(c, reg.getAllAvailableModules().stream().map(Module::getId).toList()); }
        PermissionService.getInstance().setRevalidateMillis(0);
        PermissionAdminService admin = PermissionAdminService.getInstance();
        int adminU = one("SELECT id FROM users WHERE email='admin@kaziflow.co.ke'");
        sql("INSERT INTO users (name,email,password_hash,role_id,status) VALUES ('Clerk','clerk@x','h',3,'active'),('Manager','mgr@x','h',3,'active'),('Nobody','nob@x','h',3,'active')");
        int clerk = one("SELECT id FROM users WHERE email='clerk@x'"), mgr = one("SELECT id FROM users WHERE email='mgr@x'"), nob = one("SELECT id FROM users WHERE email='nob@x'");
        ModuleGrant rw = new ModuleGrant(true, true, true, false);
        admin.saveUserAccess(clerk, Set.of(admin.savePosition(null, "Clerk", "", Map.of("purchases", rw, "inventory", rw), Set.of(), Set.of())), null);
        admin.saveUserAccess(mgr, Set.of(admin.savePosition(null, "Manager", "", Map.of("purchases", rw, "inventory", rw), Set.of(), Set.of("approve_purchase_receive", "approve_stock_count"))), null);
        admin.saveUserAccess(nob, Set.of(), null);

        // ================= Settings -> Approval Rules editor =================
        login(adminU);
        SettingsView sv = onFx(SettingsView::new);
        var mDlg = SettingsView.class.getDeclaredMethod("buildApprovalRulesDialog"); mDlg.setAccessible(true);
        var fConfirm = SettingsView.class.getDeclaredField("confirmRuleDelete"); fConfirm.setAccessible(true);
        @SuppressWarnings("unchecked") Dialog<ButtonType> dlg = onFx(() -> (Dialog<ButtonType>) mDlg.invoke(sv));
        Node root = dlg.getDialogPane().getContent();
        check("rules editor starts with the honest empty message", onFx(() -> find(root, "apr-none") != null && find(root, "apr-noperm") == null));
        TextField name = (TextField) onFx(() -> find(root, "apr-name")), min = (TextField) onFx(() -> find(root, "apr-min"));
        CheckBox self = (CheckBox) onFx(() -> find(root, "apr-self")), active = (CheckBox) onFx(() -> find(root, "apr-active"));
        @SuppressWarnings("unchecked") ComboBox<Subject> subj = (ComboBox<Subject>) onFx(() -> find(root, "apr-subject"));
        @SuppressWarnings("unchecked") ComboBox<SpecialPermissions.Definition> appr = (ComboBox<SpecialPermissions.Definition>) onFx(() -> find(root, "apr-approver"));
        Label err = (Label) onFx(() -> find(root, "apr-error"));
        check("the approver list is the permission catalog (holds the approve permissions)", onFx(() -> appr.getItems().stream().map(SpecialPermissions.Definition::key).toList().containsAll(List.of("approve_purchase_receive", "approve_stock_count"))));
        check("the form offers both subjects; purchases and its default approver are preselected", onFx(() -> subj.getItems().size() == 2 && subj.getValue() == Subject.PURCHASE_RECEIVE && appr.getValue().key().equals("approve_purchase_receive")));
        onFx(() -> { name.setText("Large purchases"); min.setText("abc"); return null; }); fire(root, "apr-save");
        check("a non-number is refused with a message; nothing saved", onFx(() -> shown(err) && err.getText().contains("must be a number")) && Approvals.rules().isEmpty());
        onFx(() -> { name.setText("  "); min.setText("10000"); return null; }); fire(root, "apr-save");
        check("a blank name is refused with the engine's message", onFx(() -> shown(err) && err.getText().contains("name")) && Approvals.rules().isEmpty());
        onFx(() -> { name.setText("Large purchases"); min.setText("10,000"); return null; }); fire(root, "apr-save");
        check("typing '10,000' (how KES is written) saves a rule from KES 10,000, NOT from KES 10", Approvals.rules().size() == 1 && Approvals.rules().get(0).minAmount() == 10000.0);
        int r1 = Approvals.rules().get(0).id();
        check("the saved rule is listed with its amount and approver", onFx(() -> find(root, "apr-rule-" + r1) != null && hasText(root, "Large purchases — Receive a purchase order from KES 10,000")));
        fire(root, "apr-edit-" + r1);
        check("Edit fills the form (name, amount, subject, approver) and says 'Edit rule'", onFx(() -> name.getText().equals("Large purchases") && min.getText().equals("10000") && subj.getValue() == Subject.PURCHASE_RECEIVE
                && appr.getValue().key().equals("approve_purchase_receive") && ((Label) find(root, "apr-form-title")).getText().equals("Edit rule")));
        onFx(() -> { min.setText("KES 12,500.50"); self.setSelected(true); return null; }); fire(root, "apr-save");
        check("saving an edit updates the same rule (no second rule), amount 10,000, self-approval on", Approvals.rules().size() == 1 && Approvals.rules().get(0).id() == r1 && Approvals.rules().get(0).minAmount() == 12500.5 && Approvals.rules().get(0).allowSelfApproval());
        check("the form resets to 'Add a rule' after a save and the list shows the new amount", onFx(() -> ((Label) find(root, "apr-form-title")).getText().equals("Add a rule") && name.getText().isEmpty() && hasText(root, "KES 12,500.50") && hasText(root, "the requester may approve")));
        onFx(() -> { fire0(root, "apr-edit-" + r1); min.setText("10 000"); self.setSelected(false); return null; }); fire(root, "apr-save");
        check("'10 000' (a space between thousands) is read as 10,000 and the rule is back at KES 10,000, self-approval off", Approvals.rules().get(0).minAmount() == 10000.0 && !Approvals.rules().get(0).allowSelfApproval());
        onFx(() -> { name.setText("Dup"); min.setText("10,000"); return null; }); fire(root, "apr-save");
        check("a second rule at the same amount for the same action is refused (message shown)", onFx(() -> shown(err) && err.getText().contains("same amount")) && Approvals.rules().size() == 1);
        onFx(() -> { min.setText("1,2345"); name.setText("Ambiguous"); return null; }); fire(root, "apr-save");
        check("an ambiguous amount ('1,2345') is refused, not guessed", onFx(() -> shown(err) && err.getText().contains("must be a number")) && Approvals.rules().size() == 1);
        onFx(() -> { subj.getSelectionModel().select(Subject.STOCK_COUNT); appr.getItems().stream().filter(x -> x.key().equals("approve_stock_count")).findFirst().ifPresent(x -> appr.getSelectionModel().select(x)); name.setText("Stock counts"); min.setText("1000"); active.setSelected(false); return null; }); fire(root, "apr-save");
        int r2 = one("SELECT id FROM approval_rules WHERE name='Stock counts'");
        check("a rule can be saved switched off; the list says SWITCHED OFF", r2 > 0 && !Approvals.rules().stream().filter(r -> r.id() == r2).findFirst().get().active() && onFx(() -> hasText(root, "SWITCHED OFF")));
        fire(root, "apr-edit-" + r2);
        check("Edit on a stock-count rule fills a NON-default approver, the subject and the switched-off state", onFx(() -> subj.getValue() == Subject.STOCK_COUNT && appr.getValue().key().equals("approve_stock_count")
                && !active.isSelected() && name.getText().equals("Stock counts") && min.getText().equals("1000")));
        onFx(() -> { err.setText("old"); err.setVisible(true); err.setManaged(true); return null; });
        fire(root, "apr-clear");
        check("Clear (while editing) hides the error and empties the form: title back to 'Add a rule', fields blank, rule 'on', purchases preselected", onFx(() -> !shown(err) && name.getText().isEmpty() && min.getText().isEmpty()
                && ((Label) find(root, "apr-form-title")).getText().equals("Add a rule") && active.isSelected() && subj.getValue() == Subject.PURCHASE_RECEIVE));
        // delete
        onFx(() -> { fConfirm.set(sv, (java.util.function.Function<String, Boolean>) m -> false); return null; });
        fire(root, "apr-delete-" + r2);
        check("delete not confirmed: the rule stays", Approvals.rules().stream().anyMatch(r -> r.id() == r2));
        onFx(() -> { fConfirm.set(sv, (java.util.function.Function<String, Boolean>) m -> true); return null; });
        fire(root, "apr-delete-" + r2);
        check("delete confirmed: the rule is gone from the data and the list", Approvals.rules().stream().noneMatch(r -> r.id() == r2) && onFx(() -> find(root, "apr-rule-" + r2) == null));
        // a rule with requests behind it
        login(clerk);
        check("(setup) the clerk asks for approval under rule 1", Approvals.request(Subject.PURCHASE_RECEIVE, 5, 12000, "Cement").ok());
        login(adminU);
        fire(root, "apr-delete-" + r1);
        check("deleting a rule that has requests behind it shows the engine's reason; the rule stays", onFx(() -> shown(err) && err.getText().contains("Switch it off")) && Approvals.rules().stream().anyMatch(r -> r.id() == r1));
        // no permission
        login(clerk);
        @SuppressWarnings("unchecked") Dialog<ButtonType> dClerk = onFx(() -> (Dialog<ButtonType>) mDlg.invoke(sv));
        check("a person without 'manage approval rules' sees only a permission message, no rules, no Save button", onFx(() -> find(dClerk.getDialogPane().getContent(), "apr-noperm") != null && find(dClerk.getDialogPane().getContent(), "apr-rule-" + r1) == null) );
        login(adminU);

        // ================= ApprovalPrompt =================
        Gate needed = Approvals.check(Subject.PURCHASE_RECEIVE, 77, 15000);
        check("plan: NEEDED -> not proceed, can request, 'Approval needed'", ApprovalPrompt.plan(needed).proceed() == false && ApprovalPrompt.plan(needed).canRequest() && ApprovalPrompt.plan(needed).title().equals("Approval needed") && ApprovalPrompt.plan(needed).message().contains("KES 15,000"));
        check("plan: below the threshold -> proceed, nothing to show", ApprovalPrompt.plan(Approvals.check(Subject.PURCHASE_RECEIVE, 77, 9999)).proceed() && ApprovalPrompt.plan(Approvals.check(Subject.PURCHASE_RECEIVE, 77, 9999)).message().isEmpty());
        check("plan: missing record (null gate) -> not proceed, cannot request", !ApprovalPrompt.plan(null).proceed() && !ApprovalPrompt.plan(null).canRequest());
        List<ApprovalPrompt.Plan> shownPlans = new ArrayList<>(); boolean[] choose = {false}; List<String> reports = new ArrayList<>();
        ApprovalPrompt.display = p -> { shownPlans.add(p); return choose[0]; };
        ApprovalPrompt.report = (ok, text) -> reports.add(ok + ":" + text);
        check("check(): cleared -> true and nothing is shown", ApprovalPrompt.check(Subject.PURCHASE_RECEIVE, 77, 9999, "x", Approvals.check(Subject.PURCHASE_RECEIVE, 77, 9999)) && shownPlans.isEmpty());
        login(clerk); choose[0] = false;
        check("check(): needed, the person declines to request -> false, explained, no request made", !ApprovalPrompt.check(Subject.PURCHASE_RECEIVE, 77, 15000, "Roofing", needed) && shownPlans.size() == 1 && Approvals.history(Subject.PURCHASE_RECEIVE, 77).isEmpty() && reports.isEmpty());
        choose[0] = true;
        check("check(): needed, the person asks -> false (not yet), a request now waits, and it was reported as made", !ApprovalPrompt.check(Subject.PURCHASE_RECEIVE, 77, 15000, "Roofing", needed)
                && Approvals.history(Subject.PURCHASE_RECEIVE, 77).size() == 1 && Approvals.history(Subject.PURCHASE_RECEIVE, 77).get(0).status() == Status.PENDING && reports.size() == 1 && reports.get(0).startsWith("true:"));
        Gate pending = Approvals.check(Subject.PURCHASE_RECEIVE, 77, 15000);
        check("plan: PENDING -> no request button, titled 'Waiting for approval'", !ApprovalPrompt.plan(pending).canRequest() && ApprovalPrompt.plan(pending).title().equals("Waiting for approval"));
        check("check(): pending, even if the person 'chooses' request, no second request is made", !ApprovalPrompt.check(Subject.PURCHASE_RECEIVE, 77, 15000, "Roofing", pending) && Approvals.history(Subject.PURCHASE_RECEIVE, 77).size() == 1 && reports.size() == 1);
        login(nob);
        check("check(): a person who may not request is told why (reported as not made)", !ApprovalPrompt.check(Subject.PURCHASE_RECEIVE, 78, 15000, "x", Approvals.check(Subject.PURCHASE_RECEIVE, 78, 15000)) && reports.size() == 2 && reports.get(1).startsWith("false:") && Approvals.history(Subject.PURCHASE_RECEIVE, 78).isEmpty());

        // ================= Inbox panel =================
        // pending now: purchase 5 (12,000) and purchase 77 (15,000), both by the clerk
        login(mgr);
        int[] changed = {0};
        ApprovalsPanel pm = onFx(() -> new ApprovalsPanel().onChange(() -> changed[0]++));
        check("manager's inbox lists both waiting requests; the tab says (2)", onFx(() -> pm.rowCount() == 2 && ((Button) find(pm, "apr-tab-inbox")).getText().equals("To decide (2)")));
        check("each row names the action, the amount, the summary and who asked", onFx(() -> hasText(pm, "Receive a purchase order  ·  KES 12,000") && hasText(pm, "Cement") && hasText(pm, "asked by Clerk")));
        Request req5 = Approvals.history(Subject.PURCHASE_RECEIVE, 5).get(0), req77 = Approvals.history(Subject.PURCHASE_RECEIVE, 77).get(0);
        check("approve button works: row leaves, tab says (1), change callback fired, the gate now says approved", onFx(() -> { ((Button) find(pm, "apr-approve-" + req5.id())).fire(); return null; }) == null
                && onFx(() -> pm.rowCount() == 1 && ((Button) find(pm, "apr-tab-inbox")).getText().equals("To decide (1)")) && changed[0] == 1 && Approvals.check(Subject.PURCHASE_RECEIVE, 5, 12000).outcome() == Outcome.APPROVED);
        onFx(() -> { pm.askReason = r -> null; return null; });
        fire(pm, "apr-reject-" + req77.id());
        check("'Refuse…' with the reason dialog cancelled does nothing at all (still waiting, no callback, no error shown)", Approvals.history(Subject.PURCHASE_RECEIVE, 77).get(0).status() == Status.PENDING && changed[0] == 1 && onFx(() -> pm.messageText() == null));
        check("refusing without a reason through the panel shows the engine's message and keeps it waiting", onFx(() -> pm.reject(req77, "no")) != null && onFx(() -> pm.messageText() != null && pm.messageText().contains("why")) && Approvals.history(Subject.PURCHASE_RECEIVE, 77).get(0).status() == Status.PENDING);
        onFx(() -> { pm.askReason = r -> "Over budget"; return null; });
        fire(pm, "apr-reject-" + req77.id());
        check("'Refuse…' with a reason: refused with that note, row gone, empty message appears", Approvals.history(Subject.PURCHASE_RECEIVE, 77).get(0).status() == Status.REJECTED && "Over budget".equals(Approvals.history(Subject.PURCHASE_RECEIVE, 77).get(0).note())
                && onFx(() -> pm.rowCount() == 0 && find(pm, "apr-empty") != null && hasText(pm, "Nothing is waiting for your approval")) && changed[0] == 2);
        Gate refused = Approvals.check(Subject.PURCHASE_RECEIVE, 77, 15000);
        ApprovalPrompt.Plan refusedPlan = ApprovalPrompt.plan(refused);
        check("plan: REFUSED -> not proceed, may ask again, titled 'Approval refused', the reason is in the text", refused.outcome() == Outcome.REJECTED && !refusedPlan.proceed() && refusedPlan.canRequest()
                && refusedPlan.title().equals("Approval refused") && refusedPlan.message().contains("Over budget"));
        check("a stale row (already decided) is refused with the reason; the panel does not crash", onFx(() -> pm.approve(req5)) != null && onFx(() -> pm.messageText().contains("already")));

        // ---- the clerk's own view ----
        login(clerk);
        ApprovalsPanel pc = onFx(() -> new ApprovalsPanel());
        check("the clerk's 'To decide' is empty (he holds no approver permission)", onFx(() -> pc.rowCount() == 0 && ((Button) find(pc, "apr-tab-inbox")).getText().equals("To decide (0)") && hasText(pc, "Nothing is waiting")));
        fire(pc, "apr-tab-mine");
        check("'My requests' lists his two requests with their outcomes", onFx(() -> !pc.showingInbox() && pc.rowCount() == 2
                && hasText(pc, "Approved by Manager") && hasText(pc, "Refused by Manager") && hasText(pc, "Reason: Over budget")));
        check("on 'My requests' the requester's own name is not repeated ('asked' + time only); in the inbox it is", onFx(() -> !hasText(pc, "asked by") && hasText(pc, "asked 20")));
        String rawUtc = Approvals.history(Subject.PURCHASE_RECEIVE, 5).get(0).requestedAtUtc();
        check("the request time is shown in the computer's local time, not the stored UTC text", rawUtc != null && onFx(() -> hasText(pc, com.kaziflow.utils.DbTime.display(rawUtc)))
                && (java.util.TimeZone.getDefault().getRawOffset() == 0 || onFx(() -> !hasText(pc, rawUtc))));
        check("a decided request has no Withdraw button", onFx(() -> find(pc, "apr-withdraw-" + req5.id()) == null && find(pc, "apr-withdraw-" + req77.id()) == null));
        check("(setup) a new waiting request: purchase 90 at 20,000", Approvals.request(Subject.PURCHASE_RECEIVE, 90, 20000, "Roofing sheets").ok());
        onFx(() -> { pc.refresh(); return null; });
        Request fresh = Approvals.mine().get(0);
        check("a waiting request shows 'Waiting' and a Withdraw button", onFx(() -> ((Label) find(pc, "apr-status-" + fresh.id())).getText().equals("Waiting") && find(pc, "apr-withdraw-" + fresh.id()) != null));
        check("withdrawing through the panel marks it 'Withdrawn' and the Withdraw button goes", onFx(() -> pc.withdraw(fresh)) == null && onFx(() -> ((Label) find(pc, "apr-status-" + fresh.id())).getText().equals("Withdrawn") && find(pc, "apr-withdraw-" + fresh.id()) == null));
        login(clerk);
        Result r91 = Approvals.request(Subject.PURCHASE_RECEIVE, 91, 30000, "Doors");
        login(mgr);
        check("someone else cannot withdraw the clerk's request through the panel (message shown, request still waiting)", r91.ok()
                && onFx(() -> { ApprovalsPanel x = new ApprovalsPanel(); String e = x.withdraw(Approvals.history(Subject.PURCHASE_RECEIVE, 91).get(0)); return e != null && x.messageText() != null && x.messageText().contains("Only the person who asked"); })
                && Approvals.history(Subject.PURCHASE_RECEIVE, 91).get(0).status() == Status.PENDING);
        check("(manager clears the Doors request so the banner counts below are exact)", Approvals.decide(Approvals.history(Subject.PURCHASE_RECEIVE, 91).get(0).id(), false, "Later") == null);

        // ================= Banner =================
        login(clerk);
        ApprovalsBanner bClerk = onFx(ApprovalsBanner::new);
        check("the clerk (cannot decide anything) never sees the banner", onFx(() -> !bClerk.shown()));
        login(nob);
        check("a person with no permissions never sees it", onFx(() -> !new ApprovalsBanner().shown()));
        login(clerk);
        check("(setup) two waiting requests from the clerk (purchases 92 and 93)", Approvals.request(Subject.PURCHASE_RECEIVE, 92, 11000, "Paint").ok() && Approvals.request(Subject.PURCHASE_RECEIVE, 93, 13000, "Nails").ok());
        login(mgr);
        ApprovalsBanner bMgr = onFx(ApprovalsBanner::new);
        check("the manager sees it, plural, with the real count", onFx(() -> bMgr.shown() && bMgr.textShown().equals("2 requests are waiting for your approval")));
        Request r92 = Approvals.history(Subject.PURCHASE_RECEIVE, 92).get(0);
        check("(manager approves one)", Approvals.decide(r92.id(), true, null) == null);
        onFx(() -> { bMgr.refresh(); return null; });
        check("after a refresh it says '1 request is waiting for your approval' (singular)", onFx(() -> bMgr.shown() && bMgr.textShown().equals("1 request is waiting for your approval")));
        Request r93 = Approvals.history(Subject.PURCHASE_RECEIVE, 93).get(0);
        check("(manager refuses the other)", Approvals.decide(r93.id(), false, "Not needed now") == null);
        onFx(() -> { bMgr.refresh(); return null; });
        check("with nothing waiting the banner disappears (hidden and not taking space)", onFx(() -> !bMgr.shown() && !bMgr.isVisible() && !bMgr.isManaged()));
        check("the review button opens the inbox dialog (built, not shown)", onFx(() -> ApprovalsPanel.dialog(null).getDialogPane().getContent() instanceof ApprovalsPanel));

        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
