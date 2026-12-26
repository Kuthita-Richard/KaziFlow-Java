package com.kaziflow.utils;

import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;

import java.util.ArrayList;
import java.util.List;

/**
 * A row that moves items onto the next line when the window is too narrow, instead of squeezing them to "…" or cutting
 * them off. Use it like an HBox: {@code HBox.setHgrow(child, Priority.ALWAYS)} still shares out spare width.
 */
public class WrapRow extends Pane {
    private final double gap;

    public WrapRow(double gap, Node... children) {
        this.gap = gap;
        getChildren().addAll(children);
    }

    /** Accepted so it can replace an HBox; items are always centred vertically within their line. */
    public void setAlignment(Pos ignored) {}

    @Override public Orientation getContentBias() { return Orientation.HORIZONTAL; }

    private List<List<Node>> lines(double width) {
        List<List<Node>> lines = new ArrayList<>();
        List<Node> line = new ArrayList<>();
        double used = 0;
        for (Node c : getManagedChildren()) {
            double w = c.prefWidth(-1);
            if (!line.isEmpty() && used + gap + w > width + 0.5) {
                lines.add(line);
                line = new ArrayList<>();
                used = 0;
            }
            used += (line.isEmpty() ? 0 : gap) + w;
            line.add(c);
        }
        if (!line.isEmpty()) lines.add(line);
        return lines;
    }

    private static double height(List<Node> line) { return line.stream().mapToDouble(c -> c.prefHeight(-1)).max().orElse(0); }

    private double inner(double width) {
        return width < 0 ? Double.MAX_VALUE : width - snappedLeftInset() - snappedRightInset();
    }

    @Override protected double computePrefWidth(double h) {
        double w = getManagedChildren().stream().mapToDouble(c -> c.prefWidth(-1)).sum() + gap * Math.max(0, getManagedChildren().size() - 1);
        return w + snappedLeftInset() + snappedRightInset();
    }

    @Override protected double computeMinWidth(double h) {
        return getManagedChildren().stream().mapToDouble(c -> c.prefWidth(-1)).max().orElse(0) + snappedLeftInset() + snappedRightInset();
    }

    @Override protected double computePrefHeight(double width) {
        List<List<Node>> lines = lines(inner(width));
        return lines.stream().mapToDouble(WrapRow::height).sum() + gap * Math.max(0, lines.size() - 1) + snappedTopInset() + snappedBottomInset();
    }

    @Override protected double computeMinHeight(double width) { return computePrefHeight(width); }

    @Override protected void layoutChildren() {
        double width = inner(getWidth()), y = snappedTopInset();
        for (List<Node> line : lines(width)) {
            double lineHeight = height(line);
            double spare = width - line.stream().mapToDouble(c -> c.prefWidth(-1)).sum() - gap * (line.size() - 1);
            long growing = line.stream().filter(c -> HBox.getHgrow(c) == Priority.ALWAYS).count();
            double extra = growing == 0 ? 0 : Math.max(0, spare) / growing;
            double x = snappedLeftInset();
            for (Node c : line) {
                double w = c.prefWidth(-1) + (HBox.getHgrow(c) == Priority.ALWAYS ? extra : 0);
                double h = c.isResizable() ? Math.min(lineHeight, c.maxHeight(-1)) : c.prefHeight(-1);
                layoutInArea(c, x, y, w, lineHeight, 0, null, false, false, javafx.geometry.HPos.LEFT, javafx.geometry.VPos.CENTER);
                if (c instanceof javafx.scene.layout.Region r && HBox.getHgrow(c) == Priority.ALWAYS) r.resizeRelocate(x, y, w, Math.max(h, r.prefHeight(-1)));
                x += w + gap;
            }
            y += lineHeight + gap;
        }
    }
}
