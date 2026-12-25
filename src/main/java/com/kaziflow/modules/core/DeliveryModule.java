package com.kaziflow.modules.core;

import com.kaziflow.dao.DeliveryDAO;
import com.kaziflow.modules.Module;
import com.kaziflow.services.DispatchService;
import com.kaziflow.views.DispatchView;
import com.kaziflow.views.DeliveryView;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.Region;

public class DeliveryModule implements Module {
    @Override public String getId()    { return "delivery"; }
    @Override public String getIcon()  { return "🚚"; }
    @Override public String getLabel() { return com.kaziflow.utils.I18n.t("nav.delivery"); }
    @Override public Region buildView() {
        // Built when first opened, so each tab shows current data.
        TabPane tabs = new TabPane(new Tab("Deliveries", new DeliveryView().getRoot()), new Tab("Dispatch"));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, was, now) -> {
            Tab dispatch = tabs.getTabs().get(1);
            if (now.intValue() == 1) dispatch.setContent(new DispatchView().getRoot());
        });
        return tabs;
    }
    @Override public void onLoad() {
        new DeliveryDAO().ensureTables();
        DispatchService.ensureTables();   // so the permissions can be granted before the screen is first opened
    }
}
