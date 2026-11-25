package com.kaziflow.views;

import com.kaziflow.services.Approvals;
import com.kaziflow.services.Approvals.Gate;
import com.kaziflow.services.Approvals.Outcome;
import com.kaziflow.services.Approvals.Subject;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;

/**
 * ApprovalPrompt — what to tell (and offer) a person whose action is held by an approval rule. One component for every gated
 * action: {@link #plan} decides, purely, what is shown; {@link #check} shows it and returns whether the action may go ahead.
 * The DAO enforces the gate itself; this only explains it.
 */
public final class ApprovalPrompt {
    private ApprovalPrompt() {}

    public record Plan(boolean proceed, boolean canRequest, String title, String message) {}

    /** The text shown and whether a "Request approval" button is offered. */
    public static Plan plan(Gate g) {
        if (g == null) return new Plan(false, false, "Not found", "That record could not be found.");
        if (g.cleared()) return new Plan(true, false, "", "");
        boolean ask = g.outcome() == Outcome.NEEDED || g.outcome() == Outcome.REJECTED;
        String title = g.outcome() == Outcome.PENDING ? "Waiting for approval" : g.outcome() == Outcome.REJECTED ? "Approval refused" : "Approval needed";
        return new Plan(false, ask, title, g.message());
    }

    /** How the plan is shown: returns true when the person chose to request approval. Replaced by the checks. */
    public static java.util.function.Function<Plan, Boolean> display = p -> {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle(p.title()); a.setHeaderText(p.title()); a.setContentText(p.message());
        ButtonType request = new ButtonType("Request approval");
        if (p.canRequest()) a.getButtonTypes().setAll(request, ButtonType.CLOSE); else a.getButtonTypes().setAll(ButtonType.CLOSE);
        return a.showAndWait().orElse(ButtonType.CLOSE) == request;
    };

    /** How a result is reported (a toast in the app). Replaced by the checks. */
    public static java.util.function.BiConsumer<Boolean, String> report = (ok, text) -> {
        try {
            javafx.stage.Stage st = com.kaziflow.utils.SceneManager.getInstance().getStage();
            if (ok) com.kaziflow.utils.Toast.success(st, "Approval requested", text); else com.kaziflow.utils.Toast.error(st, "Not requested", text);
        } catch (Exception ignored) { }
    };

    /**
     * @return true when the action may go ahead now. Otherwise explains why and, where it makes sense, offers to request approval
     *         (the request is made here; the action is then done again once it is approved).
     */
    public static boolean check(Subject subject, long recordId, double amount, String summary, Gate gate) {
        Plan p = plan(gate);
        if (p.proceed()) return true;
        if (display.apply(p) && p.canRequest()) {
            Approvals.Result r = Approvals.request(subject, recordId, amount, summary);
            report.accept(r.ok(), r.ok() ? "Someone who can approve it will see it. You can follow it under My requests." : r.error());
        }
        return false;
    }
}
