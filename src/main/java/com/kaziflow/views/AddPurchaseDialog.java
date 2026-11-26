package com.kaziflow.views;

import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.ScrollPane;

/**
 * "Record goods received": the purchase form in {@link NewPurchaseView.Mode#RECEIVED} inside a window. For goods that are
 * already here and were never ordered ahead: saving adds them to stock (unless the order is big enough to need an approval to
 * be received, in which case it is saved as waiting and the person is told first — see {@link com.kaziflow.services.PurchaseDraft}).
 * The form, its rules and its checks are the same as the full order form; this is only the window around it.
 */
public class AddPurchaseDialog {
    private final Runnable onSuccess;
    private NewPurchaseView form;
    private Dialog<ButtonType> dialog;

    public AddPurchaseDialog(Runnable onSuccess) { this.onSuccess = onSuccess; }

    /** Built without being shown, so it can be tested. */
    public Dialog<ButtonType> dialog() {
        dialog = new Dialog<>();
        dialog.setTitle("Record Goods Received"); dialog.setHeaderText(null);
        form = new NewPurchaseView(NewPurchaseView.Mode.RECEIVED, () -> { if (onSuccess != null) onSuccess.run(); dialog.close(); });
        ScrollPane sp = new ScrollPane(form.getRoot()); sp.setFitToWidth(true); sp.setPrefViewportWidth(1000); sp.setPrefViewportHeight(640);
        dialog.getDialogPane().setContent(sp);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.setResizable(true);
        return dialog;
    }

    public void show() { dialog().showAndWait(); }

    /** The form inside (after {@link #dialog()}). */
    public NewPurchaseView form() { return form; }
}
