package com.kaziflow.views.analytics;

import com.kaziflow.analytics.Drill;
import com.kaziflow.analytics.MetricFormat;
import com.kaziflow.analytics.TableData;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

/**
 * "Show me the rows behind this number": a table of the rows with a count, a note when only the first part is shown, and
 * Export CSV (which re-runs the query for ALL rows, not just the ones on screen).
 */
public class DrillDownDialog {
    private final Drill drill;
    private final Supplier<LocalDate> today;
    private final TableData shown;

    public DrillDownDialog(Drill drill, Supplier<LocalDate> today) {
        this.drill = drill; this.today = today;
        try { this.shown = drill.query().run(Drill.SCREEN_LIMIT); }
        catch (java.sql.SQLException e) { throw new IllegalStateException("Could not load " + drill.title() + ": " + e.getMessage(), e); }
    }

    public TableData shown() { return shown; }

    public Dialog<Void> dialog(Window owner) {
        Dialog<Void> d = new Dialog<>();
        if (owner != null) d.initOwner(owner);
        d.setTitle(drill.title());
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        d.getDialogPane().setContent(content());
        d.setResizable(true);
        return d;
    }

    /** The dialog's body (also what the tests read). */
    public VBox content() {
        Label title = new Label(drill.title()); title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
        String count = shown.truncated() ? "Showing the first " + MetricFormat.value(com.kaziflow.analytics.Metric.Unit.COUNT, (double) shown.size()) + " rows. Export CSV has all of them."
                                         : shown.size() + (shown.size() == 1 ? " row" : " rows");
        Label n = new Label(count); n.setStyle("-fx-text-fill: " + (shown.truncated() ? "-c-warn-ink" : "-c-muted") + "; -fx-font-size: 12px;");
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        Button export = new Button("Export CSV");
        export.setOnAction(e -> exportClicked());
        export.setId("drill-export");
        HBox bar = new HBox(10, title, sp, n, export); bar.setAlignment(Pos.CENTER_LEFT);

        TableView<List<Object>> tv = new TableView<>();
        tv.setPrefSize(900, 420);
        tv.setPlaceholder(new Label("Nothing to show for this period."));
        for (int i = 0; i < shown.columns().size(); i++) {
            final int idx = i; final TableData.Fmt fmt = shown.formats().get(i);
            TableColumn<List<Object>, String> col = new TableColumn<>(shown.columns().get(i).toUpperCase());
            col.setCellValueFactory(c -> new SimpleStringProperty(MetricFormat.cell(fmt, c.getValue().get(idx))));
            col.setPrefWidth(fmt == TableData.Fmt.TEXT ? 160 : 110);
            if (fmt == TableData.Fmt.MONEY || fmt == TableData.Fmt.QTY || fmt == TableData.Fmt.PERCENT) col.setStyle("-fx-alignment: CENTER-RIGHT;");
            tv.getColumns().add(col);
        }
        tv.getItems().setAll(shown.rows());
        VBox box = new VBox(10, bar, tv); box.setPadding(new Insets(4));
        return box;
    }

    /** Writes ALL rows (not just the screen's first part). */
    public void exportTo(File file) throws Exception { drill.query().run(0).exportCsv(file); }

    protected File chooseFile(String name) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Export CSV"); fc.setInitialFileName(name);
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        return fc.showSaveDialog(null);
    }

    private void exportClicked() {
        File f = chooseFile(shown.defaultFileName(today.get()));
        if (f == null) return;
        try { exportTo(f); }
        catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Could not export: " + ex.getMessage()).showAndWait(); }
    }
}
