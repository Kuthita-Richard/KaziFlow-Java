package com.kaziflow.models;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class Purchase {
    private int id;
    private String purchaseNumber;
    private int supplierId;
    private String supplierName;
    private double subtotal;
    private double vatAmount;
    private double totalAmount;
    private double amountPaid;
    private double balance;
    private String status;          // pending / received / partial
    private String paymentMethod;   // cash / mpesa / bank transfer / credit
    private String paymentStatus;
    private String paymentTerms;    // e.g. "Net 30", "Cash on Delivery"
    private LocalDate dueDate;
    private String notes;
    private int receivedBy;
    private LocalDateTime createdAt;
    private int createdBy;
    private List<PurchaseItem> items = new ArrayList<>();

    public Purchase() {}

    // Getters & Setters
    public int getId() { return id; }
    public void setId(int id) { this.id = id; }
    public String getPurchaseNumber() { return purchaseNumber; }
    public void setPurchaseNumber(String purchaseNumber) { this.purchaseNumber = purchaseNumber; }
    public int getSupplierId() { return supplierId; }
    public void setSupplierId(int supplierId) { this.supplierId = supplierId; }
    public String getSupplierName() { return supplierName; }
    public void setSupplierName(String supplierName) { this.supplierName = supplierName; }
    public double getSubtotal() { return subtotal; }
    public void setSubtotal(double subtotal) { this.subtotal = subtotal; }
    public double getVatAmount() { return vatAmount; }
    public void setVatAmount(double vatAmount) { this.vatAmount = vatAmount; }
    public double getTotalAmount() { return totalAmount; }
    public void setTotalAmount(double totalAmount) { this.totalAmount = totalAmount; }
    public double getAmountPaid() { return amountPaid; }
    public void setAmountPaid(double amountPaid) { this.amountPaid = amountPaid; }
    public double getBalance() { return balance; }
    public void setBalance(double balance) { this.balance = balance; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(String paymentMethod) { this.paymentMethod = paymentMethod; }
    public String getPaymentStatus() { return paymentStatus; }
    public void setPaymentStatus(String paymentStatus) { this.paymentStatus = paymentStatus; }
    public String getPaymentTerms() { return paymentTerms; }
    public void setPaymentTerms(String paymentTerms) { this.paymentTerms = paymentTerms; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public int getReceivedBy() { return receivedBy; }
    public void setReceivedBy(int receivedBy) { this.receivedBy = receivedBy; }
    public int getCreatedBy() { return createdBy; }
    public void setCreatedBy(int createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public List<PurchaseItem> getItems() { return items; }
    public void setItems(List<PurchaseItem> items) { this.items = items; }
    public int getItemCount() { return items != null ? items.size() : 0; }

    // ── Added in v12.5 (what the order screens always asked for but the table could not keep) ──
    private Integer paymentTermsDays;     // days allowed to pay after the order; null = not stated
    private LocalDate expectedDate;       // when the goods are expected (NOT the payment due date)
    private String supplierInvoiceNo;     // the supplier's own invoice number, as printed
    private String supplierEtimsNo;       // the eTIMS invoice number printed on the supplier's invoice (for claiming input VAT)
    public Integer getPaymentTermsDays() { return paymentTermsDays; }
    public void setPaymentTermsDays(Integer d) { this.paymentTermsDays = d; }
    public LocalDate getExpectedDate() { return expectedDate; }
    public void setExpectedDate(LocalDate d) { this.expectedDate = d; }
    public String getSupplierInvoiceNo() { return supplierInvoiceNo; }
    public void setSupplierInvoiceNo(String s) { this.supplierInvoiceNo = s; }
    public String getSupplierEtimsNo() { return supplierEtimsNo; }
    public void setSupplierEtimsNo(String s) { this.supplierEtimsNo = s; }
}
