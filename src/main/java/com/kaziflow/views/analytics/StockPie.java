package com.kaziflow.views.analytics;

import com.kaziflow.database.DatabaseManager;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.chart.PieChart;
import javafx.scene.control.Label;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Stock value at cost price by category: the top five categories and "Other", from the database and only from the database. When
 * there is nothing to show it says so instead of drawing sample slices (an earlier version invented "Cement 40 / Steel 30 / …", which
 * a new business would read as its own data). Products without a category are counted as "Uncategorised".
 */
public final class StockPie {
    private StockPie() {}

    public static final String EMPTY_MESSAGE = "No stock on hand yet. Add products with a cost price and stock quantity to see how your stock value is split.";

    public static Node build() {
        ObservableList<PieChart.Data> data = FXCollections.observableArrayList();
        String problem = null;
        try (Connection conn = DatabaseManager.getInstance().getConnection(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                "SELECT COALESCE(c.name, 'Uncategorised') AS name, COALESCE(SUM(p.stock_quantity * p.cost_price),0) AS val "
              + "FROM products p LEFT JOIN categories c ON p.category_id = c.id "
              + "GROUP BY COALESCE(c.name, 'Uncategorised') HAVING val > 0 ORDER BY val DESC")) {
            double other = 0; int shown = 0;
            while (rs.next()) {
                double val = rs.getDouble("val");
                if (shown < 5) { data.add(new PieChart.Data(rs.getString("name"), val)); shown++; } else other += val;     // every remaining category, not dropped
            }
            if (other > 0) data.add(new PieChart.Data("Other", other));
        } catch (Exception e) { problem = "Could not read stock values: " + e.getMessage(); }
        if (!data.isEmpty()) {
            PieChart pie = new PieChart(data);
            pie.setAnimated(false); pie.setLegendVisible(true); pie.setPrefHeight(220); pie.setStyle("-fx-background-color: transparent;");
            return pie;
        }
        Label empty = new Label(problem != null ? problem : EMPTY_MESSAGE);
        empty.setWrapText(true);
        empty.setStyle("-fx-text-fill: " + (problem != null ? "-c-bad-ink" : "-c-faint") + "; -fx-font-size: 12px;");
        empty.setPrefHeight(220); empty.setAlignment(Pos.CENTER);
        return empty;
    }
}
