# Design: credit sales, receivables and credit notes

**Goes in the repo as** `docs/design/credit-sales-and-credit-notes.md`. Capability map items A2 and A3 (with C1 and C8 touch points).
**Status:** design from reading the source (v12.5). Nothing built, nothing run.
**Builds before** the ledger postings (`design-ledger.md`, L3) and before eTIMS credit notes (`design-etims.md`, E3). It does **not** need the ledger to start: receivables, ageing and credit notes are useful on their own.

## 1. What exists today (checked in the source)

| Fact | Where |
|---|---|
| `payment_methods.kind` already allows `credit` ("Credit (pay later)") and `cheque`. **No code treats the `credit` kind differently** (a search for `Kind.CREDIT` and `isCredit` finds nothing outside the enum). Picking it today records an ordinary completed sale. | `PaymentMethods`, `DatabaseManager` |
| A sale has one `payment_method` and one `amount_paid`. There are no split tenders. | `sales` schema, `SaleDAO.saveOnce` |
| `sales.status` is a CHECK of `completed, refunded, pending`. | schema |
| `customers` has `name, phone, email, address, total_purchases`. No credit limit, no payment terms, no balance, no KRA PIN. | schema |
| Deni is separate: `deni_entries` (`customer_id` optional, free-text `name`, `amount`, `paid`, `status`, `due_date`) and `deni_payments` (amount, note, time). Not linked to sales. Payments are not numbered, cannot be reversed, and have no allocation. | `DeniDAO` |
| `DeniDAO.delete` hard-deletes an entry and (by `ON DELETE CASCADE`) its payments. This conflicts with the owner's "nothing is deleted" instruction. | `DeniDAO` |
| A return (`SaleReturnDAO.processReturn`) is **one product line at a time**: inserts a `sale_returns` row, adds the quantity back to `products.stock_quantity`, and inserts an expense transaction with the payment method **hardcoded to cash**. | `SaleReturnDAO` |
| The Javadoc says a fully returned sale is marked `refunded`. **The code I read does not update `sales.status`.** | `SaleReturnDAO` |
| A sale reduces stock through `updateStock`, which also dispenses batches (FEFO) on a **separate connection with exceptions ignored**. A return does **not** restore batch quantities. Batch totals and product stock can drift apart. | `SaleDAO`, `SaleReturnDAO` |
| Returns have no VAT, no credit note document, no approval, and no limit check against what was sold. | `SaleReturnDAO` |
| `NumberSequence` has `SALE_RETURN` ("RET-") and `ETIMS_LOCAL`, but no credit note or receipt type. | `NumberSequence` |

## 2. Decisions this design makes (owner can overrule)

1. **A credit sale is still a `sales` row.** No second "invoices" table. A credit sale has `status = 'completed'` (goods left, income is earned) and a payment state that is **derived**, not stored: `paid`, `part_paid`, `unpaid`, `overdue`. Derived because a stored status drifts (the project rule: a number on screen is real). Adding a CHECK value would also force a table rebuild.
2. **Money received later is its own record** (`customer_receipts`), allocated to documents by `receipt_allocations`. A receipt can be reversed.
3. **Deni stays and becomes a receivable source.** Existing entries are not converted or deleted. The ageing report reads two sources: credit sales and Deni entries. New Deni payments go through the same receipts and allocations. `DeniDAO.delete` becomes "void with a reason".
4. **Returns are replaced by credit notes for all new work.** Old `sale_returns` stay readable and counted. A report unions both.
5. **Split tender is out of scope here** (a deposit plus a balance on credit is modelled as a credit sale plus an immediate receipt in the same transaction).

## 3. Data model (additive, from `SchemaMigrations.runAll()`)

```sql
ALTER TABLE customers ADD COLUMN credit_limit REAL;            -- NULL = no limit set; 0 = no credit allowed
ALTER TABLE customers ADD COLUMN terms_days INTEGER;           -- NULL = use the default from settings
ALTER TABLE customers ADD COLUMN kra_pin TEXT;                 -- shared with the eTIMS design
ALTER TABLE sales ADD COLUMN due_date TEXT;                    -- local business date; set for credit sales

CREATE TABLE IF NOT EXISTS customer_receipts (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  receipt_number TEXT NOT NULL UNIQUE,                         -- NumberSequence.DocType.CUSTOMER_RECEIPT ("RCT-0001")
  customer_id INTEGER REFERENCES customers(id),
  customer_name TEXT NOT NULL,                                 -- snapshot, as sales do
  amount REAL NOT NULL CHECK(amount > 0),
  payment_method TEXT NOT NULL REFERENCES payment_methods(code),
  reference TEXT,                                              -- M-Pesa code, cheque number, bank reference
  received_on TEXT NOT NULL,                                   -- local business date
  status TEXT NOT NULL DEFAULT 'posted' CHECK(status IN ('posted','reversed')),
  reversal_reason TEXT, reversed_by INTEGER REFERENCES users(id), reversed_at TIMESTAMP,
  received_by INTEGER REFERENCES users(id),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);

CREATE TABLE IF NOT EXISTS receipt_allocations (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  receipt_id INTEGER NOT NULL REFERENCES customer_receipts(id),
  target_type TEXT NOT NULL CHECK(target_type IN ('sale','deni')),
  target_id INTEGER NOT NULL,
  amount REAL NOT NULL CHECK(amount > 0),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
-- Balance of a document = its total minus allocations from POSTED receipts minus applied credit notes. Never stored.

CREATE TABLE IF NOT EXISTS credit_note_reasons (
  code TEXT PRIMARY KEY, label TEXT NOT NULL, restock_default INTEGER NOT NULL DEFAULT 1,
  active INTEGER NOT NULL DEFAULT 1, sort_order INTEGER NOT NULL DEFAULT 100);   -- starts EMPTY; opt-in starter list

CREATE TABLE IF NOT EXISTS credit_notes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  credit_note_number TEXT NOT NULL UNIQUE,                     -- NumberSequence.DocType.CREDIT_NOTE ("CN-0001"), serial, no gaps
  sale_id INTEGER NOT NULL REFERENCES sales(id),
  sale_number TEXT NOT NULL,
  kind TEXT NOT NULL CHECK(kind IN ('partial','full')),
  reason_code TEXT REFERENCES credit_note_reasons(code),
  reason_note TEXT,
  subtotal REAL NOT NULL, vat_amount REAL NOT NULL, total_amount REAL NOT NULL,
  settlement TEXT NOT NULL CHECK(settlement IN ('refund','reduce_balance','customer_credit')),
  refund_method TEXT REFERENCES payment_methods(code),         -- required when settlement = 'refund'
  approved_by INTEGER REFERENCES users(id),
  created_by INTEGER REFERENCES users(id),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);

CREATE TABLE IF NOT EXISTS credit_note_items (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  credit_note_id INTEGER NOT NULL REFERENCES credit_notes(id),
  sale_item_id INTEGER NOT NULL REFERENCES sale_items(id),
  product_id INTEGER NOT NULL REFERENCES products(id),
  quantity REAL NOT NULL CHECK(quantity > 0),
  unit_price REAL NOT NULL, vat_amount REAL NOT NULL, line_total REAL NOT NULL,
  restock INTEGER NOT NULL DEFAULT 1);
```

Also: `NumberSequence.DocType` gains `CUSTOMER_RECEIPT` and `CREDIT_NOTE`. Credit note numbers must be serial (KRA's rule for credit and debit notes, per its eTIMS implementation material), so they are allocated inside the same transaction as the credit note and roll back with it.

Settings (data, not code): default payment terms in days; ageing buckets (default 1 to 30, 31 to 60, 61 to 90, 91+, plus Current); whether a credit sale to a customer over their limit is blocked or needs approval; whether an overdue balance blocks new credit.

## 4. The credit sale at the till

1. The cashier picks a tender whose `kind` is `credit`. **A customer must be selected** (no walk-in credit). If none, the till says "Choose a customer for a credit sale."
2. The till shows the customer's **current balance, limit and oldest overdue amount** before confirming.
3. If balance plus this sale exceeds the limit, or the customer has an overdue amount and the setting says so, the sale **cannot finish** unless an approver clears it through the v12.4 engine (a new `Subject`: credit override). The request names the customer, amounts and who asked.
4. On confirm, one transaction (starts with `NumberSequence.next`, the write lock): save the sale with `payment_method = credit`, `amount_paid = 0`, `due_date = sale date + terms`; save items; reduce stock (see section 8 on batches); if the cashier took a deposit, create a receipt and an allocation for it in the same transaction.
5. The receipt prints "On credit, due DD/MM/YYYY" and the remaining balance. It never says "PAID".
6. Nothing in this flow changes the sale's total or VAT. Credit is a payment arrangement, not a price.

## 5. Receiving a payment

- **Receive payment** dialog: customer, amount, method, reference (M-Pesa code or cheque number), date. The dialog lists the customer's open documents (credit sales and Deni entries) oldest first.
- **Allocation:** default is oldest first. The cashier can edit amounts. The sum of allocations cannot exceed the receipt, and no allocation can exceed a document's balance. **Any unallocated remainder is kept as customer credit** (shown, usable later), never discarded.
- **Reversal:** a posted receipt is reversed with a reason (approval above a configurable amount). Its allocations stop counting, so the documents' balances return. The receipt number stays in the record.
- **M-Pesa:** a receipt with an M-Pesa reference is a candidate for matching in bank reconciliation (capability map A8).
- **Existing Deni payments** are shown in the same history. They are not rewritten.

## 6. Ageing and statements

- **As-at date control** (default today). Buckets from settings. Based on `due_date` (days past due), as QuickBooks does; a customer with no due date uses sale date plus the default terms.
- **Summary** (per customer, per bucket, totals) and **detail** (per document). Every figure drills to documents; the total equals the sum of customer balances.
- **Customer statement:** opening balance, documents and receipts and credit notes in date order, closing balance, an "overdue" section. Printable, and sendable by SMS or email (Africa's Talking has two failing JUnit tests today, so test before relying on it).
- **Reminders:** manual first. A `reminder_log` records who was reminded, how, with which text, when. Automatic reminders come later and are off by default.
- **Credit exposure** on the customer record: balance, limit, headroom, oldest overdue.

## 7. Credit notes

### 7.1 When a credit note is created
From the sale in Sales History ("Return or credit"), and from the customer's document list. It replaces the single-line return dialog.

### 7.2 What the cashier does
1. Pick the original sale.
2. For each line, enter the quantity being returned or credited. The dialog shows **sold, already credited, and available**. It will not accept more than available.
3. Choose a reason (from the reasons list) and add a note.
4. Choose what happens to the money:
   - **Refund** now, with the refund method (cash, M-Pesa, bank, per the payment methods list; never hardcoded).
   - **Reduce balance** (if the sale was on credit and is unpaid).
   - **Customer credit** (kept for a later sale).
5. Choose per line whether the goods go back to stock.
6. Above the configured amount, an approver must clear it (v12.4 engine).

### 7.3 What the system does (one transaction, first statement allocates the number)
1. Allocate `CN-xxxx` through `NumberSequence`.
2. Validate: for each line, `quantity <= sold quantity - sum of earlier credit note quantities for that sale line`. A credit note cannot be created twice for the same quantity (checked inside the transaction, so two PCs cannot both succeed).
3. Compute amounts: `unit_price` is the **price the customer actually paid on that line** (the stored sale line, after any line discount), not today's price.
4. Compute VAT (section 7.4).
5. Insert the credit note and items.
6. Restock selected lines, **including batch quantities for batch-tracked products** (section 8).
7. Settle: for a refund, record the refund against the chosen method; for reduce balance, reduce the document's balance; for customer credit, create an unallocated receipt-like credit record.
8. Set `sales.status = 'refunded'` only when every line is fully credited (the old Javadoc promised this and the code never did it).
9. Queue the eTIMS credit note if the business is transmitting (`design-etims.md`, E3).
10. Audit entry with the credit note number, the user, the approver.

### 7.4 VAT on a credit note
- **Today:** a sale stores only a total `vat_amount`, and VAT is a single global rate that can change. A credit note must not use today's rate. Until each line stores its own tax class and VAT (the eTIMS design, E1), compute the line's VAT as the credit line's net amount times the **original sale's own** VAT-to-taxable-base ratio, the same rule the analytics engine already uses.
- **Before coding, read `SalesView` checkout** to confirm exactly how `subtotal`, `discount_amount` (loyalty) and `vat_amount` relate, because the guide says VAT is charged on the full subtotal and the loyalty discount is subtracted afterwards. The credit-note formula must reproduce the sale's own arithmetic in reverse. This is not verified here.
- **After E1:** each credit line uses the stored tax class and VAT of the sale line, proportionally by quantity.
- A **full** credit note is exactly the sale's lines, VAT and delivery charge (if credited), so it reverses the sale to the cent.
- A **debit note** mirrors this (for under-charging) and is built after credit notes, not before.

### 7.5 What stays and what changes
- Existing `sale_returns` rows remain. The Returns report reads both.
- `SaleReturnDAO.processReturn` stays in the code but the dialog that calls it is replaced; it is marked deprecated, not deleted (owner instruction).
- Old returns were recorded as cash expenses; they are not re-labelled. The reports say "recorded as cash at the time".

## 8. Batches and the stock side effect (found during this review)

- A sale dispenses batches through `BatchDAO.dispenseFefo` on a **different connection**, inside a try block that **ignores any failure**. If it fails, the sale still saves and batch quantities no longer match product stock. A return restores only `products.stock_quantity`.
- Credit notes must restore batch quantities in the **same transaction** (reverse the FEFO allocation of the original sale: the sale needs to record which batches it dispensed; today it does not), or the batch module needs a "reconcile batches" report that shows drift. Choose one and test it. Until then, the design says: **block restock of batch-tracked products from a credit note unless the original dispensing is recorded**, and show a clear message. (This is a decision: block or accept drift. I recommend block, because silent drift is the project's recurring bug.)
- The sale-side swallowed failure is a separate bug and should be fixed in the transaction-safety sweep.

## 9. Interaction with other work

| With | How |
|---|---|
| Ledger | Credit sale posts Dr receivables; receipts post Dr tender, Cr receivables; credit notes post per `design-ledger.md` section 5. Receivables control account must equal the ageing total. |
| eTIMS | Credit notes queue as `CREDIT_NOTE` documents referencing the original invoice, validated against the original quantities. A credit note for a sale that was never transmitted is flagged, not sent. |
| Approvals | New Subjects: credit override, credit note above a limit, receipt reversal above a limit. |
| Analytics | Net sales subtracts credit notes in the period they are created (as it did with refunds); receivables ageing becomes a Finance tab; the cash figures use the refund method. |
| Mobile | A credit sale can create a release or delivery task (see the mobile design). The task is not a payment. |
| Customers screen | New tab: balance, limit, terms, open documents, receipts, statements, reminders. |

## 10. Screens

1. **Till:** credit tender, customer prompt, balance and limit banner, deposit field, approval prompt.
2. **Receive payment** dialog with allocation grid.
3. **Receivables** page (Finance or Sales): ageing summary and detail, as-at date, drill, export.
4. **Customer statement** view with print, SMS, email.
5. **Credit note** dialog (replaces the return dialog) and a credit notes list with filters and totals.
6. **Settings, Credit:** default terms, buckets, block rules, reasons, approval thresholds, reminder text.
7. **Deni:** the existing screen continues, with "Receive payment" going through the same dialog and "Delete" replaced by "Void".

## 11. Checks (hand-computed before the code; mutation-tested)

**Example A: ageing.** As-at 2026-12-31. Customer X: invoice 1, 1,000.00, due 2026-12-20 (11 days past due, bucket 1 to 30); invoice 2, 2,500.00, due 2026-11-15 (46 days, bucket 31 to 60), part paid 500.00 so balance 2,000.00; invoice 3, 700.00, due 2027-01-10 (not yet due, Current). Expected: Current 700.00; 1 to 30: 1,000.00; 31 to 60: 2,000.00; total 3,700.00. A receipt of 1,200.00 allocated oldest first (oldest means earliest due date, so invoice 2 first) reduces invoice 2 from 2,000.00 to 800.00 and leaves the other two untouched: Current 700.00; 1 to 30: 1,000.00; 31 to 60: 800.00; total 2,500.00. Reversing that receipt returns the table to the first state (total 3,700.00).

**Example B: partial credit note.** Original sale: 10 units at 120.00 (net 1,200.00), VAT 16% = 192.00, total 1,392.00. Credit 4 units: net 480.00; VAT 76.80; total 556.80. Remaining creditable: 6 units. A second credit note for 7 units is rejected; for 6 units it succeeds (net 720.00, VAT 115.20, total 835.20), and the sale becomes `refunded`. Both credit notes total net 1,200.00, VAT 192.00, total 1,392.00, equal to the sale.

**Example C: concurrency.** Two PCs credit the last 6 units at the same time. Exactly one succeeds; the other gets the "already credited" message; stock increases once.

**Checks to write:** limit and overdue rules; approval path (blocked without approval, passes with); deposit on a credit sale; allocation cannot exceed receipt or balance; overpayment kept as credit; reversal restores balances; Deni entries appear in ageing and accept receipts; Deni void keeps its history; credit-note numbers have no gaps after a rolled-back attempt; refund method is the chosen one (not cash); batch restock behaviour per the decision in section 8; `sales.status` becomes `refunded` only on full credit; the 7-time-zone run for due dates (they are local business dates).

**Mutations to confirm are caught:** allow credit sale with no customer; ignore the limit; allocate more than the balance; stored status instead of derived; reverse a receipt without removing allocations; credit more than available; use today's VAT rate instead of the sale's; hardcode cash on refund; skip the number rollback; credit twice under concurrency; read `created_at` (UTC) for a due-date bucket.

## 12. Build order

| Step | Content | Done when |
|---|---|---|
| R1 | Schema, `Receivables` service (balances derived), receipts and allocations, Deni integration, ageing page | Example A passes against real SQLite |
| R2 | Credit tender at the till, customer limits and terms, approval Subject, receipt text | A credit sale then a part payment ages correctly; limit blocks as configured |
| R3 | Statements and reminders log (manual send) | Statement balance equals the ageing balance |
| R4 | Credit notes (service, dialog, restock, settlement), with the batch decision | Examples B and C pass; `TxnRaceProbe` stays 0 |
| R5 | Reports union old returns and credit notes; Customers tab; Settings, Credit | Reports reconcile to rows |
| R6 | Ledger postings and eTIMS hooks | Control accounts equal ageing; credit notes queued |

## 13. What is not verified

- Nothing was built or run. I did not read `SalesView` (the till), `CustomersView`, `DeniView`, `SalesHistoryView` or `BatchDAO` in full. The till's exact VAT, discount and delivery arithmetic must be read before section 7.4 is coded.
- The "refunded" mismatch and the batch behaviour come from reading `SaleReturnDAO`, `SaleDAO.updateStock` and `BatchDAO`'s call site; the batch code itself was not opened.
- Practices (ageing buckets by due date, credit notes referencing the original, serial numbering) follow QuickBooks, Zoho Books, Odoo and KRA material found during research; Kenyan business practice for credit terms in hardware should be confirmed with a real customer.
