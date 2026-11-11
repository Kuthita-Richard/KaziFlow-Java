package com.kaziflow.analytics;

/**
 * The headline numbers of the Overview, each with the definition that is printed on the page. A number the page shows must be
 * one of these, so its definition is always written down, in one place.
 */
public enum Metric {
    NET_SALES("Net sales", Unit.MONEY, true, false,
        "Sales before VAT, minus loyalty discounts (shown without VAT) and refunds recorded in the period. Delivery charges are not sales and are left out."),
    GROSS_PROFIT("Gross profit", Unit.MONEY, true, false,
        "Net sales minus the cost of the goods sold, using the cost price recorded on each sale line. The cost of returned goods is taken back. Shown as — when there are sales but no sold items to cost."),
    MARGIN("Gross margin", Unit.PERCENT, true, false, "Gross profit as a percentage of net sales."),
    ORDERS("Orders", Unit.COUNT, true, false, "Completed sales in the period."),
    AVG_BASKET("Average basket", Unit.MONEY, true, false, "Net sales divided by the number of orders."),
    UNITS("Units sold", Unit.QTY, true, false, "Quantity on completed sale lines, minus the quantity returned in the period."),
    DISCOUNTS("Discounts given", Unit.MONEY, false, false, "Loyalty points redeemed at the till, shown without VAT."),
    REFUND_RATE("Refunds", Unit.PERCENT, false, false, "Refund value in the period as a percentage of sales before VAT."),
    CASH_COLLECTED("Cash collected", Unit.MONEY, true, false, "Total received on cash sales (VAT included) minus refunds paid out in the period."),
    RECEIVABLES("Receivables outstanding", Unit.MONEY, false, true, "Unpaid and part-paid balances in the credit book (Deni), as of today."),
    PAYABLES("Payables due", Unit.MONEY, false, true, "Balances on purchase orders that are not fully paid, as of today."),
    STOCK_VALUE("Stock value", Unit.MONEY, true, true, "Stock on hand at cost price, for active products, as of today."),
    LOW_STOCK("Low-stock products", Unit.COUNT, false, true, "Active products at or below their minimum stock level, as of today.");

    public enum Unit { MONEY, COUNT, QTY, PERCENT }

    public final String label, definition;
    public final Unit unit;
    public final boolean higherIsBetter;
    /** A position as of today (no comparison period): receivables, payables, stock. */
    public final boolean snapshot;

    Metric(String label, Unit unit, boolean higherIsBetter, boolean snapshot, String definition) {
        this.label = label; this.unit = unit; this.higherIsBetter = higherIsBetter; this.snapshot = snapshot; this.definition = definition;
    }
}
