package com.kaziflow.views.analytics;

import com.kaziflow.analytics.Delta;
import com.kaziflow.analytics.Drill;
import com.kaziflow.analytics.Metric;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.Cursor;
import javafx.scene.layout.VBox;

import java.util.function.Consumer;

/**
 * One headline number: name, value, change against the comparison period (green when it moved the good way, red the bad way,
 * grey when neutral or undefined), the definition on hover, and a click that opens the rows behind it.
 */
public class MetricCard extends VBox {
    private static final String BASE = "-fx-background-color: -c-card; -fx-background-radius: 12; -fx-border-color: -c-line; -fx-border-radius: 12; -fx-border-width: 1; -fx-padding: 16 18;";
    private final Metric metric;
    private final Label title, value, note;
    private final Drill drill;
    private final Consumer<Drill> opener;
    private final Delta.Tone tone;

    public MetricCard(Metric metric, String valueText, String noteText, Delta.Tone tone, Drill drill, Consumer<Drill> opener) {
        super(4);
        this.metric = metric; this.drill = drill; this.opener = opener; this.tone = tone;
        setStyle(BASE);
        setMinWidth(200); setPrefWidth(224);
        title = new Label(metric.label.toUpperCase());
        title.setStyle("-fx-text-fill: -c-faint; -fx-font-size: 11px; -fx-font-weight: bold;");
        title.setWrapText(true);
        value = new Label(valueText);
        value.setStyle("-fx-font-size: 24px; -fx-font-weight: bold; -fx-text-fill: -c-text;");
        note = new Label(noteText);
        note.setStyle("-fx-font-size: 12px; -fx-text-fill: " + switch (tone) { case GOOD -> "-c-ok-ink"; case BAD -> "-c-bad-ink"; default -> "-c-muted"; } + ";");
        note.setWrapText(true);
        getChildren().addAll(title, value, note);
        Tooltip tip = new Tooltip(metric.definition);
        tip.setWrapText(true); tip.setMaxWidth(320);
        Tooltip.install(this, tip);
        if (drill != null && opener != null) {
            setCursor(Cursor.HAND);
            setOnMouseClicked(e -> click());
            setOnMouseEntered(e -> setStyle(BASE.replace("-c-line", "-c-primary-ink")));
            setOnMouseExited(e -> setStyle(BASE));
        }
    }

    public Metric metric() { return metric; }
    public Delta.Tone tone() { return tone; }
    public String titleText() { return title.getText(); }
    public String valueText() { return value.getText(); }
    public String noteText() { return note.getText(); }
    public String definition() { return metric.definition; }
    public Drill drill() { return drill; }
    /** What a click does: opens the rows behind the number. */
    public void click() { if (drill != null && opener != null) opener.accept(drill); }
}
