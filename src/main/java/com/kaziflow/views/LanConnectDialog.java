package com.kaziflow.views;

import com.kaziflow.network.NetworkConfig;
import com.kaziflow.network.RemoteConnection;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

/**
 * Shown at start-up when this computer is a LAN client and cannot reach its host. Without it the person could not log in,
 * so could never reach Settings to correct the address or type a new connection code.
 */
public final class LanConnectDialog {
    private LanConnectDialog() {}

    /** Null when the host answers with these details, otherwise the reason it does not. */
    public static String tryConnect(String host, int port, String code) {
        if (host == null || host.isBlank()) return "Enter the host computer's address.";
        try (RemoteConnection c = new RemoteConnection(host.trim(), port, code)) {
            return c.ping() ? null : "The host did not answer.";
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    /** True when start-up may continue; false when the person chose to quit. */
    public static boolean ensureReachable() {
        NetworkConfig net = NetworkConfig.getInstance();
        if (net.getMode() != NetworkConfig.Mode.CLIENT) return true;
        String problem = tryConnect(net.getHost(), net.getPort(), net.getJoinCode());
        TextField host = new TextField(net.getHost()), port = new TextField(String.valueOf(net.getPort())), code = new TextField(net.getJoinCode());
        while (problem != null) {
            Dialog<ButtonType> d = build(problem, host, port, code);
            ButtonType chosen = d.showAndWait().orElse(ButtonType.CLOSE);
            d.getDialogPane().setContent(null);   // the fields are reused in the next round
            if (chosen.getButtonData() == ButtonBar.ButtonData.OTHER) {
                net.save(NetworkConfig.Mode.STANDALONE, "", net.getPort(), "");
                return true;
            }
            if (chosen.getButtonData() != ButtonBar.ButtonData.OK_DONE) return false;
            try {
                int p = Integer.parseInt(port.getText().trim());
                problem = tryConnect(host.getText(), p, code.getText());
                if (problem == null) {
                    net.setJoinCode(code.getText());
                    net.save(NetworkConfig.Mode.CLIENT, host.getText().trim(), p, "");
                }
            } catch (NumberFormatException e) {
                problem = "The port must be a number.";
            }
        }
        return true;
    }

    static Dialog<ButtonType> build(String problem, TextField host, TextField port, TextField code) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Cannot reach the host computer");
        Label reason = new Label(problem);
        reason.setWrapText(true);
        reason.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        reason.setStyle("-fx-text-fill:-c-bad-ink;");
        Label alone = new Label("\"Use this computer only\" opens this computer's own separate data. Sales recorded there do not appear on the host.");
        alone.setWrapText(true);
        alone.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        alone.setStyle("-fx-text-fill:-c-warn-ink;-fx-font-size:11px;");
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        int row = 0;
        for (var field : new Object[][]{{"Host:", host}, {"Port:", port}, {"Code:", code}}) {
            Label name = new Label((String) field[0]);
            name.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            TextField input = (TextField) field[1];
            GridPane.setHgrow(input, javafx.scene.layout.Priority.ALWAYS);
            g.addRow(row++, name, input);
        }
        code.setStyle("-fx-font-size:11px;-fx-font-family:monospace;");   // 64 characters must be visible at once
        VBox box = new VBox(12, reason, g, alone);
        box.setPadding(new Insets(16));
        box.setPrefWidth(600);
        d.getDialogPane().setContent(box);
        d.getDialogPane().getButtonTypes().addAll(
                new ButtonType("Connect", ButtonBar.ButtonData.OK_DONE),
                new ButtonType("Use this computer only", ButtonBar.ButtonData.OTHER),
                new ButtonType("Quit", ButtonBar.ButtonData.CANCEL_CLOSE));
        for (ButtonType type : d.getDialogPane().getButtonTypes())
            ((Button) d.getDialogPane().lookupButton(type)).setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        d.setResizable(true);
        return d;
    }
}
