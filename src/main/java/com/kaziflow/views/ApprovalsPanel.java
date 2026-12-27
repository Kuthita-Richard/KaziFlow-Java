package com.kaziflow.views;

import com.kaziflow.services.Approvals;
import com.kaziflow.services.Approvals.Request;
import com.kaziflow.services.Approvals.Status;
import com.kaziflow.utils.DbTime;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * ApprovalsPanel — the one place a person decides requests and follows their own. Two views behind a button bar (no TabPane:
 * its content is not reachable headless): "To decide" (waiting requests this person may decide) and "My requests".
 * All rules (who may decide, no self-approval, a reason for a refusal) live in {@link Approvals}; the panel only asks and reports.
 * Actions are public methods and every button has an id so the checks drive what a click drives.
 */
public class ApprovalsPanel extends VBox {

    /** Asks for the reason of a refusal; null/blank = cancelled. Replaced by the checks. */
    public Function<Request, String> askReason = r -> {
        TextInputDialog d = new TextInputDialog();
        d.setTitle("Refuse request"); d.setHeaderText("Why is this refused? " + r.subject().label + " — " + Approvals.money(r.amount()));
        d.setContentText("Reason:");
        Optional<String> s = d.showAndWait();
        return s.orElse(null);
    };

    private final VBox rows = new VBox(8);
    private final Label message = new Label();
    private final Button toDecideBtn = new Button(), mineBtn = new Button("My requests");
    private boolean showingInbox = true;
    private Runnable onChange = () -> { };

    public ApprovalsPanel() {
        super(10);
        setPadding(new Insets(4));
        message.setWrapText(true); message.setStyle("-fx-text-fill:-c-bad-ink;-fx-font-size:12px;"); hide();
        toDecideBtn.setId("apr-tab-inbox"); mineBtn.setId("apr-tab-mine");
        toDecideBtn.setOnAction(e -> { showingInbox = true; refresh(); });
        mineBtn.setOnAction(e -> { showingInbox = false; refresh(); });
        HBox bar = new HBox(8, toDecideBtn, mineBtn); bar.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(bar, message, rows);
        refresh();
    }

    public ApprovalsPanel onChange(Runnable r) { this.onChange = r == null ? () -> { } : r; return this; }

    public final int rowCount() { return (int) rows.getChildren().stream().filter(n -> n.getId() != null && n.getId().startsWith("apr-row-")).count(); }
    public final String messageText() { return message.isVisible() ? message.getText() : null; }
    public final boolean showingInbox() { return showingInbox; }
    public final void showInbox(boolean inbox) { showingInbox = inbox; refresh(); }

    // ── actions ──────────────────────────────────────────────────────────────────────────────────────────────────

    /** @return null when done, else the reason (also shown). */
    public String approve(Request r) { return done(Approvals.decide(r.id(), true, null)); }

    public String reject(Request r, String reason) { return done(Approvals.decide(r.id(), false, reason)); }

    public String withdraw(Request r) { return done(Approvals.cancel(r.id())); }

    private String done(String error) {
        if (error != null) { message.setText(error); message.setManaged(true); message.setVisible(true); refresh(false); return error; }
        refresh(); onChange.run(); return null;
    }

    // ── drawing ──────────────────────────────────────────────────────────────────────────────────────────────────

    public final void refresh() { refresh(true); }

    private void refresh(boolean clearMessage) {
        if (clearMessage) hide();
        rows.getChildren().clear();
        List<Request> inbox = Approvals.inbox();
        toDecideBtn.setText("To decide (" + inbox.size() + ")");
        style(toDecideBtn, showingInbox); style(mineBtn, !showingInbox);
        List<Request> list = showingInbox ? inbox : Approvals.mine();
        if (list.isEmpty()) {
            Label l = new Label(showingInbox ? "Nothing is waiting for your approval." : "You have not asked for any approvals.");
            l.setId("apr-empty"); l.setStyle("-fx-text-fill:-c-faint;"); rows.getChildren().add(l); return;
        }
        for (Request r : list) rows.getChildren().add(row(r));
    }

    private HBox row(Request r) {
        Label head = new Label(r.subject().label + "  ·  " + Approvals.money(r.amount())); head.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-text;");
        String what = (r.summary() == null ? "" : r.summary() + "  ·  ") + "#" + r.recordId();
        String who = showingInbox ? "asked by " + (r.requestedByName() == null ? "someone" : r.requestedByName()) + " " + DbTime.display(r.requestedAtUtc())
                                  : "asked " + DbTime.display(r.requestedAtUtc());
        Label meta = new Label(what + "  ·  " + who); meta.setStyle("-fx-text-fill:-c-muted;-fx-font-size:11px;"); meta.setWrapText(true); meta.setMinHeight(Region.USE_PREF_SIZE);
        VBox text = new VBox(2, head, meta); HBox.setHgrow(text, Priority.ALWAYS); text.setMinWidth(0);
        if (!showingInbox && r.status() == Status.REJECTED && r.note() != null) {
            Label why = new Label("Reason: " + r.note()); why.setId("apr-reason-" + r.id()); why.setWrapText(true); why.setStyle("-fx-text-fill:-c-text2;-fx-font-size:11px;"); text.getChildren().add(why);
        }
        HBox row = new HBox(8, text); row.setAlignment(Pos.CENTER_LEFT); row.setId("apr-row-" + r.id());
        row.setStyle("-fx-background-color:-c-page;-fx-background-radius:8;-fx-padding:8 10;");
        if (showingInbox) {
            Button ok = new Button("Approve"); ok.setId("apr-approve-" + r.id()); ok.setStyle("-fx-background-color:#0b7a53;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;");
            ok.setOnAction(e -> approve(r));
            Button no = new Button("Refuse…"); no.setId("apr-reject-" + r.id()); no.setStyle("-fx-text-fill:-c-bad-ink;");
            no.setOnAction(e -> { String why = askReason.apply(r); if (why != null) reject(r, why); });
            row.getChildren().addAll(ok, no);
        } else {
            Label st = new Label(statusText(r)); st.setId("apr-status-" + r.id()); st.setStyle("-fx-font-weight:bold;-fx-text-fill:" + colour(r.status()) + ";");
            st.setMinWidth(Region.USE_PREF_SIZE);   // never "Refused by…": the full text is the point
            row.getChildren().add(st);
            if (r.status() == Status.PENDING) { Button w = new Button("Withdraw"); w.setId("apr-withdraw-" + r.id()); w.setOnAction(e -> withdraw(r)); row.getChildren().add(w); }
        }
        return row;
    }

    public static String statusText(Request r) {
        switch (r.status()) {
            case PENDING: return "Waiting";
            case APPROVED: return "Approved" + (r.decidedByName() == null ? "" : " by " + r.decidedByName());
            case REJECTED: return "Refused" + (r.decidedByName() == null ? "" : " by " + r.decidedByName());
            default: return "Withdrawn";
        }
    }
    private static String colour(Status s) { return s == Status.APPROVED ? "-c-ok-ink" : s == Status.REJECTED ? "-c-bad-ink" : s == Status.PENDING ? "-c-warn-ink" : "-c-muted"; }
    private static void style(Button b, boolean active) {
        b.setStyle(active ? "-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;"
                          : "-fx-background-color:-c-line;-fx-text-fill:-c-text2;-fx-background-radius:8;");
    }
    private void hide() { message.setManaged(false); message.setVisible(false); }

    // ── dialog ───────────────────────────────────────────────────────────────────────────────────────────────────

    public static Dialog<Void> dialog(Runnable onChange) {
        Dialog<Void> d = new Dialog<>();
        d.setTitle("Approvals"); d.setHeaderText("Requests that need a second person's approval");
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        ApprovalsPanel p = new ApprovalsPanel().onChange(onChange);
        p.setPrefWidth(680); p.setMinHeight(220);
        d.getDialogPane().setContent(p); d.setResizable(true);
        return d;
    }
}
