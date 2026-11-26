package com.kaziflow.services;

import com.kaziflow.models.Purchase;
import com.kaziflow.models.PurchaseItem;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PurchaseDraft — a purchase order being put together, before it is saved. JavaFX-free. Every purchasing screen (the quick
 * order dialog, the full order form, the order desk, the "record goods received" dialog) builds its order HERE, so the lines,
 * VAT, validation, payment status, due date and approval notice are decided in one place and tested once.
 *
 * <p>Money rules: unit costs are entered WITHOUT VAT; VAT is added at the company's VAT rate (Settings) unless the order says
 * VAT does not apply (a supplier that is not VAT-registered). Every amount is held to the cent. A line is quantity × unit cost;
 * the same product at the SAME cost is one line, at a different cost it is a separate line (so what was paid is what is kept).
 *
 * <p>Status is one of {@code pending} (ordered, goods not here yet — no stock added) or {@code received} (goods are here —
 * stock is added). An order big enough to need an approval to be received (see {@link Approvals}) is saved as pending
 * even if asked for received; {@link #statusNotice()} says so before saving.
 */
public final class PurchaseDraft {

    public record Line(int productId, String name, String sku, double quantity, double unitCost) {
        public double total() { return round(quantity * unitCost); }
    }

    public static final String PENDING = "pending", RECEIVED = "received";
    public static final int MAX_TERMS_DAYS = 365;

    private final List<Line> lines = new ArrayList<>();
    private int supplierId;
    private String supplierName;
    private String status = PENDING;
    private String paymentMethod = "credit";
    private double amountPaid;
    private Integer termsDays;
    private LocalDate expectedDate;
    private String notes, supplierInvoiceNo, supplierEtimsNo;
    private boolean vatApplies = VATConfig.getInstance().isEnabled();

    // ── lines ────────────────────────────────────────────────────────────────────────────────────────────────────

    /** @return null when added, else why not. */
    public String addLine(int productId, String name, String sku, double quantity, double unitCost) {
        if (productId <= 0) return "Choose a product.";
        if (!(quantity > 0) || Double.isInfinite(quantity)) return "The quantity must be more than 0.";
        if (!(unitCost >= 0) || Double.isInfinite(unitCost)) return "The unit cost must be 0 or more.";
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.productId() == productId && cents(l.unitCost()) == cents(unitCost)) {
                lines.set(i, new Line(productId, l.name(), l.sku(), l.quantity() + quantity, l.unitCost()));
                return null;
            }
        }
        lines.add(new Line(productId, name, sku, quantity, unitCost));
        return null;
    }

    /** @return null when changed, else why not. */
    public String setQuantity(int index, double quantity) {
        if (index < 0 || index >= lines.size()) return "That line does not exist.";
        if (!(quantity > 0) || Double.isInfinite(quantity)) return "The quantity must be more than 0.";
        Line l = lines.get(index);
        lines.set(index, new Line(l.productId(), l.name(), l.sku(), quantity, l.unitCost()));
        return null;
    }

    public void removeLine(int index) { if (index >= 0 && index < lines.size()) lines.remove(index); }
    public void clear() { lines.clear(); }
    public List<Line> lines() { return List.copyOf(lines); }

    // ── order details ────────────────────────────────────────────────────────────────────────────────────────────

    public PurchaseDraft supplier(int id, String name) { this.supplierId = id; this.supplierName = name; return this; }
    public PurchaseDraft status(String s) { this.status = s; return this; }
    public PurchaseDraft paymentMethod(String m) { this.paymentMethod = m; return this; }
    public PurchaseDraft amountPaid(double a) { this.amountPaid = a; return this; }
    /** Days allowed to pay; null = not stated. */
    public PurchaseDraft termsDays(Integer d) { this.termsDays = d; return this; }
    public PurchaseDraft expectedDate(LocalDate d) { this.expectedDate = d; return this; }
    public PurchaseDraft notes(String n) { this.notes = n; return this; }
    public PurchaseDraft supplierInvoiceNo(String s) { this.supplierInvoiceNo = s; return this; }
    public PurchaseDraft supplierEtimsNo(String s) { this.supplierEtimsNo = s; return this; }
    public PurchaseDraft vatApplies(boolean b) { this.vatApplies = b; return this; }
    public boolean vatApplies() { return vatApplies; }
    public String status() { return status; }

    // ── money ────────────────────────────────────────────────────────────────────────────────────────────────────

    public double subtotal() { double s = 0; for (Line l : lines) s += l.total(); return round(s); }
    public double vat() { return vatApplies ? round(subtotal() * VATConfig.getInstance().getRate()) : 0.0; }
    public double total() { return round(subtotal() + vat()); }
    public double balance() { return round(total() - amountPaid); }

    /** unpaid / partial / paid, from what has been paid against the total (cents). */
    public String paymentStatus() {
        long paid = cents(amountPaid), total = cents(total());
        if (paid <= 0) return "unpaid";
        return paid >= total ? "paid" : "partial";
    }

    /** When the rest must be paid: today plus the terms, only while something is still owed and terms were stated. */
    public LocalDate dueDate(LocalDate today) {
        return cents(balance()) > 0 && termsDays != null ? today.plusDays(termsDays) : null;
    }

    // ── approval ─────────────────────────────────────────────────────────────────────────────────────────────────

    /** Whether receiving an order of this total needs an approval (an approval rule applies). */
    public boolean needsApprovalToReceive() {
        return !lines.isEmpty() && Approvals.ruleFor(Approvals.Subject.PURCHASE_RECEIVE, total()) != null;
    }

    /** What the person must be told before saving, or null. */
    public String statusNotice() {
        if (RECEIVED.equals(status) && needsApprovalToReceive())
            return "This order (" + Approvals.money(total()) + ") needs approval before its stock can be received, so it will be saved as PENDING. "
                 + "Ask for approval, then use Receive on the order.";
        return null;
    }

    // ── checking and building ────────────────────────────────────────────────────────────────────────────────────

    /** Everything wrong with the order as it stands, in plain words; empty means it can be saved. */
    public List<String> problems() {
        List<String> p = new ArrayList<>();
        if (supplierId <= 0) p.add("Choose a supplier.");
        if (lines.isEmpty()) p.add("Add at least one product.");
        if (!PENDING.equals(status) && !RECEIVED.equals(status)) p.add("The status must be pending or received.");
        if (!(amountPaid >= 0) || Double.isInfinite(amountPaid)) p.add("The amount paid cannot be negative.");
        else if (!lines.isEmpty() && cents(amountPaid) > cents(total())) p.add("The amount paid (" + Approvals.money(amountPaid) + ") is more than the order total (" + Approvals.money(total()) + ").");
        if (termsDays != null && (termsDays < 0 || termsDays > MAX_TERMS_DAYS)) p.add("Payment terms must be from 0 to " + MAX_TERMS_DAYS + " days.");
        if (paymentMethod == null || paymentMethod.isBlank()) p.add("Choose how it is paid.");
        return p;
    }

    /**
     * The purchase to save. The status is already adjusted when an approval is needed (see {@link #statusNotice()}).
     * @throws IllegalStateException if {@link #problems()} is not empty
     */
    public Purchase toPurchase(LocalDate today, Integer createdBy) {
        List<String> p = problems();
        if (!p.isEmpty()) throw new IllegalStateException(String.join(" ", p));
        Purchase po = new Purchase();
        po.setSupplierId(supplierId); po.setSupplierName(supplierName);
        po.setSubtotal(subtotal()); po.setVatAmount(vat()); po.setTotalAmount(total());
        po.setAmountPaid(round(amountPaid)); po.setBalance(balance());
        po.setStatus(needsApprovalToReceive() ? PENDING : status);
        po.setPaymentMethod(paymentMethod); po.setPaymentStatus(paymentStatus());
        po.setPaymentTermsDays(termsDays); po.setDueDate(dueDate(today)); po.setExpectedDate(expectedDate);
        po.setNotes(notes == null || notes.isBlank() ? null : notes.trim());
        po.setSupplierInvoiceNo(clean(supplierInvoiceNo)); po.setSupplierEtimsNo(clean(supplierEtimsNo));
        if (createdBy != null) { po.setCreatedBy(createdBy); po.setReceivedBy(RECEIVED.equals(po.getStatus()) ? createdBy : 0); }
        List<PurchaseItem> items = new ArrayList<>();
        for (Line l : lines) {
            PurchaseItem it = new PurchaseItem(l.productId(), l.name(), l.quantity(), l.unitCost());
            it.setSku(l.sku()); it.setLineTotal(l.total());
            items.add(it);
        }
        po.setItems(items);
        return po;
    }

    private static String clean(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    static long cents(double v) { return Math.round(v * 100.0); }
    static double round(double v) { return Math.round(v * 100.0) / 100.0; }

    /** "KES 3,982.95" for the summary labels (whole amounts without decimals). */
    public static String money(double v) { return Approvals.money(v); }

    /** Lower-case label of a status for people: "waiting for delivery" / "received". */
    public static String statusLabel(String s) { return RECEIVED.equals(s) ? "Received" : "partial".equals(s) ? "Part received" : "Waiting for delivery"; }

    @Override public String toString() { return String.format(Locale.ROOT, "PurchaseDraft[%d lines, %s]", lines.size(), money(total())); }
}
