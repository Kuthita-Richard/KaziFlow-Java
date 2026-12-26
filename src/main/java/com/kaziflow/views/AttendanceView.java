package com.kaziflow.views;

import com.kaziflow.dao.EmployeeDAO;
import com.kaziflow.models.Employee;
import com.kaziflow.services.AttendanceService;
import com.kaziflow.services.AttendanceService.MarkResult;
import com.kaziflow.services.AttendanceService.Row;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

/**
 * Attendance for one day. The rules (a day with no record is "not recorded", never "absent"; "on leave" must be backed by approved
 * leave; no future days; no invented times; the late cut-off is a setting) live in {@link AttendanceService}; this screen asks and reports.
 * Everything a person does is also a public method and every control has an id, so the checks drive what a click drives.
 */
public class AttendanceView {
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    /** Asks before marking everyone present; replaced by the checks. */
    public Function<String, Boolean> confirmMarkAll = msg -> {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, msg, ButtonType.OK, ButtonType.CANCEL); a.setHeaderText("Mark everyone present?");
        return a.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    };

    private final VBox root = new VBox();
    private final VBox content = new VBox(8);
    private final HBox stats = new HBox(14);
    private final Label message = new Label(), info = new Label();
    private DatePicker datePicker;
    private ComboBox<String> deptFilter;
    private LocalDate date = LocalDate.now();
    private String dept;   // null = all

    public AttendanceView() {
        root.setStyle("-fx-background-color:-c-page;");
        Label title = new Label("Attendance"); title.setStyle("-fx-font-size:22px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        Label crumb = new Label("Employees › Attendance"); crumb.setStyle("-fx-text-fill:-c-faint;-fx-font-size:12px;");
        datePicker = new DatePicker(date); datePicker.setId("at-date"); com.kaziflow.utils.DateRangePicker.dayFirst(datePicker);
        datePicker.setDayCellFactory(p -> new DateCell() { @Override public void updateItem(LocalDate d, boolean empty) { super.updateItem(d, empty); setDisable(empty || d.isAfter(LocalDate.now())); } });
        datePicker.valueProperty().addListener((o, a, b) -> { if (b != null && !b.equals(date)) selectDate(b); });
        Button mark = new Button("✓ Mark Everyone Present"); mark.setId("at-markall"); mark.setOnAction(e -> markAll());
        mark.setStyle("-fx-background-color:-c-card;-fx-text-fill:-c-ok-ink;-fx-font-weight:bold;-fx-background-radius:8;-fx-border-color:#0f766e;-fx-border-radius:8;-fx-pref-height:38px;-fx-padding:0 14;-fx-cursor:hand;");
        Button rec = new Button("+ Record Attendance"); rec.setId("at-record"); rec.setOnAction(e -> recordDialog(null).showAndWait());
        rec.setStyle("-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;-fx-pref-height:38px;-fx-padding:0 18;-fx-cursor:hand;");
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(12, new VBox(2, title, crumb), sp, new Label("Day"), datePicker, mark, rec); top.setAlignment(Pos.CENTER_LEFT); top.setPadding(new Insets(20, 24, 8, 24));
        stats.setPadding(new Insets(4, 24, 0, 24));
        message.setId("at-error"); message.setWrapText(true); message.setStyle("-fx-text-fill:-c-bad-ink;-fx-font-weight:bold;"); message.setManaged(false); message.setVisible(false);
        info.setId("at-info"); info.setWrapText(true); info.setStyle("-fx-text-fill:-c-ok-ink;-fx-font-weight:bold;"); info.setManaged(false); info.setVisible(false);
        content.setPadding(new Insets(8, 24, 24, 24));
        root.getChildren().addAll(top, stats, content);
        redraw();
    }

    public VBox getRoot() { return root; }
    public final String messageText() { return message.isVisible() ? message.getText() : null; }
    public final String infoText() { return info.isVisible() ? info.getText() : null; }
    public final int rowCount() { return (int) content.getChildren().stream().filter(n -> n.getId() != null && n.getId().startsWith("at-row-")).count(); }
    public final LocalDate date() { return date; }

    // ── what a person does (also the test API) ───────────────────────────────────────────────────────────────────

    public void selectDate(LocalDate d) { date = d; if (!d.equals(datePicker.getValue())) datePicker.setValue(d); say(null); tell(null); redraw(); }
    public void filterDepartment(String name) { dept = name; redraw(); }

    /** Asks first, saying exactly what will happen; @return the result, or null when the person said no. */
    public MarkResult markAll() {
        List<Row> rows = AttendanceService.dayReport(date);
        long open = rows.stream().filter(r -> !r.recorded()).count(), leave = rows.stream().filter(r -> !r.recorded() && r.onApprovedLeave()).count();
        if (open == 0) { tell("Everyone is already recorded for " + date + "."); return null; }
        String msg = "This records " + (open - leave) + (open - leave == 1 ? " person" : " people") + " as present for " + date + (leave > 0 ? " and " + leave + " as on approved leave" : "")
                + ". No check-in or check-out times are made up: add them for each person if you know them. Anyone already recorded is left as they are.";
        if (!confirmMarkAll.apply(msg)) return null;
        MarkResult r = AttendanceService.markAllPresent(date);
        if (r.error() != null) { say(r.error()); return r; }
        say(null); tell("Marked " + r.marked() + " present" + (r.onLeave() > 0 ? ", " + r.onLeave() + " on leave" : "") + "; " + r.alreadyRecorded() + " were already recorded."); redraw();
        return r;
    }

    /** @return null when done, else why not (also shown). */
    public String checkOut(Row r, LocalTime time) {
        String err = AttendanceService.checkOut(r.employeeId(), date, time);
        if (err != null) { say(err); return err; }
        say(null); redraw(); return null;
    }

    // ── drawing ──────────────────────────────────────────────────────────────────────────────────────────────────

    private void redraw() {
        List<Row> all = AttendanceService.dayReport(date);
        java.util.Map<String, Integer> c = AttendanceService.counts(date);
        stats.getChildren().setAll(stat("at-stat-present", "Present", c.get("present"), "recorded present", "-c-ok-ink"),
                stat("at-stat-late", "Late", c.get("late"), "checked in after " + AttendanceService.lateAfter().format(HHMM), "-c-warn-ink"),
                stat("at-stat-absent", "Absent", c.get("absent"), "recorded absent", "-c-bad-ink"),
                stat("at-stat-leave", "On leave", c.get("on-leave"), "from approved leave", "-c-violet-ink"),
                stat("at-stat-unrecorded", "Not recorded", c.get("not-recorded"), "nothing entered for this day", "-c-muted"));
        content.getChildren().clear();
        content.getChildren().addAll(message, info);
        List<String> depts = all.stream().map(Row::department).filter(d -> d != null && !d.isBlank()).distinct().sorted().toList();
        deptFilter = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(depts)); deptFilter.setId("at-dept"); deptFilter.setPromptText("All departments");
        if (dept != null) deptFilter.setValue(dept);
        deptFilter.setOnAction(e -> { dept = deptFilter.getValue(); redraw(); });
        Button clear = new Button("All departments"); clear.setId("at-dept-clear"); clear.setOnAction(e -> filterDepartment(null));
        if (!depts.isEmpty()) content.getChildren().add(new HBox(10, deptFilter, clear));
        List<Row> rows = all.stream().filter(r -> dept == null || dept.equals(r.department())).toList();
        if (rows.isEmpty()) {
            Label l = new Label(all.isEmpty() ? "There are no active employees." : "Nobody in that department."); l.setId("at-empty"); l.setStyle("-fx-text-fill:-c-faint;"); content.getChildren().add(l); return;
        }
        for (Row r : rows) content.getChildren().add(row(r));
    }

    private static VBox stat(String id, String caption, int value, String note, String colour) {
        Label c = new Label(caption); c.setStyle("-fx-text-fill:-c-muted;-fx-font-size:12px;");
        Label v = new Label(String.valueOf(value)); v.setId(id); v.setStyle("-fx-font-size:24px;-fx-font-weight:bold;-fx-text-fill:" + colour + ";");
        Label n = new Label(note); n.setStyle("-fx-text-fill:-c-faint;-fx-font-size:11px;");
        VBox b = new VBox(2, c, v, n); b.setPadding(new Insets(12, 16, 12, 16)); b.setPrefWidth(190);
        b.setStyle("-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;");
        return b;
    }

    private HBox row(Row r) {
        Label name = new Label(r.employeeName()); name.setStyle("-fx-font-weight:bold;-fx-text-fill:-c-text;");
        Label dep = new Label(r.department() == null ? "" : r.department()); dep.setStyle("-fx-text-fill:-c-faint;-fx-font-size:11px;");
        VBox who = new VBox(2, name, dep); who.setPrefWidth(220); who.setMinWidth(160);
        String eff = r.effective();
        Label st = new Label(label(r)); st.setId("at-status-" + r.employeeId()); st.setMinWidth(170); st.setPrefWidth(170);   // fixed, so in/out line up whatever the status says st.setStyle("-fx-font-weight:bold;-fx-text-fill:" + colour(eff) + ";");
        Label in = new Label(r.checkIn() == null ? "—" : r.checkIn().format(HHMM)), out = new Label(r.checkOut() == null ? "—" : r.checkOut().format(HHMM));
        in.setId("at-in-" + r.employeeId()); out.setId("at-out-" + r.employeeId()); in.setMinWidth(50); out.setMinWidth(50);
        Label hrs = new Label(hours(r)); hrs.setId("at-hours-" + r.employeeId()); hrs.setMinWidth(70); hrs.setStyle("-fx-text-fill:-c-muted;");
        Label note = new Label(r.notes() == null ? "" : r.notes()); note.setStyle("-fx-text-fill:-c-muted;-fx-font-size:11px;"); HBox.setHgrow(note, Priority.ALWAYS); note.setMaxWidth(Double.MAX_VALUE);
        HBox box = new HBox(12, who, st, new Label("in"), in, new Label("out"), out, hrs, note); box.setAlignment(Pos.CENTER_LEFT); box.setId("at-row-" + r.employeeId());
        box.setStyle("-fx-background-color:-c-card;-fx-background-radius:8;-fx-padding:8 14;-fx-border-color:-c-line;-fx-border-radius:8;");
        Button edit = new Button(r.recorded() ? "Edit" : "Record"); edit.setId("at-edit-" + r.employeeId()); edit.setOnAction(e -> recordDialog(r).showAndWait());
        box.getChildren().add(edit);
        if (r.recorded() && r.checkIn() != null && r.checkOut() == null && ("present".equals(r.status()) || "late".equals(r.status()))) {
            Button co = new Button("Check out"); co.setId("at-checkout-" + r.employeeId());
            co.setOnAction(e -> { TextInputDialog d = new TextInputDialog(); d.setTitle("Check out"); d.setHeaderText(r.employeeName()); d.setContentText("Time (HH:mm):");
                d.showAndWait().ifPresent(s -> { LocalTime t = parseTime(s); if (t == null) say("Enter the time as hours and minutes, for example 17:30."); else checkOut(r, t); }); });
            box.getChildren().add(co);
        }
        return box;
    }

    static String label(Row r) {
        String e = r.effective();
        if (e == null) return "Not recorded";
        switch (e) { case "present": return "Present"; case "late": return "Late"; case "absent": return "Absent"; default: return r.recorded() ? "On leave" : "On leave (approved)"; }
    }
    private static String colour(String e) { return e == null ? "-c-faint" : e.equals("present") ? "-c-ok-ink" : e.equals("late") ? "-c-warn-ink" : e.equals("absent") ? "-c-bad-ink" : "-c-violet-ink"; }

    /** Hours between check-in and check-out, only when BOTH were entered. */
    static String hours(Row r) {
        if (r.checkIn() == null || r.checkOut() == null || !r.checkOut().isAfter(r.checkIn())) return "—";
        Duration d = Duration.between(r.checkIn(), r.checkOut());
        return d.toHours() + "h " + String.format("%02d", d.toMinutesPart()) + "m";
    }

    static LocalTime parseTime(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalTime.parse(s.trim().length() == 4 ? "0" + s.trim() : s.trim(), HHMM); } catch (Exception e) { return null; }
    }

    // ── the record form ──────────────────────────────────────────────────────────────────────────────────────────

    /** Record or correct one person's day. Times start EMPTY (nothing is pre-filled), and typing a check-in suggests present or late from the cut-off. */
    public static class RecordForm extends VBox {
        private final Runnable onSaved;
        private final ComboBox<Employee> emp = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(
                new EmployeeDAO().findAll().stream().filter(e -> !"inactive".equals(e.getStatus())).toList()));
        private final DatePicker date = new DatePicker(LocalDate.now());
        private final ComboBox<String> status = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(AttendanceService.STATUSES));
        private final TextField in = new TextField(), out = new TextField();
        private final TextArea notes = new TextArea();
        private final Label error = new Label();
        private final Button save = new Button("Save");

        public RecordForm(Runnable onSaved) {
            super(10);
            this.onSaved = onSaved; setPadding(new Insets(16)); setPrefWidth(420);
            emp.setId("at-emp"); emp.setPrefWidth(300); emp.setPromptText("Choose an employee");
            emp.setConverter(new StringConverter<>() { @Override public String toString(Employee e) { return e == null ? "" : e.getName(); } @Override public Employee fromString(String s) { return null; } });
            date.setId("at-fdate"); com.kaziflow.utils.DateRangePicker.dayFirst(date); date.setDayCellFactory(p -> new DateCell() { @Override public void updateItem(LocalDate d, boolean empty) { super.updateItem(d, empty); setDisable(empty || d.isAfter(LocalDate.now())); } });
            status.setId("at-fstatus"); status.setPromptText("Choose a status");
            in.setId("at-in"); in.setPromptText("Check-in, e.g. 08:05 (leave empty if not known)"); out.setId("at-out"); out.setPromptText("Check-out, e.g. 17:30 (leave empty if not known)");
            notes.setId("at-notes"); notes.setPromptText("Notes"); notes.setPrefRowCount(2);
            error.setId("at-form-error"); error.setWrapText(true); error.setStyle("-fx-text-fill:-c-bad-ink;"); error.setManaged(false); error.setVisible(false);
            save.setId("at-save"); save.setOnAction(e -> save());
            in.textProperty().addListener((o, a, b) -> suggest());
            getChildren().addAll(new Label("Employee"), emp, new Label("Day"), date, new Label("Status"), status, new Label("Check-in"), in, new Label("Check-out"), out, new Label("Notes"), notes, error, save);
        }

        public void fill(Row r) {
            emp.getItems().stream().filter(e -> e.getId() == r.employeeId()).findFirst().ifPresent(emp::setValue);
            date.setValue(r.date()); status.setValue(r.status());
            in.setText(r.checkIn() == null ? "" : r.checkIn().format(HHMM)); out.setText(r.checkOut() == null ? "" : r.checkOut().format(HHMM)); notes.setText(r.notes() == null ? "" : r.notes());
        }
        public void fill(Employee e, LocalDate d, String st, String checkIn, String checkOut, String note) {
            emp.setValue(e); date.setValue(d); status.setValue(st); in.setText(checkIn); out.setText(checkOut); notes.setText(note);
        }
        public String statusValue() { return status.getValue(); }
        public String inText() { return in.getText(); }
        public String outText() { return out.getText(); }
        public String errorText() { return error.isVisible() ? error.getText() : null; }

        /** A typed check-in suggests present or late (only while the status is empty, present or late). */
        private void suggest() {
            LocalTime t = parseTime(in.getText());
            if (t == null) return;
            String cur = status.getValue();
            if (cur == null || cur.equals("present") || cur.equals("late")) status.setValue(AttendanceService.statusForCheckIn(t));
        }

        /** @return null when saved, else why not (also shown). */
        public String save() {
            String err = null;
            LocalTime tin = null, tout = null;
            if (in.getText() != null && !in.getText().isBlank()) { tin = parseTime(in.getText()); if (tin == null) err = "Enter the check-in time as hours and minutes, for example 08:05."; }
            if (err == null && out.getText() != null && !out.getText().isBlank()) { tout = parseTime(out.getText()); if (tout == null) err = "Enter the check-out time as hours and minutes, for example 17:30."; }
            if (err == null) err = AttendanceService.record(emp.getValue() == null ? 0 : emp.getValue().getId(), date.getValue(), status.getValue(), tin, tout, notes.getText());
            if (err != null) { error.setText(err); error.setManaged(true); error.setVisible(true); return err; }
            error.setVisible(false); error.setManaged(false);
            if (onSaved != null) onSaved.run();
            return null;
        }
    }

    /** The "Record Attendance" window (prefilled when correcting a row); built without being shown so it can be tested. */
    public Dialog<ButtonType> recordDialog(Row existing) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Record Attendance"); d.setHeaderText(existing == null ? "Record a person's day." : existing.employeeName() + " · " + date);
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        RecordForm f = new RecordForm(() -> { redraw(); d.close(); });
        if (existing != null) f.fill(existing);
        else f.date.setValue(date);
        d.getDialogPane().setContent(f);
        return d;
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────────────────────

    private void say(String s) { message.setText(s == null ? "" : s); message.setManaged(s != null); message.setVisible(s != null); }
    private void tell(String s) { info.setText(s == null ? "" : s); info.setManaged(s != null); info.setVisible(s != null); }
}
