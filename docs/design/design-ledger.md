# Design: the ledger (double-entry books)

**Goes in the repo as** `docs/design/ledger.md`. Capability map item A1.
**Status:** design from reading the source (v12.5). Nothing built, nothing run.
**Depends on:** `design-credit-sales-and-credit-notes.md` (the documents the ledger posts), `design-etims.md` (tax classes). **Do first:** the transaction-safety sweep and the JUnit baseline (capability map B8), because the ledger adds a write path to every money transaction.

## 1. What exists today (checked in the source)

| Fact | Where |
|---|---|
| `accounts` has `code`, `name`, `account_type` (`asset, liability, equity, revenue, expense`), `balance`, `is_active`. Nothing writes `balance`. | `DatabaseManager` |
| `transactions` is an income/expense/transfer log (`amount`, `vat_amount`, `payment_method`, `related_sale_id`, `related_purchase_id`). It is not double-entry: one amount, no debit or credit side. | `DatabaseManager` |
| `expenses` is a separate table with no link to `transactions` or `accounts`. | `DatabaseManager` |
| A sale return writes an `expense` transaction under category "Returns" with payment method hardcoded to cash. | `SaleReturnDAO` |
| **All money is stored as `REAL` (floating point)**, and `Amounts` does not use `BigDecimal`. | schema, `utils/Amounts` |
| `sales` stores totals only (`subtotal`, `discount_amount`, `vat_amount`, `total_amount`); there is no per-line VAT. | schema |
| VAT is one global rate in `VATConfig` (settings `vat_rate`, `vat_enabled`). | `VATConfig` |
| Finance screens are derived summaries; the fabricated "Cash & Bank" figure was removed in v11.19/v11.20. | guide section 11 |

Two consequences drive the design:

1. **Floating point cannot guarantee that a journal balances.** The ledger stores integer minor units (cents) and converts once, at posting, with one documented rounding rule. Source tables keep `REAL`; the ledger does not inherit their drift.
2. **The ledger cannot be reconstructed perfectly from old sales** (no per-line VAT, a changing global rate). So history before the ledger starts is not back-posted line by line. The ledger begins at a **cutover date** with **opening balances**, and earlier history stays as management reports (section 9).

## 2. Decision the owner must make first

Will KaziFlow produce **statutory books**, or sit **beside an accountant's system**? (Depth plan, decision 3.)

| If | Then |
|---|---|
| Statutory books | Full design below, including period lock, no editing of posted entries, trial balance sign-off, audit export. |
| Beside an accountant | Same data model, but add a **chart-of-accounts export and a journal export** (CSV in the accountant's import layout) before period lock. The ledger is then a feeder, and strictness is lower. |

The data model is the same either way. Only the lock and export features differ.

## 3. Principles

1. **Source documents stay the source of truth for operations** (sales, purchases, payments). The journal is generated from them. Nobody edits a journal to fix a sale; they reverse the sale.
2. **A document and its journal are written in the same database transaction.** If the journal cannot be built (an unmapped account, a closed period), the document does not save, and the cashier sees a plain message. No "post later" queue for money events.
3. **Posted means immutable.** Corrections are reversals that point at the original. No `DELETE`, and no `UPDATE` of a posted line. Enforced in the service and by database triggers.
4. **Every ledger figure drills down** to journal lines, and every journal line drills to its source document. A figure that cannot drill is a bug.
5. **Mappings are data.** Which account a product category's income posts to, which account a payment method settles into, which account VAT goes to: all rows in `posting_rules`, edited in Settings. (This is the HMIS sample's four "credit account" settings, generalised; hmis-learnings lesson 5.)
6. **Nothing is invented.** The ledger starts empty. A starter chart of accounts is an opt-in pack the owner chooses and can edit, the same pattern as `DemoDataService`. System accounts that rules require (receivables, payables, VAT output, VAT input, inventory, cost of sales, cash) are created by the setup wizard from what the owner confirms, not silently.

## 4. Data model (additive, from `SchemaMigrations.runAll()`)

```sql
-- Reuse `accounts` (do not create a second chart). Additive columns, idempotent like sales.delivery_charge:
ALTER TABLE accounts ADD COLUMN parent_id INTEGER REFERENCES accounts(id);
ALTER TABLE accounts ADD COLUMN is_system INTEGER NOT NULL DEFAULT 0;      -- referenced by a posting rule: cannot be deactivated
ALTER TABLE accounts ADD COLUMN allow_manual INTEGER NOT NULL DEFAULT 1;   -- 0 for control accounts (receivables, payables)
-- `balance` is deprecated: never read by new code; the Finance screens stop using it.

CREATE TABLE IF NOT EXISTS ledger_periods (
  year INTEGER NOT NULL, month INTEGER NOT NULL,
  status TEXT NOT NULL DEFAULT 'open' CHECK(status IN ('open','closed')),
  closed_by INTEGER REFERENCES users(id), closed_at TIMESTAMP,
  PRIMARY KEY (year, month));

CREATE TABLE IF NOT EXISTS journals (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  journal_number TEXT NOT NULL UNIQUE,                  -- NumberSequence.DocType.JOURNAL ("JNL-0001")
  entry_date TEXT NOT NULL,                             -- local business date, 'YYYY-MM-DD' (this is the accounting date)
  memo TEXT,
  source_type TEXT NOT NULL,                            -- sale, sale_cost, credit_note, purchase, supplier_payment, receipt, expense, payroll, stock_take, manual, opening
  source_id INTEGER,                                    -- NULL for manual and opening
  status TEXT NOT NULL DEFAULT 'posted' CHECK(status IN ('posted','reversed')),
  reversal_of INTEGER REFERENCES journals(id),
  branch_id INTEGER REFERENCES branches(id),            -- nullable; see capability map A15
  created_by INTEGER REFERENCES users(id),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,       -- UTC, system moment of posting
  UNIQUE(source_type, source_id, reversal_of));         -- a source posts once; a reversal posts once

CREATE TABLE IF NOT EXISTS journal_lines (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  journal_id INTEGER NOT NULL REFERENCES journals(id),
  account_id INTEGER NOT NULL REFERENCES accounts(id),
  debit_minor  INTEGER NOT NULL DEFAULT 0 CHECK(debit_minor  >= 0),
  credit_minor INTEGER NOT NULL DEFAULT 0 CHECK(credit_minor >= 0),
  party_type TEXT, party_id INTEGER,                    -- customer or supplier, for subledger drill-down
  memo TEXT,
  CHECK((debit_minor = 0) <> (credit_minor = 0)));      -- exactly one side per line

CREATE TABLE IF NOT EXISTS posting_rules (
  rule_key TEXT NOT NULL,                               -- e.g. 'sale.income', 'tender.cash', 'vat.output'
  scope_type TEXT NOT NULL DEFAULT '',                  -- '', 'category', 'payment_method', 'tax_class', 'expense_category'
  scope_value TEXT NOT NULL DEFAULT '',
  account_id INTEGER NOT NULL REFERENCES accounts(id),
  PRIMARY KEY (rule_key, scope_type, scope_value));
```

- **Minor units:** KES has 2 decimals, so `debit_minor` is cents. The number of decimals comes from `CurrencyService`, not a constant 100.
- **Rounding rule (one place, documented):** convert each source amount to minor units with round half up at the **document line** level, then post the line amounts. If the rounded lines differ from the document total by a cent, the difference goes to a **rounding account** named by a posting rule, and a report lists every rounding entry. It never goes to a revenue line silently.
- **Database guards.** Triggers abort any `UPDATE` or `DELETE` on `journal_lines`, and abort a change of `journals.status` unless it is `posted` to `reversed` with a matching reversal row. A trigger also aborts an insert into a closed period. These are a second wall behind the service; they must be tested on the shipped SQLite version (3.46.1.0) and on the Windows build.
- **Balance check:** `PostingService.post()` asserts `SUM(debit_minor) = SUM(credit_minor)` before commit, and a periodic integrity report re-checks every journal.

## 5. Posting rules by event

Amounts are tax-exclusive on income and cost lines and tax is separate. "Tender account" comes from `posting_rules` keyed by payment method (its `kind` decides the default: cash, mobile money, card, bank, credit).

| Event | Debit | Credit |
|---|---|---|
| Sale, paid by cash, mobile money, card or bank | Tender account (total) | Income by product category (net); VAT output by tax class (VAT) |
| Sale on credit | Accounts receivable (total) | Same credits as above |
| Cost of goods for that sale | Cost of sales (sum of `sale_items.cost_price` times quantity) | Inventory |
| Customer pays an invoice later | Tender account | Accounts receivable |
| Credit note (return of goods, refunded) | Income (net, per line); VAT output (VAT) | Tender account, or receivable if it reduces what the customer owes |
| Credit note cost reversal (goods restocked) | Inventory | Cost of sales |
| Purchase received on account | Inventory (net); VAT input | Accounts payable |
| Supplier payment | Accounts payable | Tender account |
| Expense | Expense account by category; VAT input if claimable | Tender account or payable |
| Payroll run | Salaries expense (gross); employer statutory costs (NSSF, Housing Levy, others, as configured) | PAYE payable; SHIF payable; NSSF payable; Housing Levy payable; net pay payable or tender |
| Stock take adjustment | Stock loss (shrinkage) or Inventory | Inventory or Stock gain |
| Loyalty points redeemed at the till | Loyalty discount (contra income) | Tender or receivable |
| Opening balances (once) | Assets | Liabilities and equity (the difference goes to opening equity) |

Notes:
- **Payroll accounts come from `PayrollTaxConfig` mappings.** The statutory rates stay data; the ledger only receives amounts.
- **Loyalty discount and VAT.** The till currently charges VAT on the full subtotal and then subtracts redeemed points from the VAT-inclusive total, so the discount does not reduce VAT (guide section 11). The posting must follow whatever the till actually charged until the owner decides the treatment (capability map B2). Do not "fix" it inside the ledger.
- **Delivery charges** are income with their own rule key.
- **Batches (FEFO).** Cost of sales uses `sale_items.cost_price`, which the sale snapshots. Cost by batch is a later refinement once valuation (capability map A6) exists.

## 6. Reports (from `journal_lines` only)

| Report | Definition printed on the report |
|---|---|
| Trial balance | As-at date; for every account, total debits, total credits, balance; the report total of debits must equal credits |
| General ledger | One account, date range, opening balance, lines with running balance, link to source |
| Profit and loss | Income minus cost of sales gives gross profit; minus expenses gives net profit; this period against previous period and same period last year |
| Balance sheet | Assets, liabilities, equity as at a date; current-period earnings shown as a line until the year is closed |
| Cash flow | Indirect method from the journals; operating, investing, financing sections defined by account type flags |
| Receivables and payables ageing | From the subledger documents, reconciled to the control accounts |

Each report has period control, compare, drill-down, CSV and printable export, and an honest empty state ("No journals in this period"). Reports use `entry_date`, not `created_at`, so late entries land in the right period.

## 7. Periods and corrections

- **Close a month** (`ledger_periods.status = 'closed'`): requires the trial balance to balance, and (owner-configurable) no unposted sources and no pending approvals for the month. Reopening is an approval (v12.4 engine) with a reason.
- **Posting into a closed month** is blocked. A correction for a closed month is dated in the current open month and says so in its memo.
- **Reversal:** creates a new journal with every line's sides swapped, `reversal_of` pointing at the original, and marks the original `reversed`. A reversal can itself be seen but not edited.
- **Manual journals** are allowed only on accounts with `allow_manual = 1`, need a memo, can carry an attachment (v12.3), and above a configurable size need approval.

## 8. Screens

1. **Settings, Accounting setup wizard:** choose a starter pack or start empty; map accounts for each required rule; choose the cutover date; enter opening balances; confirm. Nothing posts until the owner confirms.
2. **Chart of accounts:** tree, activate, edit names, see balance (computed from journals, not `balance`).
3. **Journals:** list with filters, view lines and source, reverse, new manual journal.
4. **Ledger reports:** the six reports above on the analytics framework (period control, compare, drill).
5. **Periods:** close and reopen.
6. **Posting rules:** a table editor with a "missing mapping" warning that blocks the sale screen from saving if a required rule is unmapped (the cashier sees "Ask the owner to finish accounting setup", never a stack trace).

The existing Finance screens keep working and stay labelled "management view" until the ledger is on.

## 9. Cutover and the old data

1. The owner picks a cutover date (usually the start of a month).
2. Before cutover, nothing is back-posted. The existing management reports continue to read `sales`, `expenses` and `transactions` and are labelled as such.
3. Opening balances at cutover come from the owner (bank, cash, stock value, receivables from Deni and unpaid sales, payables from unpaid purchases, equity). The wizard **proposes** figures from the data (stock value, receivable totals, payables) and shows each with its source, and the owner confirms or changes them. It never writes a proposed figure without confirmation.
4. From the cutover date, every money event posts through `PostingService`.
5. A comparison across the cutover is labelled: before is a management view, after is ledger.
6. Sales that exist but were saved before ledger setup are not posted. A "documents not in the ledger" report lists any document dated on or after cutover that has no journal (this should be empty; if not, it is a bug).

## 10. Concurrency and the existing pattern

- `PostingService.post(conn, ...)` takes the caller's connection and runs inside the caller's transaction. The caller already starts with `NumberSequence.next(...)` as its first statement (which takes the write lock under SQLite WAL); the journal number is allocated the same way, so two PCs posting at once cannot collide or hit `SQLITE_BUSY_SNAPSHOT`.
- The audit writer is separate by design; journals are not written through it.
- Run `TxnRaceProbe` against the new sale path (it measures `SaleDAO` at 0 failures per 300 today) and keep it at 0.

## 11. Checks (written before the code, hand-computed, mutation-tested)

**Worked example 1: a cash sale.** Two items: A, 3 units at 100.00 each; B, 1 unit at 250.00. Subtotal 550.00; VAT 16%: 88.00; total 638.00; paid in cash. Costs: A 60.00, B 150.00. Expected journals (in minor units): sale: Dr Cash 63,800; Cr Income 55,000; Cr VAT output 8,800. Cost: Dr Cost of sales 33,000 (3 times 60.00 plus 150.00); Cr Inventory 33,000. Trial balance debits and credits are both 96,800.

**Worked example 2: rounding.** Three lines of 33.33 with VAT 16% each: per-line VAT 5.3328 rounds to 5.33; lines 99.99 net, 15.99 VAT, total 115.98; the document total computed on the whole (99.99 times 1.16 = 115.9884, rounds to 115.99) differs by one cent. Expected: the one cent goes to the rounding account, appears on the rounding report, and the journal balances.

**Worked example 3: reversal.** Reverse example 1: every line mirrored; the account balances return to their pre-sale values; the original shows `reversed`; reversing it again is rejected.

**Checks to write:** every event row of the table in section 5 (including credit and credit-note cases); balanced-by-construction on 10,000 randomised documents; period close and the closed-period block; trigger enforcement (direct SQL `UPDATE` and `DELETE` on a posted line fails); two PCs posting concurrently; cutover opening balances (trial balance zero); every report line drills to rows whose sum equals it; the 7-time-zone run (entry date is a local business date, so a sale at 23:30 East Africa Time lands on that day, not the next UTC day).

**Mutations to confirm are caught:** allow an unbalanced post; skip the balance assertion; allow editing a posted line; post into a closed period; reverse without mirroring a side; round per document instead of per line; drop `UNIQUE(source_type, source_id, reversal_of)` and post a sale twice; use `created_at` instead of `entry_date` in a report; read `accounts.balance` in a report.

## 12. Build order

| Step | Content | Done when |
|---|---|---|
| L1 | Schema, `PostingService`, rounding rule, triggers, manual journal, trial balance and general ledger, no automatic posting | Examples 2 and 3 and the trigger checks pass |
| L2 | Setup wizard, posting rules editor, opening balances, cutover | An empty database and a populated legacy copy both cut over with a zero trial balance |
| L3 | Sales and cost of sales posting, credit notes (after the credit design) | Example 1 passes through the real `SaleDAO.save`; `TxnRaceProbe` stays 0 |
| L4 | Purchases, supplier payments, expenses, customer receipts | Payables and receivables reports reconcile to the control accounts |
| L5 | Payroll posting | A payroll run's journal equals the payslips' totals |
| L6 | P&L, balance sheet, cash flow, period close and approvals | The balance sheet balances on every test dataset |
| L7 | Exports for an accountant | Re-importable CSV with a documented layout |

## 13. Risks and what is not verified

- **Not built, not run.** I read the schema and the DAOs; I did not read `SalesView` checkout, `FinanceView`, `ExpenseView` or `PayrollDAO` line by line, so the posting table assumes how they compute totals and must be checked against each before coding.
- **Floating-point sources.** A sale's stored `total_amount` may already differ from the sum of its lines by cents. L3 must measure how often on real data before choosing the rounding policy.
- **Triggers on Windows.** Untested; confirm on the installed build.
- **Performance.** A trial balance over 1,000,000 lines should open in under a second with indexes on `(account_id, journal_id)` and `entry_date`; this must be measured, not assumed.
- **Statutory fitness.** Producing statutory books may bring audit, retention and signature expectations. Check with an accountant and KRA guidance before claiming the books are compliant.
- **Reference points used for the design:** Odoo creates the journal entries for every transaction automatically and offers an inalterability check and year-end closing; Zoho Books includes a chart of accounts and manual journals even on its free plan; QuickBooks Online limits the chart to 250 accounts on lower plans. These shaped the scope, not the structure.
