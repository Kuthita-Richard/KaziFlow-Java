package com.kaziflow.analytics;

/**
 * One period's sales, all from completed sales, their lines and the returns recorded in the period. Definitions: see {@link Metric}.
 * Percentages and the average are {@code null} when there is nothing to divide by — never zero pretending to be a result.
 */
public record SalesSummary(int orders, double grossSales, double discounts, double returns, double vat, double delivery, double collected,
                           double cashSales, double cogs, double cogsReturned, double units, double unitsReturned) {

    public double netSales() { return grossSales - discounts - returns; }
    public double costOfGoodsSold() { return cogs - cogsReturned; }
    public double grossProfit() { return netSales() - costOfGoodsSold(); }
    public Double marginPct() { return netSales() > 0 ? grossProfit() / netSales() * 100.0 : null; }
    public Double avgBasket() { return orders > 0 ? netSales() / orders : null; }
    public double unitsNet() { return units - unitsReturned; }
    public Double refundPct() { return grossSales > 0 ? returns / grossSales * 100.0 : null; }
    public double cashCollected() { return cashSales - returns; }
    public boolean isEmpty() { return orders == 0 && returns == 0; }

    /**
     * False when there are completed sales but no sold items at all: with nothing to cost, "gross profit = net sales" and a 100% margin
     * would be a number made of missing data, so profit and margin are undefined (null) instead.
     */
    public boolean hasCostData() { return orders == 0 || units > 0; }

    /** The value of a period metric (null where undefined). Position metrics are not part of a period summary. */
    public Double value(Metric m) {
        return switch (m) {
            case NET_SALES -> netSales();
            case GROSS_PROFIT -> hasCostData() ? grossProfit() : null;
            case MARGIN -> hasCostData() ? marginPct() : null;
            case ORDERS -> (double) orders;
            case AVG_BASKET -> avgBasket();
            case UNITS -> unitsNet();
            case DISCOUNTS -> discounts;
            case REFUND_RATE -> refundPct();
            case CASH_COLLECTED -> cashCollected();
            default -> throw new IllegalArgumentException(m + " is a position as of today, not a period figure");
        };
    }
}
