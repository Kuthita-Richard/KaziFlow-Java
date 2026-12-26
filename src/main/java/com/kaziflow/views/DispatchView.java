package com.kaziflow.views;

import com.kaziflow.dao.EmployeeDAO;
import com.kaziflow.models.Employee;
import com.kaziflow.services.DispatchService;
import com.kaziflow.services.DispatchService.Status;
import com.kaziflow.services.DispatchService.Task;
import com.kaziflow.services.DispatchService.TaskType;
import com.kaziflow.utils.DbTime;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The front desk's side of dispatch: the task board, task types and worker phones. Every rule lives in
 * {@link DispatchService}; this screen asks and reports. Controls have ids and actions are public so checks drive them.
 */
public class DispatchView {
    private static final String CARD = "-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;-fx-padding:12 16;";
    private static final String PRIMARY = "-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;-fx-padding:8 16;-fx-cursor:hand;";

    /** Asks for the reason of a cancellation; null = keep the task. Replaced by the checks. */
    public Function<Task, String> askReason = t -> {
        TextInputDialog d = new TextInputDialog();
        d.setTitle("Cancel task");
        d.setHeaderText("Why is " + t.number() + " cancelled?");
        d.setContentText("Reason:");
        return d.showAndWait().orElse(null);
    };
    /** Confirms a removal. Replaced by the checks. */
    public Predicate<String> confirm = q -> new Alert(Alert.AlertType.CONFIRMATION, q, ButtonType.OK, ButtonType.CANCEL)
            .showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;

    private final VBox root = new VBox(12);
    private final VBox content = new VBox(10);
    private final Label message = new Label();
    private Status filter;   // null = all
    private Runnable current = this::showBoard;

    public DispatchView() {
        DispatchService.ensureTables();
        root.setPadding(new Insets(16));
        root.setStyle("-fx-background-color:-c-page;");
        message.setId("dp-message");
        message.setWrapText(true);
        HBox nav = new HBox(8, button("dp-tab-board", "Tasks", e -> showBoard()), button("dp-tab-types", "Task types", e -> showTypes()),
                button("dp-tab-phones", "Worker phones", e -> showPhones()));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background:-c-page;-fx-background-color:transparent;");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        root.getChildren().addAll(nav, message, scroll);
        showBoard();
    }

    public VBox getRoot() { return root; }
    public String messageText() { return message.isVisible() ? message.getText() : null; }
    public long rowCount() { return content.getChildren().stream().filter(n -> n.getId() != null && n.getId().startsWith("dp-row-")).count(); }

    private static Button button(String id, String text, javafx.event.EventHandler<javafx.event.ActionEvent> action) {
        Button b = new Button(text);
        b.setId(id);
        b.setOnAction(action);
        b.setMinWidth(Region.USE_PREF_SIZE);
        return b;
    }

    private static Label muted(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setStyle("-fx-text-fill:-c-muted;-fx-font-size:12px;");
        return l;
    }

    private void select(String id) {
        for (javafx.scene.Node n : ((HBox) root.getChildren().get(0)).getChildren())
            n.setStyle(n.getId().equals(id) ? "-fx-background-color:-c-primary-soft;-fx-text-fill:-c-primary-ink;-fx-font-weight:bold;" : "");
    }

    private void say(String error, String success) {
        String text = error != null ? error : success;
        message.setText(text == null ? "" : text);
        message.setStyle("-fx-font-weight:bold;-fx-text-fill:" + (error != null ? "-c-bad-ink" : "-c-ok-ink") + ";");
        message.setVisible(text != null);
        message.setManaged(text != null);
    }

    private static HBox row(String id, Region left, javafx.scene.Node... actions) {
        HBox r = new HBox(8, left);
        r.setId(id);
        r.setAlignment(Pos.CENTER_LEFT);
        r.setStyle(CARD);
        HBox.setHgrow(left, Priority.ALWAYS);
        r.getChildren().addAll(actions);
        return r;
    }

    // ── tasks ───────────────────────────────────────────────────────────────
    public void showBoard() {
        current = this::showBoard;
        if (!root.getChildren().isEmpty()) select("dp-tab-board");
        say(null, null);
        ComboBox<String> status = new ComboBox<>();
        status.setId("dp-filter");
        status.getItems().add("All tasks");
        for (Status s : Status.values()) status.getItems().add(pretty(s));
        status.getSelectionModel().select(filter == null ? 0 : filter.ordinal() + 1);
        status.setOnAction(e -> {
            int i = status.getSelectionModel().getSelectedIndex();
            filterBy(i <= 0 ? null : Status.values()[i - 1]);
        });
        Button add = button("dp-new", "+ New task", e -> newTaskDialog().showAndWait());
        add.setStyle(PRIMARY);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        content.getChildren().setAll(new HBox(8, status, button("dp-refresh", "Refresh", e -> showBoard()), gap, add));
        if (DispatchService.types(true).isEmpty()) content.getChildren().add(muted("Start on the Task types tab: add the kinds of job you give out, such as deliveries or repairs."));
        List<Task> tasks = DispatchService.list(filter, null);
        if (tasks.isEmpty()) content.getChildren().add(muted(filter == null ? "No tasks yet." : "No tasks with this status."));
        for (Task t : tasks) content.getChildren().add(taskRow(t));
    }

    public void filterBy(Status s) { filter = s; showBoard(); }

    private static String pretty(Status s) {
        String d = s.db().replace('_', ' ');
        return Character.toUpperCase(d.charAt(0)) + d.substring(1);
    }

    private HBox taskRow(Task t) {
        Label head = new Label(t.number() + "  ·  " + t.title() + (t.priority().equals("urgent") ? "  ·  URGENT" : ""));
        head.setStyle("-fx-font-weight:bold;-fx-font-size:14px;-fx-text-fill:" + (t.priority().equals("urgent") ? "-c-bad-ink" : "-c-text") + ";");
        head.setWrapText(true);
        String where = java.util.stream.Stream.of(t.customerName(), t.customerPhone(), t.address())
                .filter(v -> v != null && !v.isBlank()).collect(java.util.stream.Collectors.joining(", "));
        VBox info = new VBox(2, head, muted(t.typeName() + " · " + pretty(t.status()) + " · " + t.assignedToName()
                + (t.dueAtUtc() == null ? "" : " · due " + DbTime.fromUtc(t.dueAtUtc()).toLocalDate())));
        if (!where.isEmpty()) info.getChildren().add(muted(where));
        if (t.reason() != null) info.getChildren().add(muted("Reason: " + t.reason()));
        HBox r = row("dp-row-" + t.id(), info, button("dp-view-" + t.id(), "Details", e -> detailsDialog(t).showAndWait()));
        if (t.status() != Status.COMPLETED && t.status() != Status.CANCELLED) {
            r.getChildren().addAll(button("dp-reassign-" + t.id(), "Reassign", e -> reassignDialog(t).showAndWait()),
                    button("dp-cancel-" + t.id(), "Cancel", e -> cancel(t)));
        }
        return r;
    }

    public void cancel(Task t) {
        String reason = askReason.apply(t);
        if (reason == null) return;
        String error = DispatchService.cancel(t.id(), reason);
        showBoard();
        say(error, t.number() + " cancelled.");
    }

    private static ComboBox<Employee> workerBox(String id) {
        ComboBox<Employee> box = new ComboBox<>();
        box.setId(id);
        new EmployeeDAO().findAll().stream().filter(e -> !"inactive".equalsIgnoreCase(e.getStatus())).forEach(box.getItems()::add);
        box.setConverter(new StringConverter<>() {
            public String toString(Employee e) { return e == null ? "" : e.getName(); }
            public Employee fromString(String s) { return null; }
        });
        box.setPromptText(box.getItems().isEmpty() ? "Add employees first" : "Choose a worker");
        box.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    /** A dialog whose OK button stays open while the action returns an error. */
    private Dialog<ButtonType> form(String title, String ok, javafx.scene.Node body, java.util.function.Supplier<String> action, String success) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(title);
        d.setResizable(true);
        Label error = new Label();
        error.setId("dp-form-error");
        error.setWrapText(true);
        error.setStyle("-fx-text-fill:-c-bad-ink;-fx-font-weight:bold;");
        VBox box = new VBox(10, body, error);
        box.setPrefWidth(460);
        d.getDialogPane().setContent(box);
        ButtonType go = new ButtonType(ok, ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(go, ButtonType.CANCEL);
        d.getDialogPane().lookupButton(go).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            String problem = action.get();
            if (problem != null) { error.setText(problem); e.consume(); return; }
            current.run();
            say(null, success);
        });
        return d;
    }

    private static GridPane grid(Object... labelThenField) {
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        for (int i = 0; i < labelThenField.length; i += 2) {
            Label l = new Label((String) labelThenField[i]);
            l.setMinWidth(Region.USE_PREF_SIZE);
            javafx.scene.Node field = (javafx.scene.Node) labelThenField[i + 1];
            GridPane.setHgrow(field, Priority.ALWAYS);
            g.addRow(i / 2, l, field);
        }
        return g;
    }

    private static TextField field(String id) { TextField f = new TextField(); f.setId(id); return f; }

    public Dialog<ButtonType> newTaskDialog() {
        ComboBox<TaskType> type = new ComboBox<>();
        type.setId("dp-type");
        type.getItems().setAll(DispatchService.types(true));
        type.setConverter(new StringConverter<>() {
            public String toString(TaskType t) { return t == null ? "" : t.name(); }
            public TaskType fromString(String s) { return null; }
        });
        type.getSelectionModel().selectFirst();
        type.setMaxWidth(Double.MAX_VALUE);
        type.setPromptText(type.getItems().isEmpty() ? "Add a task type first" : "Choose a type");
        ComboBox<Employee> worker = workerBox("dp-worker");
        TextField title = field("dp-title"), customer = field("dp-customer"), phone = field("dp-phone"), address = field("dp-address"), details = field("dp-details");
        DatePicker due = new DatePicker();
        due.setId("dp-due");
        CheckBox urgent = new CheckBox("Urgent");
        urgent.setId("dp-urgent");
        return form("New task", "Assign", grid("Type", type, "What to do", title, "Worker", worker, "Customer", customer, "Phone", phone,
                "Address", address, "Notes", details, "Due", due, "", urgent), () -> {
            if (type.getItems().isEmpty()) return "There are no task types yet. Add one on the Task types tab.";
            if (type.getValue() == null) return "Choose a task type.";
            if (worker.getValue() == null) return "Choose a worker.";
            LocalDate day = due.getValue();
            DispatchService.Result r = DispatchService.create(type.getValue().id(), title.getText(), details.getText(), customer.getText(),
                    phone.getText(), address.getText(), null, null, worker.getValue().getId(), urgent.isSelected() ? "urgent" : "normal",
                    day == null ? null : DbTime.toUtcText(day.atTime(23, 59, 59)));
            return r.error();
        }, "Task assigned.");
    }

    public Dialog<ButtonType> reassignDialog(Task t) {
        ComboBox<Employee> worker = workerBox("dp-new-worker");
        return form("Reassign " + t.number(), "Reassign", grid("Now with", new Label(t.assignedToName()), "Give to", worker),
                () -> worker.getValue() == null ? "Choose a worker." : DispatchService.reassign(t.id(), worker.getValue().getId()), t.number() + " reassigned.");
    }

    /** What happened to the task, and the proof the worker sent. */
    public Dialog<ButtonType> detailsDialog(Task listed) {
        Task t = DispatchService.byId(listed.id());
        VBox box = new VBox(6, new Label(t.number() + " · " + t.title()), muted(t.typeName() + " · " + pretty(t.status()) + " · " + t.assignedToName()));
        if (t.details() != null) box.getChildren().add(muted(t.details()));
        for (DispatchService.Event e : DispatchService.events(t.id()))
            box.getChildren().add(muted(DbTime.display(e.atUtc()) + "  " + e.action() + (e.note() == null ? "" : " (" + e.note() + ")")));
        if (t.recipientName() != null) box.getChildren().add(new Label("Received by: " + t.recipientName()));
        if (t.completionNote() != null) box.getChildren().add(muted("Worker's note: " + t.completionNote()));
        byte[] png = t.hasSignature() ? DispatchService.signature(t.id()) : null;
        if (png != null) {
            ImageView signature = new ImageView(new Image(new ByteArrayInputStream(png)));
            signature.setId("dp-signature");
            signature.setPreserveRatio(true);
            signature.setFitWidth(380);
            box.getChildren().addAll(new Label("Signature"), signature);
        }
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(t.number());
        d.setResizable(true);
        box.setPrefWidth(460);
        ScrollPane scroll = new ScrollPane(box);
        scroll.setPrefViewportHeight(360);
        d.getDialogPane().setContent(scroll);
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        return d;
    }

    // ── task types ──────────────────────────────────────────────────────────
    public void showTypes() {
        current = this::showTypes;
        if (!root.getChildren().isEmpty()) select("dp-tab-types");
        say(null, null);
        Button add = button("dp-type-new", "+ New type", e -> typeDialog(null).showAndWait());
        add.setStyle(PRIMARY);
        content.getChildren().setAll(add);
        for (TaskType t : DispatchService.types(false)) {
            VBox info = new VBox(2, new Label(t.name()), muted((t.requiresSignature() ? "Needs a signature" : "No signature") + (t.active() ? "" : " · switched off")));
            content.getChildren().add(row("dp-row-type-" + t.id(), info,
                    button("dp-type-edit-" + t.id(), "Edit", e -> typeDialog(t).showAndWait()),
                    button("dp-type-delete-" + t.id(), "Delete", e -> {
                        if (!confirm.test("Delete the task type \"" + t.name() + "\"?")) return;
                        String error = DispatchService.deleteType(t.id());
                        showTypes();
                        say(error, "Task type deleted.");
                    })));
        }
    }

    public Dialog<ButtonType> typeDialog(TaskType t) {
        TextField name = field("dp-type-name");
        CheckBox signature = new CheckBox("The customer must sign");
        signature.setId("dp-type-signature");
        CheckBox active = new CheckBox("In use");
        active.setId("dp-type-active");
        name.setText(t == null ? "" : t.name());
        signature.setSelected(t == null || t.requiresSignature());
        active.setSelected(t == null || t.active());
        return form(t == null ? "New task type" : "Edit task type", "Save", grid("Name", name, "", signature, "", active),
                () -> DispatchService.saveType(t == null ? null : t.id(), name.getText(), signature.isSelected(), active.isSelected()), "Task type saved.");
    }

    // ── worker phones ───────────────────────────────────────────────────────
    public void showPhones() {
        current = this::showPhones;
        if (!root.getChildren().isEmpty()) select("dp-tab-phones");
        say(null, null);
        ComboBox<Employee> worker = workerBox("dp-pair-worker");
        Label code = new Label();
        code.setId("dp-code");
        code.setStyle("-fx-font-size:28px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        Button make = button("dp-pair", "Make pairing code", e -> {
            if (worker.getValue() == null) { say("Choose a worker.", null); return; }
            String[] error = new String[1];
            String made = DispatchService.createPairingCode(worker.getValue().getId(), error);
            code.setText(made == null ? "" : made);
            say(error[0], "Code for " + worker.getValue().getName() + ". It works once, for " + DispatchService.PAIR_CODE_MINUTES + " minutes.");
        });
        content.getChildren().setAll(muted("Phones cannot connect yet: the phone gateway and the worker app are not built."),
                new HBox(8, worker, make), code);
        List<DispatchService.Device> devices = DispatchService.devices();
        if (devices.isEmpty()) content.getChildren().add(muted("No phones paired."));
        for (DispatchService.Device d : devices) {
            VBox info = new VBox(2, new Label(d.employeeName() + " · " + d.deviceName()), muted("Paired " + DbTime.display(d.pairedAtUtc())
                    + (d.lastSeenAtUtc() == null ? "" : " · last seen " + DbTime.display(d.lastSeenAtUtc()))
                    + (d.active() ? "" : " · removed " + DbTime.display(d.revokedAtUtc()))));
            HBox r = row("dp-row-device-" + d.id(), info);
            if (d.active()) r.getChildren().add(button("dp-revoke-" + d.id(), "Remove", e -> {
                if (!confirm.test("Remove " + d.employeeName() + "'s phone \"" + d.deviceName() + "\"?")) return;
                String error = DispatchService.revokeDevice(d.id());
                showPhones();
                say(error, "Phone removed.");
            }));
            content.getChildren().add(r);
        }
        Optional.ofNullable(worker.getItems().isEmpty() ? "Add employees first." : null).ifPresent(m -> say(m, null));
    }
}
