package com.kaziflow.views;

import com.kaziflow.services.AttendanceService;
import com.kaziflow.services.LeaveService;
import com.kaziflow.services.LeaveService.Holiday;
import com.kaziflow.services.LeaveService.LeaveType;
import com.kaziflow.services.PermissionService;
import com.kaziflow.utils.Amounts;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * The setup behind leave and attendance, as data an owner edits: leave types (days a year or no limit, working or calendar days,
 * paid or not), public holidays, the working week, the late cut-off and whether people may approve their own leave. Every rule
 * is in {@link LeaveService} / {@link AttendanceService}; these dialogs only collect and report. Each is built without being shown.
 */
public final class LeaveSetupDialogs {
    private LeaveSetupDialogs() {}

    /** How a deletion is confirmed; replaced by the checks. */
    public static Function<String, Boolean> confirmDelete = msg -> {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, msg, ButtonType.YES, ButtonType.NO); a.setHeaderText(null);
        return a.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
    };

    private static boolean canManage() { return PermissionService.getInstance().canPerform(LeaveService.MANAGE); }
    private static void show(Label l, String s) { l.setText(s == null ? "" : s); l.setManaged(s != null); l.setVisible(s != null); }
    private static Label errorLabel(String id) { Label l = new Label(); l.setId(id); l.setWrapText(true); l.setStyle("-fx-text-fill:#b91c1c;"); l.setManaged(false); l.setVisible(false); return l; }
    private static Button small(String text, String id) { Button b = new Button(text); b.setId(id); return b; }

    // ── leave types ──────────────────────────────────────────────────────────────────────────────────────────────

    public static Dialog<ButtonType> typesDialog() {
        Dialog<ButtonType> d = new Dialog<>(); d.setTitle("Leave Types"); d.setHeaderText("Kinds of leave, and how many days a year each allows.");
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        VBox list = new VBox(6); list.setId("ls-list");
        TextField name = new TextField(); name.setId("ls-name"); name.setPromptText("e.g. Annual");
        TextField days = new TextField(); days.setId("ls-days"); days.setPromptText("Days a year (leave empty for no limit)");
        CheckBox calendar = new CheckBox("Count calendar days (every day, weekends and public holidays included)"); calendar.setId("ls-calendar");
        CheckBox paid = new CheckBox("Paid leave"); paid.setId("ls-paid"); paid.setSelected(true);
        CheckBox active = new CheckBox("In use"); active.setId("ls-active"); active.setSelected(true);
        Label error = errorLabel("ls-error"); Label formTitle = new Label("Add a leave type"); formTitle.setId("ls-form-title"); formTitle.setStyle("-fx-font-weight:bold;");
        Button save = small("Save leave type", "ls-save"), clear = small("Clear", "ls-clear");
        Integer[] editing = {null}; Runnable[] reload = new Runnable[1];
        Runnable reset = () -> { editing[0] = null; formTitle.setText("Add a leave type"); name.clear(); days.clear(); calendar.setSelected(false); paid.setSelected(true); active.setSelected(true); };
        reload[0] = () -> {
            list.getChildren().clear();
            if (!canManage()) { Label l = new Label("You do not have permission to manage leave setup."); l.setId("ls-noperm"); list.getChildren().add(l); return; }
            for (LeaveType t : LeaveService.types(false)) {
                Label n = new Label(t.name()); n.setStyle("-fx-font-weight:bold;");
                Label m = new Label((t.daysPerYear() == null ? "no limit" : LeaveService.trim(t.daysPerYear()) + " days a year") + "  ·  " + (t.calendarDays() ? "calendar days" : "working days") + "  ·  " + (t.paid() ? "paid" : "unpaid") + (t.active() ? "" : "  ·  SWITCHED OFF"));
                m.setStyle("-fx-text-fill:#64748b;-fx-font-size:11px;");
                VBox text = new VBox(2, n, m); HBox.setHgrow(text, Priority.ALWAYS);
                Button edit = small("Edit", "ls-edit-" + t.id());
                edit.setOnAction(e -> { editing[0] = t.id(); formTitle.setText("Edit leave type"); name.setText(t.name()); days.setText(t.daysPerYear() == null ? "" : LeaveService.trim(t.daysPerYear())); calendar.setSelected(t.calendarDays()); paid.setSelected(t.paid()); active.setSelected(t.active()); });
                Button del = small("Delete", "ls-delete-" + t.id()); del.setStyle("-fx-text-fill:#dc2626;");
                del.setOnAction(e -> { if (!confirmDelete.apply("Delete the leave type \"" + t.name() + "\"?")) return; String msg = LeaveService.deleteType(t.id()); show(error, msg); if (msg == null) reload[0].run(); });
                HBox row = new HBox(8, text, edit, del); row.setAlignment(Pos.CENTER_LEFT); row.setId("ls-type-" + t.id());
                row.setStyle("-fx-background-color:#f8fafc;-fx-background-radius:8;-fx-padding:8 10;"); list.getChildren().add(row);
            }
        };
        save.setOnAction(e -> {
            Double dv = null; String txt = days.getText() == null ? "" : days.getText().trim();
            if (!txt.isEmpty()) { dv = Amounts.parse(txt); if (dv == null) { show(error, "Days a year must be a number, or empty for no limit."); return; } }
            String msg = LeaveService.saveType(editing[0], name.getText(), dv, calendar.isSelected(), paid.isSelected(), active.isSelected());
            show(error, msg); if (msg == null) { reset.run(); reload[0].run(); }
        });
        clear.setOnAction(e -> { show(error, null); reset.run(); });
        VBox form = new VBox(6, formTitle, new Label("Name"), name, new Label("Days a year"), days, calendar, paid, active, new HBox(8, save, clear), error);
        VBox box = new VBox(14, list, new Separator(), form); box.setPrefWidth(640); box.setPadding(new Insets(4));
        d.getDialogPane().setContent(box); reload[0].run();
        return d;
    }

    // ── public holidays ──────────────────────────────────────────────────────────────────────────────────────────

    public static Dialog<ButtonType> holidaysDialog() {
        Dialog<ButtonType> d = new Dialog<>(); d.setTitle("Public Holidays"); d.setHeaderText("Days that are not counted as working days of leave.");
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        VBox list = new VBox(6); list.setId("lh-list");
        DatePicker date = new DatePicker(); date.setId("lh-date"); date.setPromptText("Date");
        TextField name = new TextField(); name.setId("lh-name"); name.setPromptText("e.g. Christmas Day");
        CheckBox yearly = new CheckBox("Same date every year (for fixed holidays; tick it off for ones that move, like Easter)"); yearly.setId("lh-yearly");
        Label error = errorLabel("lh-error"); Button add = small("Add holiday", "lh-add");
        Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            list.getChildren().clear();
            if (!canManage()) { Label l = new Label("You do not have permission to manage leave setup."); l.setId("lh-noperm"); list.getChildren().add(l); return; }
            List<Holiday> hs = LeaveService.holidays();
            if (hs.isEmpty()) { Label l = new Label("No holidays listed yet. Weekends are handled by the working week; add public holidays here."); l.setId("lh-none"); l.setWrapText(true); l.setStyle("-fx-text-fill:#94a3b8;"); list.getChildren().add(l); }
            for (Holiday h : hs) {
                Label t = new Label(h.date() + "  ·  " + h.name() + (h.yearly() ? "  (every year)" : "")); HBox.setHgrow(t, Priority.ALWAYS); t.setMaxWidth(Double.MAX_VALUE);
                Button del = small("Delete", "lh-del-" + h.id()); del.setStyle("-fx-text-fill:#dc2626;");
                del.setOnAction(e -> { if (!confirmDelete.apply("Delete " + h.name() + " (" + h.date() + ")?")) return; String msg = LeaveService.deleteHoliday(h.id()); show(error, msg); if (msg == null) reload[0].run(); });
                HBox row = new HBox(8, t, del); row.setAlignment(Pos.CENTER_LEFT); row.setId("lh-row-" + h.id()); row.setStyle("-fx-background-color:#f8fafc;-fx-background-radius:8;-fx-padding:6 10;"); list.getChildren().add(row);
            }
        };
        add.setOnAction(e -> { String msg = LeaveService.addHoliday(date.getValue(), name.getText(), yearly.isSelected()); show(error, msg); if (msg == null) { date.setValue(null); name.clear(); yearly.setSelected(false); reload[0].run(); } });
        VBox box = new VBox(14, list, new Separator(), new VBox(6, new Label("Add a holiday"), date, name, yearly, add, error)); box.setPrefWidth(620); box.setPadding(new Insets(4));
        d.getDialogPane().setContent(box); reload[0].run();
        return d;
    }

    // ── working week, late cut-off, self-approval ────────────────────────────────────────────────────────────────

    public static Dialog<ButtonType> workWeekDialog() {
        Dialog<ButtonType> d = new Dialog<>(); d.setTitle("Working Week & Attendance"); d.setHeaderText("The days the business works, when a check-in counts as late, and who may approve leave.");
        ButtonType saveT = new ButtonType("Save", ButtonBar.ButtonData.OK_DONE); d.getDialogPane().getButtonTypes().addAll(saveT, ButtonType.CANCEL);
        VBox days = new VBox(4); Set<DayOfWeek> current = LeaveService.workDays();
        for (DayOfWeek w : DayOfWeek.values()) { CheckBox c = new CheckBox(w.getDisplayName(TextStyle.FULL, Locale.ENGLISH)); c.setId("ww-" + w.getValue()); c.setSelected(current.contains(w)); days.getChildren().add(c); }
        TextField late = new TextField(AttendanceService.lateAfter().toString()); late.setId("ww-late"); late.setPromptText("HH:mm");
        CheckBox self = new CheckBox("People may approve their own leave (for a one-person business)"); self.setId("ww-self"); self.setSelected(LeaveService.selfApprovalAllowed());
        Label error = errorLabel("ww-error"); Label noperm = new Label("You do not have permission to change this."); noperm.setId("ww-noperm"); noperm.setManaged(!canManage()); noperm.setVisible(!canManage());
        VBox box = new VBox(10, noperm, new Label("Working days"), days, new Label("A check-in after this time is late"), late, self, error); box.setPrefWidth(460); box.setPadding(new Insets(4));
        d.getDialogPane().setContent(box);
        ((Button) d.getDialogPane().lookupButton(saveT)).addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            Set<DayOfWeek> chosen = EnumSet.noneOf(DayOfWeek.class);
            for (DayOfWeek w : DayOfWeek.values()) if (((CheckBox) days.lookup("#ww-" + w.getValue())).isSelected()) chosen.add(w);
            // check EVERYTHING before saving anything, so a mistake in one field never leaves the others half-saved
            String err = null;
            if (!canManage()) err = "You do not have permission to change this.";
            else if (chosen.isEmpty()) err = "Choose at least one working day.";
            else if (AttendanceService.parseHHMM(late.getText()) == null) err = "Enter the late time as hours and minutes, for example 08:30.";
            if (err == null) err = LeaveService.saveWorkDays(chosen);
            if (err == null) err = AttendanceService.saveLateAfter(late.getText());
            if (err == null) err = LeaveService.saveSelfApproval(self.isSelected());
            if (err != null) { show(error, err); ev.consume(); }
        });
        return d;
    }
}
