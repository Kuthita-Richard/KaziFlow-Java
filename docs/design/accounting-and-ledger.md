# Accounting and the ledger: what it is, what the market has, where KaziFlow stands

**Goes in the repo as** `docs/design/accounting-and-ledger.md`.
**Based on:** v12.9 code (the `v12_12` zip), and research on QuickBooks, Xero, Zoho Books, Odoo, Sage, TallyPrime and NetSuite.

---

## 1. The short answer

- KaziFlow has **good records of what happened** (sales, purchases, expenses, payroll runs) but **no books**. There is no ledger.
- Every accounting product reviewed is built on a ledger. It is the one part KaziFlow lacks and the one part a buyer's accountant will ask about first.
- Because there is no ledger, KaziFlow also cannot produce a balance sheet, close a month, reconcile a bank, or show true cash. Those are not separate gaps; they all follow from the missing ledger.
- The work is large but well understood. The order is: credit sales and credit notes first (the documents), then the ledger, then reconciliation and eTIMS.

---

## 2. What "accounting" means inside an ERP

Think of five layers. Each depends on the one above it.

| Layer | What it is | Examples |
|---|---|---|
| 1. Documents | Things that happen in the business | Sale, credit sale, return, supplier bill, payment, expense, payroll run |
| 2. The ledger | The record that turns every document into balanced entries | Chart of accounts, journals, opening balances, periods |
| 3. Statements | Reports read from the ledger | Trial balance, profit and loss, balance sheet, cash flow |
| 4. Controls | Rules that make the books trustworthy | Audit trail, approvals, period lock, bank reconciliation |
| 5. Compliance | Rules from the tax authority | VAT return, eTIMS, PAYE and other payroll returns |

Extras that sit on the ledger: fixed assets and depreciation, budgets, multi-currency, multiple branches or companies.

---

## 3. How the ledger works (one worked example)

A ledger records every event as **two sides that must be equal**: money going in one place (a debit) and coming from another (a credit).

**A customer buys 3 units of A at KES 100 and 1 unit of B at KES 250, pays cash. VAT is 16%. The goods cost you KES 60 each (A) and KES 150 (B).**

| Entry | Debit | Credit |
|---|---|---|
| Sale | Cash 638.00 | Sales income 550.00; VAT payable 88.00 |
| Cost of the goods | Cost of sales 330.00 | Inventory 330.00 |

**The customer then returns 1 unit of A.** A credit note reverses part of it:

| Entry | Debit | Credit |
|---|---|---|
| Credit note | Sales income 100.00; VAT payable 16.00 | Cash 116.00 |
| Goods back in stock | Inventory 60.00 | Cost of sales 60.00 |

**What the books now say** (movements): Cash 522 in; Sales income 450; VAT owed 72; Cost of sales 270. Profit = 450 minus 270 = **KES 180**. Total debits equal total credits (792 each).

The five rules that make a ledger trustworthy:
1. **Balanced.** Debits equal credits, always, or the entry is refused.
2. **Automatic.** Every document posts its own entries; nobody types them for normal business.
3. **Immutable.** A posted entry is never edited or deleted. A mistake is fixed by a **reversal** that points at the original.
4. **Dated and lockable.** Each entry belongs to a month; a closed month cannot be changed.
5. **Traceable.** Every figure on a report opens to its journal lines, and every line opens to the document that caused it.

---

## 4. What the market has

A ✓ means I found explicit evidence on the product's own pages or in reviews. A dot means not found in this research, not that the product lacks it. Some features need a higher plan. Q QuickBooks, X Xero, Z Zoho Books, O Odoo, S Sage, T TallyPrime, N NetSuite.

| Capability | Q | X | Z | O | S | T | N | KaziFlow today |
|---|---|---|---|---|---|---|---|---|
| Chart of accounts | ✓ | · | ✓ | ✓ | · | · | ✓ | **Absent** (an unused table) |
| Journals and general ledger | ✓ | · | ✓ | ✓ | · | · | ✓ | **Absent** |
| Automatic postings from every document | · | · | · | ✓ | · | ✓ | ✓ | **Absent** |
| Financial statements (P&L, balance sheet) | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | **Partial**: management P&L only |
| Period close and lock dates | ✓ | · | ✓ | ✓ | · | · | ✓ | **Absent** |
| Audit trail | ✓ | · | ✓ | ✓ | · | ✓ | ✓ | **Built** (see weakness below) |
| Approval workflows | ✓ | · | ✓ | · | · | · | ✓ | **Partial**: engine good, 2 actions gated |
| Bank feeds and reconciliation | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | **Absent** |
| Credit notes | · | ✓ | ✓ | · | · | ✓ | · | **Absent** |
| Receivables ageing and reminders | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | · | **Partial**: a total and an overdue alert |
| Supplier bills and payables | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | · | **Built** (strongest area) |
| Fixed assets | ✓ | ✓ | ✓ | ✓ | · | · | ✓ | **Absent** |
| Budgets | ✓ | · | ✓ | ✓ | ✓ | ✓ | · | **Absent** |
| Multi-currency | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | **Partial**: display only |
| Multi-company / consolidation | · | · | ✓ | ✓ | · | ✓ | ✓ | **Absent** |
| VAT return in the tax authority's format | · | · | ✓ | ✓ | ✓ | ✓ | · | **Partial**: a summary |
| eTIMS transmission to KRA | · | · | ✓ | ✓ | · | ✓ | · | **Absent** (local numbers only) |
| Inventory valuation posting to the books | ✓ | · | · | ✓ | · | ✓ | ✓ | **Partial**: cost stored, nothing posts |
| Payroll posting to the books | ✓ | ✓ | ✓ | ✓ | · | ✓ | · | **Partial**: payroll runs exist |

Reading the table: **every product has a ledger and statements; only some of the extras are universal.** The ledger, bank reconciliation and period close are the true basics.

Two Kenya-specific points:
- TallyPrime, Zoho Books and Odoo each transmit to KRA's eTIMS. TallyPrime's Kenya pages list steel and hardware businesses among its customers.
- A product without eTIMS is increasingly hard to sell to a VAT-registered business.

---

## 5. Where KaziFlow stands, layer by layer

| Layer | Status | What is true |
|---|---|---|
| 1. Documents | **Strong in places** | Purchases and payables are well built (17 commits, 117 dedicated checks). Cash sales and receipts work. **Credit sales do not**: the `credit` tender records a fully paid sale. Returns are one line at a time, always booked as cash, with no VAT and no credit note. |
| 2. Ledger | **Absent** | No journals, no postings, no periods. `accounts` is an unused table. `TransactionDAO.save` has no callers. Money is stored as floating-point `REAL`, which cannot guarantee a balanced entry. |
| 3. Statements | **Management view only** | Profit and loss from sales and expenses, with period compare and drill-down. No balance sheet, no trial balance, no cash flow statement. "Cash & Bank" is an estimate. |
| 4. Controls | **Mixed** | Audit trail and approvals are real. But the audit chain does not detect deleted newest rows (tested), there is no period lock, and no reconciliation. |
| 5. Compliance | **Partial and one rule wrong** | VAT summary is real. eTIMS is honest labelling only. Payroll PAYE deducts too much because housing levy is not taken off taxable pay by default (KRA lists it as deductible); at KES 100,000 gross that is KES 450 a month. |

---

## 6. The ledger KaziFlow needs

**Decision first (owner):** produce **statutory books**, or sit **beside an accountant's system**? The data model is the same; the strictness differs.

**Build (in this order):**
1. **Documents the ledger will post.** Credit sales with receipts and allocations, ageing, customer credit limits; credit notes that replace one-line returns. Details: `design-credit-sales-and-credit-notes.md`.
2. **Ledger foundation.** Integer-cent journals, structured chart of accounts, posting rules stored as data, immutable posted entries with reversals, database triggers as a second wall. Details: `design-ledger.md`.
3. **Automatic postings** for sales, cost of sales, returns, purchases, supplier payments, expenses, payroll, stock-take adjustments.
4. **Cutover and opening balances.** The ledger starts at a date the owner chooses; earlier history stays as management reports, because old sales lack per-line VAT.
5. **Statements and period close.** Trial balance, general ledger, P&L, balance sheet, cash flow; month close with an approval to reopen.
6. **Bank and M-Pesa reconciliation**, then **eTIMS** (tax classes, a queue that survives failures, KRA sandbox).
7. Later: fixed assets, budgets, branch consolidation.

**What each step must prove before it counts as done:**
- A hand-computed example passes against real SQLite (like the one in section 3).
- A deliberate bug in the code is caught by a check (mutation test).
- Every report figure opens to the rows that make it.

---

## 7. Kenyan rules the books must support

Checked against KRA publications, PwC and EY tax summaries and law-firm notes, as at December 2026. Tax law changes every year (the Finance Act 2026 was assented on 23 June 2026 and mostly took effect on 1 July 2026), so every rate and date below must be **data with an effective date**, never code.

| Area | What the rule is | What the system must do |
|---|---|---|
| **VAT return** | Monthly, due with payment on or before the 20th of the following month, filed on iTax (VAT3 template). A nil return is still due. General rate 16%, a zero rate for listed supplies, and exempt supplies. Output VAT minus input VAT is payable. | Tax classes (standard, zero-rated, exempt) on products and lines; a VAT3 report with the lines behind it; a "nil month" prompt. |
| **Input VAT needs an e-invoice** | Input VAT is claimable only when the supplier issued a valid electronic tax invoice (eTIMS). | Capture the supplier's eTIMS number on purchases (v12.5 does) and list expenses that lack one. |
| **Withholding tax (when you pay)** | The payer deducts and remits by the 20th of the following month. Resident rates published by KRA: management, professional and training fees 5%; contractual fees 3%; rent of immovable property 10%. Dividend rates differ between sources (5% or 10%), so treat all as data. The 2026 WHT Rules (effective 28 August 2026) changed procedure, not rates. Finance Act 2026 made card interchange and merchant fees subject to WHT and reintroduced 1.5% on scrap metal sales. | A WHT rate table; supplier payments that deduct and record WHT payable; a monthly WHT return; certificates for suppliers. |
| **Withholding tax (when you are paid)** | KRA's FAQ lists a 0.5% withholding on supplies of goods to a public entity. A hardware business selling to government would receive 99.5% of the invoice. | A "WHT receivable" account and a receipt screen that records tax withheld by the customer. Confirm the rate and scope with KRA. |
| **Record keeping** | Taxpayers keep records for at least five years (Tax Procedures Act s.23). | Records are never purged; backups and archive; the ledger's immutability supports this. |
| **Company accounts** | A company must keep proper accounting records and prepare annual financial statements (Companies Act 2015). A private company lodges them within nine months of year end. Small companies (for example turnover up to KES 50 million, subject to the other tests) may be exempt from audit. | A configurable financial year end; statements with Companies Act headings. |
| **Reporting standard** | Kenya uses IFRS; most private companies use **IFRS for SMEs**, and ICPAK publishes specimen statements. | Statement templates that follow the IFRS for SMEs layout, so an accountant can adopt them. |
| **Corporate income tax** | Return due six months after year end; instalment tax on the 20th of the 4th, 6th, 9th and 12th month of the year. | Not computed by the system (taxable profit differs from accounting profit); the ledger exports a clean trial balance for the accountant. |
| **Payroll returns** | PAYE, SHIF, NSSF and Housing Levy are remitted monthly. | Rates as data (done); remittance returns not built. Housing levy deductibility default needs correcting (section 5). |

Design consequences:
1. **Tax rates, classes and dates are effective-dated data.** A sale in June is taxed by June's rules after the rules change in July.
2. **Two new ledger accounts matter for Kenya:** WHT payable (you withheld) and WHT receivable (a customer withheld from you).
3. **Financial year end is a setting**, not December 31.
4. **Statements follow IFRS for SMEs headings**, and the system exports a trial balance and journal listing for the accountant.
5. **Nothing is ever deleted**, which already matches the owner's rule and the five-year retention duty.

---

## 8. Sources

- KRA: Withholding Income Tax brochure and FAQ pages, VAT brochures, PAYE brochure 2026, "Finance Act 2026: what it means for you".
- PwC Tax Summaries Kenya (withholding taxes, tax administration, other taxes, individual deductions), reviewed 2025 and July 2026.
- EY and KPMG Kenya alerts on the Finance Act 2026 and the Income Tax (Withholding Tax) Rules, 2026.
- Companies Act 2015 notes (RSM Kenya, Bowmans, Cliffe Dekker Hofmeyr), IFRS Foundation jurisdiction profile for Kenya, ICPAK specimen SME statements.
- Vendor sources: Odoo, Xero, Zoho Books, QuickBooks, Sage, TallyPrime and NetSuite feature and Kenya pages.
- KaziFlow repository at v12.9, with my own test runs.

---

## 9. What is not verified


- Vendor features come from vendor pages, reviews and documentation, not from using the products. Plan tiers, prices and Kenyan availability were not checked, except the eTIMS pages for TallyPrime, Zoho Books and Odoo.
- The KaziFlow findings come from reading the code and running it (v12.9: compiled, 41 of 42 check suites passing, my own attack scripts). I did not read every screen. Windows was not tested.
- The housing-levy finding relies on KRA's published PAYE guidance; confirm it with your accountant before changing the default.
- No KRA technical specification was read in full; the eTIMS route (VSCU or OSCU) is still undecided.
- Kenyan tax figures come from KRA pages, tax-firm summaries and law-firm notes; some sources disagree (dividend withholding 5% or 10%; one source states a late-filing VAT penalty I did not confirm on KRA's own site). Confirm each rate with KRA or your accountant before it goes into the system.
- Not researched: payroll return deadlines, excise duty, stamp duty, county levies, and retail-specific accounting treatments (loyalty points liability, gift vouchers, customer deposits, consignment stock).
- Not researched: a full scan of Kenya-specific local accounting products beyond TallyPrime, Zoho Books, Odoo and Sage.

---

## Re-checked at v12.10 (commit dbb7e99)

Confirmed by searching the code: `TransactionDAO.save` has no callers; money columns are `REAL`; `accounts` is the only ledger-like table; no credit-note table; expense categories are typed into `ExpenseView`; the Housing Levy does not reduce taxable pay by default (`PayrollTaxConfig`); all 214 catalogue rows add up to the stated totals.
Purchases do store `amount_paid` and `balance`, but no supplier-payment record was found.
Changed since v12.9: all 42 check suites now pass (section 9 says 41). The v12.10 sign-in changes do not alter any accounting finding. Not re-checked: the other rows, and the tax rules in section 7.
