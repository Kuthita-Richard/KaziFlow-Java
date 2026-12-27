package com.kaziflow.views;

import com.kaziflow.services.Approvals;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/** "N requests are waiting for your approval" — shown only to a person who can decide something, and only when something waits. */
public class ApprovalsBanner extends HBox {
    private final Label text = new Label();
    private final Button review = new Button("Review");

    public ApprovalsBanner() {
        setId("approvals-banner");
        setAlignment(Pos.CENTER_LEFT); setSpacing(12);
        setStyle("-fx-background-color:-c-warn-soft;-fx-border-color:-c-warn-soft;-fx-border-radius:10;-fx-background-radius:10;-fx-padding:10 14;");
        text.setStyle("-fx-text-fill:-c-warn-ink;-fx-font-weight:bold;");
        review.setId("approvals-banner-review");
        review.setStyle("-fx-background-color:#9a5b00;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;-fx-cursor:hand;");
        review.setOnAction(e -> ApprovalsPanel.dialog(this::refresh).showAndWait());
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        getChildren().addAll(text, sp, review);
        refresh();
    }

    public final void refresh() {
        int n = Approvals.inbox().size();
        text.setText(n == 1 ? "1 request is waiting for your approval" : n + " requests are waiting for your approval");
        setVisible(n > 0); setManaged(n > 0);
    }

    public final boolean shown() { return isVisible() && isManaged(); }
    public final String textShown() { return text.getText(); }
}
