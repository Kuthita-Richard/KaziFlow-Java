package com.kaziflow.utils;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;

/** Makes tables follow the window: columns fill a wide table and keep their own widths (scrolling) in a narrow one. */
public final class Responsive {
    private Responsive() {}

    public static void adapt(Node node) {
        if (node instanceof TableView<?> table) fit(table);
        else if (node instanceof TabPane tabs) {
            tabs.getTabs().forEach(t -> {
                if (t.getContent() != null) adapt(t.getContent());
                t.contentProperty().addListener((o, was, now) -> { if (now != null) adapt(now); });
            });
        } else if (node instanceof ScrollPane scroll) {
            if (scroll.getContent() != null) adapt(scroll.getContent());
        } else if (node instanceof SplitPane split) split.getItems().forEach(Responsive::adapt);
        else if (node instanceof Parent parent) parent.getChildrenUnmodifiable().forEach(Responsive::adapt);
    }

    private static <S> void fit(TableView<S> table) {
        table.widthProperty().addListener((o, was, now) -> {
            double wanted = table.getColumns().stream().filter(TableColumn::isVisible).mapToDouble(TableColumn::getPrefWidth).sum();
            var policy = now.doubleValue() > wanted + 4 ? TableView.CONSTRAINED_RESIZE_POLICY : TableView.UNCONSTRAINED_RESIZE_POLICY;
            if (table.getColumnResizePolicy() != policy) table.setColumnResizePolicy(policy);
        });
    }
}
