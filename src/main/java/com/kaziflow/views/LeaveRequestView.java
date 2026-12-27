package com.kaziflow.views;

import com.kaziflow.dao.EmployeeDAO;
import com.kaziflow.models.Employee;
import com.kaziflow.services.LeaveService;
import com.kaziflow.services.LeaveService.Balance;
import com.kaziflow.services.LeaveService.Leave;
import com.kaziflow.services.LeaveService.LeaveType;
import com.kaziflow.services.LeaveService.Status;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Leave: who is away, who is waiting for an answer, and how many days each person has left. All the rules (how days are
 * counted, balances, overlaps, who may decide) live in {@link LeaveService}; this screen asks and reports.
 *
 * <p>Two views behind a button bar (no TabPane: its content is not reachable headless): <b>Requests</b> (filter by status and
 * type, approve or refuse, a reason is required to refuse) and <b>Balances</b> (every active person against every leave type that has a limit,
 * for a year). Everything a person does is also a public method and every control has an id, so the checks drive what a click drives.
 */
public class LeaveRequestView {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy");

    /** Asks for the reason of a refusal; null = cancelled. Replaced by the checks. */
    public Function<Leave, String> askReason = l -> {
        TextInputDialog d = new TextInputDialog();
        d.setTitle("Refuse leave"); d.setHeaderText("Why is " + l.employeeName() + "'s " + l.typeName() + " leave refused?"); d.setContentText("Reason:");
        Optional<String> s = d.showAndWait();
        return s.orElse(null);
    };

    private final VBox root = new VBox();
    private final VBox content = new VBox(14);
    private final VBox stats = new VBox();
    private final Label message = new Label();
    private final Button requestsTab = new Button("Requests"), balancesTab = new Button("Balances");
    private ComboBox<String> statusFilter;
    private ComboBox<LeaveType> typeFilter;
    private boolean showingBalances;
    private int balanceYear = LocalDate.now().getYear();
    private Status status;           // null = all
    private Integer typeId;          // null = all

    public LeaveRequestView() {
        root.setStyle("-fx-background-color:-c-page;");
        message.setId("lv-error"); message.setWrapText(true); message.setStyle("-fx-text-fill:-c-bad-ink;-fx-font-weight:bold;"); hideMessage();
        requestsTab.setId("lv-tab-requests"); balancesTab.setId("lv-tab-balances");
        requestsTab.setOnAction(e -> showRequests()); balancesTab.setOnAction(e -> showBalances(balanceYear));
        Label title = new Label("Leave"); title.setStyle("-fx-font-size:22px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        Label crumb = new Label("Employees › Leave"); crumb.setStyle("-fx-text-fill:-c-faint;-fx-font-size:12px;");
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        Button record = new Button("+ Record Leave"); record.setId("lv-record");
        record.setStyle("-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;-fx-pref-height:38px;-fx-padding:0 18;-fx-cursor:hand;");
        record.setOnAction(e -> recordDialog(null).showAndWait());
        HBox top = new HBox(12, new VBox(2, title, crumb), sp, record); top.setAlignment(Pos.CENTER_LEFT); top.setPadding(new Insets(20, 24, 8, 24));
        HBox tabs = new HBox(8, requestsTab, balancesTab); tabs.setPadding(new Insets(0, 24, 0, 24));
        content.setPadding(new Insets(8, 24, 24, 24));
        stats.setPadding(new Insets(4, 24, 0, 24));
        root.getChildren().addAll(top, stats, tabs, content);
        VBox.setVgrow(content, Priority.ALWAYS);
        showRequests();
    }

    public VBox getRoot() { return root; }
    public final String messageText() { return message.isVisible() ? message.getText() : null; }
    public final int rowCount() { return (int) content.getChildren().stream().filter(n -> n.getId() != null && n.getId().startsWith("lv-row-")).count(); }
    public final boolean showingBalances() { return showingBalances; }

    // ── what a person does (also the test API) ───────────────────────────────────────────────────────────────────

    /** @return null when decided, else why not (also shown). */
    public String approve(Leave l) { return done(LeaveService.decide(l.id(), true, null)); }

    public String refuse(Leave l, String reason) { return done(LeaveService.decide(l.id(), false, reason)); }

    private String done(String error) {
        if (error != null) { message.setText(error); message.setManaged(true); message.setVisible(true); return error; }
        hideMessage(); redraw(); return null;
    }

    public void showRequests() { showingBalances = false; redraw(); }
    public void showBalances(int year) { showingBalances = true; balanceYear = year; redraw(); }
    public void filter(Status s, Integer type) { this.status = s; this.typeId = type; showingBalances = false; redraw(); }

    // ── drawing ──────────────────────────────────────────────────────────────────────────────────────────────────

    private void redraw() {
        style(requestsTab, !showingBalances); style(balancesTab, showingBalances);
        stats.getChildren().setAll(statsRow());
        content.getChildren().clear();
        content.getChildren().add(message);
        if (showingBalances) drawBalances(); else drawRequests();
    }

    private HBox statsRow() {
        List<Leave> waiting = LeaveService.list(Status.PENDING, null, null);
        java.util.Set<Integer> away = LeaveService.onLeave(LocalDate.now());
        List<String> names = LeaveService.activeNames(away);
        String who = names.isEmpty() ? "nobody" : String.join(", ", names.stream().limit(3).toList()) + (names.size() > 3 ? " +" + (names.size() - 3) + " more" : "");
        int year = LocalDate.now().getYear();
        HBox row = new HBox(14, stat("lv-stat-waiting", "Waiting for an answer", String.valueOf(waiting.size()), waiting.isEmpty() ? "nothing to decide" : "needs a decision", "-c-warn-ink"),
                stat("lv-stat-today", "On leave today", String.valueOf(away.size()), who, "-c-violet-ink"),
                stat("lv-stat-days", "Approved days in " + year, String.valueOf(LeaveService.approvedDays(year)), "working days (calendar days for types that count them)", "-c-ok-ink"));
        return row;
    }

    private static VBox stat(String id, String caption, String value, String note, String colour) {
        Label c = new Label(caption); c.setStyle("-fx-text-fill:-c-muted;-fx-font-size:12px;");
        Label v = new Label(value); v.setId(id); v.setStyle("-fx-font-size:26px;-fx-font-weight:bold;-fx-text-fill:" + colour + ";");
        Label n = new Label(note); n.setId(id + "-note"); n.setStyle("-fx-text-fill:-c-faint;-fx-font-size:11px;"); n.setWrapText(true);
        VBox b = new VBox(2, c, v, n); b.setPadding(new Insets(14, 18, 14, 18)); b.setPrefWidth(260);
        b.setStyle("-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;");
        return b;
    }

    private void drawRequests() {
        statusFilter = new ComboBox<>(javafx.collections.FXCollections.observableArrayList("All", "Waiting", "Approved", "Refused")); statusFilter.setId("lv-filter-status");
        statusFilter.getSelectionModel().select(status == null ? 0 : status == Status.PENDING ? 1 : status == Status.APPROVED ? 2 : 3);
        statusFilter.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> { int i = b.intValue(); status = i == 1 ? Status.PENDING : i == 2 ? Status.APPROVED : i == 3 ? Status.REJECTED : null; redraw(); });   // the value, not a click
        typeFilter = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(LeaveService.types(false))); typeFilter.setId("lv-filter-type"); typeFilter.setPromptText("All types");
        typeFilter.setConverter(typeConverter());
        if (typeId != null) typeFilter.getItems().stream().filter(t -> t.id() == typeId).findFirst().ifPresent(t -> typeFilter.setValue(t));
        typeFilter.valueProperty().addListener((o, a, b) -> { typeId = b == null ? null : b.id(); redraw(); });
        Button clear = new Button("Clear filters"); clear.setId("lv-filter-clear"); clear.setOnAction(e -> filter(null, null));
        HBox bar = new HBox(10, new Label("Show"), statusFilter, typeFilter, clear); bar.setAlignment(Pos.CENTER_LEFT);
        content.getChildren().add(bar);
        List<Leave> list = LeaveService.list(status, null, typeId);
        if (list.isEmpty()) {
            Label l = new Label(LeaveService.list(null, null, null).isEmpty() ? "No leave has been recorded yet." : "No leave matches these filters.");
            l.setId("lv-empty"); l.setStyle("-fx-text-fill:-c-faint;"); content.getChildren().add(l); return;
        }
        for (Leave l : list) content.getChildren().add(row(l));
    }

    private HBox row(Leave l) {
        Label head = new Label(l.employeeName() + "  ·  " + l.typeName()); head.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-text;");
        String span = l.start().equals(l.end()) ? l.start().format(DAY) : l.start().format(DAY) + " → " + l.end().format(DAY);
        Label meta = new Label(span + "  ·  " + l.days() + (l.days() == 1 ? " day" : " days") + (l.reason() == null ? "" : "  ·  " + l.reason()));
        meta.setStyle("-fx-text-fill:-c-muted;-fx-font-size:11px;"); meta.setWrapText(true); meta.setMinHeight(Region.USE_PREF_SIZE);
        VBox text = new VBox(2, head, meta);
        if (l.status() == Status.REJECTED && l.reviewerNote() != null) { Label why = new Label("Reason: " + l.reviewerNote()); why.setId("lv-reason-" + l.id()); why.setWrapText(true); why.setStyle("-fx-text-fill:-c-text2;-fx-font-size:11px;"); text.getChildren().add(why); }
        else if (l.status() == Status.APPROVED && l.reviewerNote() != null) { Label n = new Label("Note: " + l.reviewerNote()); n.setWrapText(true); n.setStyle("-fx-text-fill:-c-text2;-fx-font-size:11px;"); text.getChildren().add(n); }
        HBox.setHgrow(text, Priority.ALWAYS); text.setMinWidth(0);
        HBox r = new HBox(10, text); r.setAlignment(Pos.CENTER_LEFT); r.setId("lv-row-" + l.id());
        r.setStyle("-fx-background-color:-c-card;-fx-background-radius:8;-fx-padding:10 14;-fx-border-color:-c-line;-fx-border-radius:8;");
        if (l.status() == Status.PENDING) {
            Label st = new Label("Waiting"); st.setId("lv-status-" + l.id()); st.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-warn-ink;"); st.setMinWidth(Region.USE_PREF_SIZE);
            Button ok = new Button("Approve"); ok.setId("lv-approve-" + l.id()); ok.setStyle("-fx-background-color:#0b7a53;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;"); ok.setOnAction(e -> approve(l));
            Button no = new Button("Refuse…"); no.setId("lv-refuse-" + l.id()); no.setStyle("-fx-text-fill:-c-bad-ink;"); no.setOnAction(e -> { hideMessage(); String why = askReason.apply(l); if (why != null) refuse(l, why); });   // a new action starts without the last error
            r.getChildren().addAll(st, ok, no);
        } else {
            boolean ok = l.status() == Status.APPROVED;
            Label st = new Label((ok ? "Approved" : "Refused") + (l.approvedByName() == null ? "" : " by " + l.approvedByName())); st.setId("lv-status-" + l.id());
            st.setStyle("-fx-font-weight:bold;-fx-text-fill:" + (ok ? "-c-ok-ink" : "-c-bad-ink") + ";"); st.setMinWidth(Region.USE_PREF_SIZE);
            r.getChildren().add(st);
        }
        return r;
    }

    private void drawBalances() {
        ComboBox<Integer> year = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(balanceYear - 1, balanceYear, balanceYear + 1)); year.setId("lv-year");
        year.setValue(balanceYear); year.valueProperty().addListener((o, a, b) -> { if (b != null && b != balanceYear) showBalances(b); });
        HBox bar = new HBox(10, new Label("Year"), year); bar.setAlignment(Pos.CENTER_LEFT);
        content.getChildren().add(bar);
        List<LeaveType> limited = LeaveService.types(true).stream().filter(t -> t.daysPerYear() != null).toList();
        if (limited.isEmpty()) {
            Label l = new Label("No leave type has a days-per-year limit yet, so there are no balances. Set one under Settings → Leave Types.");
            l.setId("lv-no-limits"); l.setWrapText(true); l.setStyle("-fx-text-fill:-c-faint;"); content.getChildren().add(l); return;
        }
        List<Balance> all = LeaveService.balances(balanceYear);
        if (all.isEmpty()) { Label l = new Label("There are no active employees."); l.setId("lv-no-people"); l.setStyle("-fx-text-fill:-c-faint;"); content.getChildren().add(l); return; }
        GridPane g = new GridPane(); g.setHgap(18); g.setVgap(8); g.setPadding(new Insets(14)); g.setId("lv-balances");
        g.setStyle("-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;");
        Label h0 = new Label("Employee"); h0.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-muted;"); g.add(h0, 0, 0);
        for (int c = 0; c < limited.size(); c++) { Label h = new Label(limited.get(c).name() + " (" + LeaveService.trim(limited.get(c).daysPerYear()) + ")"); h.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-muted;"); g.add(h, c + 1, 0); }
        java.util.LinkedHashMap<Integer, String> people = new java.util.LinkedHashMap<>();
        for (Balance b : all) people.putIfAbsent(b.employeeId(), b.employeeName());
        int r = 1;
        for (var p : people.entrySet()) {
            Label n = new Label(p.getValue()); n.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-text;"); g.add(n, 0, r);
            for (int c = 0; c < limited.size(); c++) {
                int tid = limited.get(c).id();
                Balance b = all.stream().filter(x -> x.employeeId() == p.getKey() && x.typeId() == tid).findFirst().get();
                Label cell = new Label(balanceText(b)); cell.setId("lv-bal-" + p.getKey() + "-" + tid);
                cell.setStyle("-fx-text-fill:" + (b.remaining() != null && b.remaining() <= 0 ? "-c-bad-ink" : "-c-text") + ";");
                g.add(cell, c + 1, r);
            }
            r++;
        }
        content.getChildren().add(g);
    }

    /** "16 left of 21 (7 waiting)" — what is left after approved and waiting days. */
    public static String balanceText(Balance b) {
        String s = LeaveService.trim(b.remaining()) + " left of " + LeaveService.trim(b.entitled());
        return b.pending() > 0 ? s + " (" + b.pending() + " waiting)" : s;
    }

    // ── recording leave ──────────────────────────────────────────────────────────────────────────────────────────

    /** The form (also usable on its own). Choosing dates shows what the request would come to before it is saved. */
    public static class RecordForm extends VBox {
        private final Runnable onSaved;
        private final ComboBox<Employee> emp = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(
                new EmployeeDAO().findAll().stream().filter(e -> !"inactive".equals(e.getStatus())).toList()));
        private final ComboBox<LeaveType> type = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(LeaveService.types(true)));
        private final DatePicker start = new DatePicker(), end = new DatePicker();
        private final TextArea reason = new TextArea();
        private final Label preview = new Label(), error = new Label();
        private final Button save = new Button("Save request");

        public RecordForm(Runnable onSaved) {
            super(10);
            this.onSaved = onSaved; setPadding(new Insets(16)); setPrefWidth(460);
            emp.setId("lv-emp"); emp.setPromptText("Choose an employee"); emp.setPrefWidth(300);
            emp.setConverter(new StringConverter<>() { @Override public String toString(Employee e) { return e == null ? "" : e.getName(); } @Override public Employee fromString(String s) { return null; } });
            type.setId("lv-type"); type.setPromptText("Choose a leave type"); type.setPrefWidth(300); type.setConverter(typeConverter());
            start.setId("lv-start"); end.setId("lv-end"); com.kaziflow.utils.DateRangePicker.dayFirst(start); com.kaziflow.utils.DateRangePicker.dayFirst(end); reason.setId("lv-reason"); reason.setPromptText("Reason (optional)"); reason.setPrefRowCount(2);
            preview.setId("lv-preview"); preview.setWrapText(true);
            error.setId("lv-form-error"); error.setWrapText(true); error.setStyle("-fx-text-fill:-c-bad-ink;"); error.setManaged(false); error.setVisible(false);
            save.setId("lv-save"); save.setDisable(true); save.setOnAction(e -> save());
            emp.setOnAction(e -> update()); type.setOnAction(e -> update());
            start.valueProperty().addListener((o, a, b) -> { if (end.getValue() == null || (b != null && end.getValue().isBefore(b))) end.setValue(b); update(); });
            end.valueProperty().addListener((o, a, b) -> update());
            getChildren().addAll(new Label("Employee"), emp, new Label("Leave type"), type, new Label("First day"), start, new Label("Last day"), end, new Label("Reason"), reason, preview, error, save);
            update();
        }

        public void choose(Employee e, LeaveType t, LocalDate from, LocalDate to) { emp.setValue(e); type.setValue(t); start.setValue(from); end.setValue(to); update(); }
        public String previewText() { return preview.getText(); }
        public boolean canSave() { return !save.isDisable(); }
        public String errorText() { return error.isVisible() ? error.getText() : null; }

        private void update() {
            error.setVisible(false); error.setManaged(false);
            Employee e = emp.getValue(); LeaveType t = type.getValue();
            if (e == null || t == null || start.getValue() == null || end.getValue() == null) { preview.setText("Choose the employee, the type and the days."); preview.setStyle("-fx-text-fill:-c-faint;"); save.setDisable(true); return; }
            LeaveService.Preview p = LeaveService.preview(e.getId(), t.id(), start.getValue(), end.getValue());
            if (p.problem() != null) { preview.setText(p.problem()); preview.setStyle("-fx-text-fill:-c-bad-ink;"); save.setDisable(true); return; }
            String left = p.remainingAfter() == null ? "no limit for this type" : LeaveService.trim(p.remainingAfter()) + " days left after this";
            preview.setText(p.days() + (p.days() == 1 ? " day" : " days") + " counted  ·  " + left); preview.setStyle("-fx-text-fill:-c-ok-ink;-fx-font-weight:bold;"); save.setDisable(false);
        }

        /** @return the new request's id, or null (then {@link #errorText()} says why). */
        public Integer save() {
            LeaveService.Result r = LeaveService.apply(emp.getValue() == null ? 0 : emp.getValue().getId(), type.getValue() == null ? 0 : type.getValue().id(), start.getValue(), end.getValue(), reason.getText());
            if (!r.ok()) { error.setText(r.error()); error.setManaged(true); error.setVisible(true); return null; }
            if (onSaved != null) onSaved.run();
            return r.id();
        }
    }

    /** The "Record Leave" window; built without being shown so it can be tested. */
    public Dialog<ButtonType> recordDialog(Runnable extra) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Record Leave"); d.setHeaderText("A request that then waits for someone to approve it.");
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        d.getDialogPane().setContent(new RecordForm(() -> { redraw(); if (extra != null) extra.run(); d.close(); }));
        return d;
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────────────────────

    private static StringConverter<LeaveType> typeConverter() {
        return new StringConverter<>() { @Override public String toString(LeaveType t) { return t == null ? "" : t.name() + (t.active() ? "" : " (off)"); } @Override public LeaveType fromString(String s) { return null; } };
    }
    private static void style(Button b, boolean active) {
        b.setStyle(active ? "-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;" : "-fx-background-color:-c-line;-fx-text-fill:-c-text2;-fx-background-radius:8;");
    }
    private void hideMessage() { message.setManaged(false); message.setVisible(false); }
}
