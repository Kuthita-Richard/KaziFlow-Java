package com.kaziflow.views.analytics;

import com.kaziflow.analytics.Drill;
import com.kaziflow.analytics.Overview.CompareMode;
import com.kaziflow.analytics.TableData;
import com.kaziflow.utils.DateRange;
import com.kaziflow.utils.DateRangePicker;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.print.PrinterJob;

import java.io.File;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The frame every analytics page shares, so the controls and the rules are the same everywhere: a period (the shared
 * {@link DateRangePicker}), a comparison choice (previous period / same period last year / none), the page's content, the written
 * definitions of every number ("How these numbers are calculated"), Export CSV for the page's main table, Print, and a clear message
 * instead of an exception when something cannot be loaded. A page only says WHAT to render ({@link #render}) and what it is
 * measuring ({@link #definitions}); it must call {@link #reload()} once at the end of its constructor.
 */
public abstract class AnalyticsPage extends VBox {
    protected final Supplier<LocalDate> today;
    protected final DateRangePicker picker;
    protected final ComboBox<CompareMode> compare = new ComboBox<>();
    private final VBox content = new VBox(18);
    private final VBox definitionsBox = new VBox(6);
    private final Button exportBtn = new Button("⬇ Export CSV"), printBtn = new Button("Print");
    private Consumer<Drill> drillOpener;

    protected AnalyticsPage(Supplier<LocalDate> today) {
        super(16);
        this.today = today;
        this.picker = new DateRangePicker(DateRange.Preset.THIS_MONTH, today);
        compare.getItems().addAll(CompareMode.values());
        compare.setValue(CompareMode.PREVIOUS_PERIOD);

        HBox strip = new HBox(18);
        strip.setAlignment(Pos.TOP_LEFT);
        strip.setStyle("-fx-background-color: -c-card; -fx-background-radius: 12; -fx-border-color: -c-line; -fx-border-radius: 12; -fx-padding: 14 20;");
        Label per = new Label("PERIOD"); per.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 11px; -fx-font-weight: bold;"); per.setPadding(new Insets(8, 0, 0, 0)); per.setMinWidth(Region.USE_PREF_SIZE);
        picker.setPrefWidth(340);
        Label cmp = new Label("COMPARE WITH"); cmp.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 11px; -fx-font-weight: bold;"); cmp.setPadding(new Insets(8, 0, 0, 0)); cmp.setMinWidth(Region.USE_PREF_SIZE);
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        exportBtn.setOnAction(e -> exportClicked());
        printBtn.setOnAction(e -> print());
        VBox actions = new VBox(8, exportBtn, printBtn);
        exportBtn.setMinWidth(Region.USE_PREF_SIZE);
        printBtn.setMinWidth(Region.USE_PREF_SIZE);
        actions.setMinWidth(Region.USE_PREF_SIZE);
        strip.getChildren().addAll(per, picker, cmp, compare, sp, actions);

        TitledPane defs = new TitledPane("How these numbers are calculated", definitionsBox);
        defs.setExpanded(false);
        defs.setStyle("-fx-font-size: 12px;");
        getChildren().addAll(strip, content, defs);

        picker.rangeProperty().addListener((o, a, r) -> { exportBtn.setDisable(r == null); if (r != null) reload(); });
        compare.valueProperty().addListener((o, a, b) -> reload());
    }

    /** Draws the page for a (valid) period; {@code compareRange} is null when no comparison applies. */
    protected abstract void render(VBox content, DateRange range, DateRange compareRange) throws Exception;

    /** One line per number the page shows, "Name — how it is calculated". */
    protected abstract List<String> definitions();

    /** The rows behind "Export CSV" for this period, or null if the page has no main table. */
    protected Drill exportDrill(DateRange range) { return null; }

    public final void reload() {
        DateRange r = picker.getRange();
        if (r == null) return;
        content.getChildren().clear();
        try { render(content, r, com.kaziflow.analytics.Overview.compareRangeFor(r, compare.getValue())); }
        catch (Exception e) {
            e.printStackTrace();
            Label err = new Label("This page could not be loaded: " + e.getMessage());
            err.setWrapText(true); err.setStyle("-fx-text-fill: -c-bad-ink; -fx-font-size: 13px;");
            content.getChildren().add(err);
        }
        definitionsBox.getChildren().clear();
        for (String d : definitions()) {
            Label l = new Label(d); l.setWrapText(true); l.setStyle("-fx-text-fill: -c-text2; -fx-font-size: 12px;");
            definitionsBox.getChildren().add(l);
        }
        exportBtn.setDisable(exportDrill(r) == null);
    }

    public DateRange range() { return picker.getRange(); }
    public CompareMode compareMode() { return compare.getValue(); }
    public DateRangePicker picker() { return picker; }
    public ComboBox<CompareMode> compareBox() { return compare; }
    public List<String> definitionLines() { return definitions(); }
    public Button exportButton() { return exportBtn; }
    public VBox contentBox() { return content; }

    /** Tests (and a page) can replace what a click on a number does; the default opens the rows in a dialog. */
    public void setDrillOpener(Consumer<Drill> opener) { this.drillOpener = opener; }

    protected void openDrill(Drill d) {
        if (drillOpener != null) { drillOpener.accept(d); return; }
        try { new DrillDownDialog(d, today).dialog(getScene() == null ? null : getScene().getWindow()).showAndWait(); }
        catch (RuntimeException e) { new Alert(Alert.AlertType.ERROR, e.getMessage()).showAndWait(); }
    }

    /** Writes the page's main table (all rows) for the chosen period. */
    public void exportTo(File file) throws Exception {
        Drill d = exportDrill(picker.getRange());
        if (d == null) throw new IllegalStateException("This page has no table to export");
        TableData all = d.query().run(0);
        all.exportCsv(file);
    }

    protected File chooseFile(String name) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Export CSV"); fc.setInitialFileName(name);
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        return fc.showSaveDialog(getScene() == null ? null : getScene().getWindow());
    }

    private void exportClicked() {
        DateRange r = picker.getRange();
        Drill d = r == null ? null : exportDrill(r);
        if (d == null) return;
        try {
            TableData all = d.query().run(0);
            File f = chooseFile(all.defaultFileName(today.get()));
            if (f != null) all.exportCsv(f);
        } catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Could not export: " + ex.getMessage()).showAndWait(); }
    }

    /** Prints the page's content. Overridable: there may be no printer. */
    protected boolean printNode(Node node) {
        PrinterJob job = PrinterJob.createPrinterJob();
        if (job == null) { new Alert(Alert.AlertType.INFORMATION, "No printer was found on this computer.").showAndWait(); return false; }
        boolean ok = job.showPrintDialog(getScene() == null ? null : getScene().getWindow()) && job.printPage(node);
        if (ok) job.endJob();
        return ok;
    }

    public void print() { printNode(content); }

    /** A calm, grey message in place of an empty chart or table. */
    public static Label emptyState(String text) {
        Label l = new Label(text);
        l.setWrapText(true); l.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 13px;"); l.setPadding(new Insets(24, 0, 24, 0));
        return l;
    }

    /** A white card with a title and a one-line subtitle. */
    protected static VBox card(String title, String subtitle) {
        VBox c = new VBox(8);
        c.setStyle("-fx-background-color: -c-card; -fx-background-radius: 12; -fx-border-color: -c-line; -fx-border-radius: 12; -fx-padding: 18;");
        Label t = new Label(title); t.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
        c.getChildren().add(t);
        if (subtitle != null) { Label s = new Label(subtitle); s.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 12px;"); s.setWrapText(true); c.getChildren().add(s); }
        return c;
    }
}
