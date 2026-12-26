package com.kaziflow.views;

import com.kaziflow.services.Attachments;
import com.kaziflow.services.Attachments.Info;
import com.kaziflow.services.Attachments.Target;
import com.kaziflow.utils.DbTime;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

/**
 * AttachmentsPanel — the ONE place a screen shows and manages the files kept with a record. Give it a {@link Target} and a
 * record id; everything else (permissions, size and type limits, duplicates, audit) is {@link Attachments}' job, so the
 * panel only asks and reports. A person who may not read the module sees a message instead of a list; buttons the person
 * may not use are not shown.
 *
 * <p>Every action is a package-visible method ({@link #attach}, {@link #open}, {@link #saveCopy}, {@link #remove}) and every
 * button has an id, so the checks drive the same code a click does.
 */
public class AttachmentsPanel extends VBox {

    private final Target target;
    private final int entityId;
    private final VBox rows = new VBox(6);
    private final Label message = new Label();
    private final Label summary = new Label();
    private final Button addBtn = new Button("+ Attach file…");
    /** How a file is chosen / where a copy goes / whether a delete is confirmed. Replaced by the checks. */
    public Function<Window, File> pickFile = w -> { FileChooser fc = new FileChooser(); fc.setTitle("Attach a file"); return fc.showOpenDialog(w); };
    public Function<Info, File> pickSaveLocation = i -> { FileChooser fc = new FileChooser(); fc.setTitle("Save a copy"); fc.setInitialFileName(i.fileName()); return fc.showSaveDialog(getScene() == null ? null : getScene().getWindow()); };
    public Function<Info, Boolean> confirmDelete = i -> {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Delete \"" + i.fileName() + "\"? This cannot be undone.", ButtonType.YES, ButtonType.NO);
        a.setHeaderText(null);
        return a.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
    };
    /** Opens a file with the computer's default program. */
    public Function<Path, String> opener = p -> {
        try {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) return "This computer cannot open files from here. Use \"Save a copy…\" instead.";
            Desktop.getDesktop().open(p.toFile());
            return null;
        } catch (Exception e) { return "The file could not be opened. Use \"Save a copy…\" instead."; }
    };
    private Runnable onChange = () -> { };

    public AttachmentsPanel(Target target, int entityId) {
        super(10);
        this.target = target; this.entityId = entityId;
        setPadding(new Insets(4));
        message.setWrapText(true);
        message.setStyle("-fx-text-fill: -c-bad-ink; -fx-font-size: 12px;");
        message.setManaged(false); message.setVisible(false);
        summary.setStyle("-fx-text-fill: -c-muted; -fx-font-size: 12px;");
        addBtn.setId("att-add");
        addBtn.setStyle("-fx-background-color: #1b5fd1; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 8; -fx-cursor: hand;");
        addBtn.setOnAction(e -> { File f = pickFile.apply(getScene() == null ? null : getScene().getWindow()); if (f != null) attach(f.toPath()); });
        HBox top = new HBox(12, addBtn, summary);
        top.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(top, message, rows);
        refresh();
    }

    /** Called after a file is added or removed (a screen can refresh its 📎 count). */
    public AttachmentsPanel onChange(Runnable r) { this.onChange = r == null ? () -> { } : r; return this; }

    public final int rowCount() { return rows.getChildren().stream().filter(n -> n.getId() != null && n.getId().startsWith("att-row-")).toList().size(); }
    public final String messageText() { return message.isVisible() ? message.getText() : null; }

    // ── actions (what a click does) ─────────────────────────────────────────────────────────────────────────────────

    /** @return null when attached, else the reason (also shown in the panel). */
    public String attach(Path file) {
        Attachments.Result r = Attachments.add(target, entityId, file, null);
        if (!r.ok()) { showMessage(r.error()); return r.error(); }
        refresh(); onChange.run();
        return null;
    }

    public String open(Info i) {
        String[] problem = new String[1];
        byte[] b = Attachments.read(i.id(), problem);
        if (b == null) { showMessage(problem[0]); return problem[0]; }
        try {
            Path dir = Files.createTempDirectory("kaziflow-att");
            Path p = dir.resolve(i.fileName().replaceAll("[^A-Za-z0-9._ -]", "_"));
            Files.write(p, b);
            p.toFile().deleteOnExit(); dir.toFile().deleteOnExit();
            String err = opener.apply(p);
            if (err != null) showMessage(err);
            return err;
        } catch (Exception e) { showMessage("The file could not be prepared for opening."); return "io"; }
    }

    public String saveCopy(Info i, Path to) {
        String[] problem = new String[1];
        byte[] b = Attachments.read(i.id(), problem);
        if (b == null) { showMessage(problem[0]); return problem[0]; }
        try { Files.write(to, b); hideMessage(); return null; }
        catch (Exception e) { showMessage("The copy could not be saved there."); return "io"; }
    }

    public String remove(Info i) {
        if (!Attachments.canRemove(target)) {   // ask nothing of a person who may not do it
            String why = "You do not have permission to delete files from " + target.label.toLowerCase() + " records.";
            showMessage(why); return why;
        }
        if (!confirmDelete.apply(i)) return "cancelled";
        String err = Attachments.delete(i.id());
        if (err != null) { showMessage(err); return err; }
        refresh(); onChange.run();
        return null;
    }

    // ── drawing ─────────────────────────────────────────────────────────────────────────────────────────────────

    public final void refresh() {
        rows.getChildren().clear();
        hideMessage();
        boolean canRead = Attachments.canView(target);
        addBtn.setVisible(Attachments.canAdd(target)); addBtn.setManaged(Attachments.canAdd(target));
        if (!canRead) {
            summary.setText("");
            rows.getChildren().add(note("You do not have permission to see files on " + target.label.toLowerCase() + " records."));
            return;
        }
        List<Info> files = Attachments.list(target, entityId);
        summary.setText(files.isEmpty() ? "" : files.size() + (files.size() == 1 ? " file" : " files")
                + "  ·  limit " + trim(Attachments.maxMegabytes()) + " MB each  ·  " + String.join(", ", Attachments.allowedExtensions()));
        if (files.isEmpty()) {
            Label l = note("No files attached yet." + (Attachments.canAdd(target) ? " Use “Attach file…” to add a supplier invoice, receipt or contract." : ""));
            l.setId("att-empty");
            rows.getChildren().add(l);
            return;
        }
        for (Info i : files) rows.getChildren().add(row(i));
    }

    private HBox row(Info i) {
        Label name = new Label(i.fileName()); name.setStyle("-fx-font-weight: bold; -fx-text-fill: -c-text;");
        String by = i.uploadedByName() == null ? "" : "  ·  " + i.uploadedByName();
        Label meta = new Label(Attachments.sizeLabel(i.sizeBytes()) + "  ·  " + DbTime.display(i.createdAtUtc()) + by + (i.note() == null ? "" : "  ·  " + i.note()));
        meta.setStyle("-fx-text-fill: -c-muted; -fx-font-size: 11px;");
        VBox text = new VBox(2, name, meta); HBox.setHgrow(text, Priority.ALWAYS);
        Button open = new Button("Open"); open.setId("att-open-" + i.id()); open.setOnAction(e -> open(i));
        Button save = new Button("Save a copy…"); save.setId("att-save-" + i.id());
        save.setOnAction(e -> { File f = pickSaveLocation.apply(i); if (f != null) saveCopy(i, f.toPath()); });
        HBox r = new HBox(8, text, open, save);
        if (Attachments.canRemove(target)) {
            Button del = new Button("Delete"); del.setId("att-del-" + i.id()); del.setStyle("-fx-text-fill: -c-bad-ink;");
            del.setOnAction(e -> remove(i));
            r.getChildren().add(del);
        }
        r.setAlignment(Pos.CENTER_LEFT); r.setId("att-row-" + i.id());
        r.setStyle("-fx-background-color: -c-page; -fx-background-radius: 8; -fx-padding: 8 10;");
        return r;
    }

    private static Label note(String s) { Label l = new Label(s); l.setWrapText(true); l.setStyle("-fx-text-fill: -c-faint;"); return l; }
    private void showMessage(String s) { message.setText(s); message.setManaged(true); message.setVisible(true); }
    private void hideMessage() { message.setManaged(false); message.setVisible(false); }
    private static String trim(double d) { return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d); }

    /**
     * A live "files per record" map for a table: refilled (one query) every time {@code items} changes, BEFORE the table that
     * shows those items repaints (call this before {@code tableView.setItems}). Cells read {@code map.getOrDefault(id, 0)}.
     */
    public static <T> Counts track(javafx.collections.ObservableList<T> items, Target target, java.util.function.ToIntFunction<T> idOf) {
        Counts map = new Counts(() -> Attachments.counts(target, items.stream().map(i -> idOf.applyAsInt(i)).toList()));
        items.addListener((javafx.collections.ListChangeListener<T>) ch -> map.refill());
        map.refill();
        return map;
    }

    /** Files per record id; {@link #refill()} re-reads them (after a file was added or removed). */
    public static final class Counts extends java.util.HashMap<Integer, Integer> {
        private final java.util.function.Supplier<java.util.Map<Integer, Integer>> source;
        Counts(java.util.function.Supplier<java.util.Map<Integer, Integer>> source) { this.source = source; }
        public void refill() { clear(); putAll(source.get()); }
    }

    /** The text of a 📎 button: just the clip for none, the clip and the number otherwise. */
    public static String badge(int count) { return count <= 0 ? "📎" : "📎 " + count; }

    // ── dialog ──────────────────────────────────────────────────────────────────────────────────────────────────

    /** A dialog holding the panel; built without being shown so it can be tested. */
    public static Dialog<Void> dialog(Target target, int entityId, String subject, Runnable onChange) {
        Dialog<Void> d = new Dialog<>();
        d.setTitle("Files — " + subject);
        d.setHeaderText(target.label + ": " + subject);
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        AttachmentsPanel p = new AttachmentsPanel(target, entityId).onChange(onChange);
        p.setPrefWidth(620); p.setMinHeight(180);
        d.getDialogPane().setContent(p);
        d.setResizable(true);
        return d;
    }

    public static void show(Target target, int entityId, String subject, Runnable onChange) {
        dialog(target, entityId, subject, onChange).showAndWait();
    }
}
