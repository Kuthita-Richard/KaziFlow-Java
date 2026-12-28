package com.kaziflow.modules.core;

import com.kaziflow.modules.Module;
import com.kaziflow.views.DeniView;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.Region;

public class DeniModule implements Module {
    @Override public String getId()    { return "deni"; }
    @Override public String getIcon()  { return "📒"; }
    @Override public String getLabel() { return com.kaziflow.utils.I18n.t("nav.deni"); }
    @Override public Region buildView() {
        // Built when first opened, so it shows current figures.
        TabPane tabs = new TabPane(new Tab("Deni Book", new DeniView().getRoot()), new Tab("Money owed"));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, was, now) -> {
            if (now.intValue() == 1) tabs.getTabs().get(1).setContent(new com.kaziflow.views.ReceivablesView().getRoot());
        });
        return tabs;
    }
}
