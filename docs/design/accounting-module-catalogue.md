# Accounting module catalogue: every module, every feature, what KaziFlow has

**Goes in the repo as** `docs/design/accounting-module-catalogue.md`. Companion to `accounting-and-ledger.md` (the overview).
**Written against** KaziFlow v12.9 (the `v12_12` zip) and research on QuickBooks, Xero, Zoho Books, Odoo, Sage, TallyPrime and NetSuite.

## How to read it

- **Tier:** **Core** is what a statutory accounting product cannot do without; **Standard** is expected by most buyers; **Advanced** is for larger or more specialised businesses.
- **Seen in:** Q QuickBooks, X Xero, Z Zoho Books, O Odoo, S Sage, T TallyPrime, N NetSuite. **std** means standard accounting practice that I did not check against a specific product. **KE** means a Kenyan rule (KRA, Companies Act). A missing letter means not found in this research, not that the product lacks it.
- **KaziFlow:** **Absent** (nothing exists), **Partial** (something exists, not the whole job), **Built** (usable; see the note for weaknesses). Judged from the v12.9 code, not from screens I did not open.

## Totals

**214 features across 21 modules:** 10 built, 55 partial, 149 absent.

| Tier | Features | Built | Partial | Absent |
|---|---|---|---|---|
| Core | 88 | 9 | 26 | 53 |
| Standard | 95 | 1 | 29 | 65 |
| Advanced | 31 | 0 | 0 | 31 |

**Core features that are Absent or Partial are the real gap.** The core list below is the minimum for KaziFlow to call itself an accounting system.

## Module summary

| Module | Features | Built | Partial | Absent |
|---|---|---|---|---|
| 1. General ledger and chart of accounts | 10 | 0 | 0 | 10 |
| 2. Journals and the posting engine | 12 | 0 | 1 | 11 |
| 3. Period-end and financial close | 10 | 0 | 0 | 10 |
| 4. Financial statements and reporting | 14 | 0 | 8 | 6 |
| 5. Accounts receivable | 19 | 2 | 4 | 13 |
| 6. Accounts payable | 16 | 2 | 5 | 9 |
| 7. Cash and bank management | 13 | 0 | 1 | 12 |
| 8. Tax management (Kenya) | 16 | 1 | 3 | 12 |
| 9. Inventory accounting and costing | 12 | 1 | 4 | 7 |
| 10. Fixed assets | 8 | 0 | 0 | 8 |
| 11. Payroll accounting | 10 | 1 | 3 | 6 |
| 12. Budgeting and forecasting | 5 | 0 | 0 | 5 |
| 13. Multi-currency | 5 | 0 | 1 | 4 |
| 14. Multi-branch, multi-company and consolidation | 8 | 0 | 1 | 7 |
| 15. Cost and management accounting | 7 | 0 | 2 | 5 |
| 16. Accruals, deferrals and provisions | 5 | 0 | 0 | 5 |
| 17. Expenses and claims | 7 | 1 | 2 | 4 |
| 18. Retail and point-of-sale accounting | 10 | 0 | 4 | 6 |
| 19. Controls, audit and security | 12 | 2 | 6 | 4 |
| 20. Data, integration and accountant access | 9 | 0 | 4 | 5 |
| 21. Industry sub-ledgers | 6 | 0 | 6 | 0 |

## 1. General ledger and chart of accounts

*The structure every entry lands in.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Structured chart of accounts | Code, name, type, normal side (debit or credit), parent and child, active flag, system flag | QZON | Core | **Absent** | An `accounts` table exists with invented seed rows; nothing reads or writes it |
| Account types mapped to reports | Asset, liability, equity, income, expense; current versus non-current; cash-flow category | std | Core | **Absent** |  |
| Industry starter charts (opt-in, editable) | Pick a chart at setup; nothing is created silently | O | Standard | **Absent** |  |
| Control accounts | Receivables, payables, inventory, VAT, WHT, payroll liabilities; only the system posts to them | std | Core | **Absent** |  |
| Posting restrictions per account | Block manual posting to control accounts; require branch, department or party where needed | std | Standard | **Absent** |  |
| Opening balances at cutover | Entered once, proposed from data, confirmed by the owner, then locked | Z | Core | **Absent** |  |
| Account activity with running balance | Open any account, see lines, drill to the source document | std | Core | **Absent** |  |
| Rename and merge with history kept | Accounts with activity are never deleted | std | Standard | **Absent** |  |
| Dimensions on lines | Branch, department, project, product line as tags on every line | QOT | Standard | **Absent** |  |
| Chart import and export | CSV in and out, for the accountant | std | Standard | **Absent** |  |

## 2. Journals and the posting engine

*Turns every business document into balanced entries.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Balanced journal entries | Header and lines; debits must equal credits or the entry is refused | QZON | Core | **Absent** | No journal tables exist |
| Posting rules as data | Which account for which category, tender, tax class, branch; edited in Settings | O | Core | **Absent** |  |
| Automatic posting from every document | Sale, cost of sale, credit note, purchase, supplier payment, receipt, expense, payroll, stock adjustment, transfer, loyalty, deposit | ONT | Core | **Absent** | Documents and books are not connected; `TransactionDAO.save` has no callers |
| Manual journals with control | Memo required, attachment, approval above a limit | ZN | Core | **Absent** |  |
| Recurring and template journals | Rent, depreciation, allocations | QZ | Standard | **Absent** |  |
| Reversal journals | Mirror an entry and link to the original; optional auto-reverse next period | N | Core | **Absent** |  |
| Immutability | A posted entry is never edited or deleted; enforced in code and by database triggers | O | Core | **Absent** |  |
| Gapless journal numbering | Allocated inside the same transaction as the document | std | Core | **Partial** | `NumberSequence` exists and is solid; journals do not |
| Draft versus posted, and an unposted-documents report | Find any document that did not reach the books | std | Standard | **Absent** |  |
| Exact money arithmetic | Integer minor units and one documented rounding rule | std | Core | **Absent** | Money is stored as floating-point `REAL` |
| Failure handling | A document refuses to save if its accounts are unmapped, with a plain message | std | Core | **Absent** |  |
| Subledger to control-account check | Receivables and payables totals must equal their control accounts | std | Core | **Absent** |  |

## 3. Period-end and financial close

*Makes a month final.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Open and closed periods, lock dates | Nothing can be posted into a closed month | QZON | Core | **Absent** |  |
| Close checklist | All documents posted, bank reconciled, stock counted, payroll posted | N | Standard | **Absent** |  |
| Accruals and prepayments | Expenses or income recognised in the right month | O | Standard | **Absent** |  |
| Depreciation run | Monthly or yearly, by asset class | OQN | Standard | **Absent** |  |
| Foreign-currency revaluation | Unrealised gains and losses at period end | OXN | Advanced | **Absent** |  |
| Year-end close | Profit moved to retained earnings; next year's opening balances rolled | O | Core | **Absent** |  |
| Reopen a period with approval | Reason recorded, entry audited | N | Standard | **Absent** |  |
| Trial balance sign-off | Accountant confirms before lock | std | Standard | **Absent** |  |
| Financial year end as a setting | Not fixed at 31 December (Companies Act reporting) | KE | Core | **Absent** |  |
| Late-adjustment flag | Entries dated into a closed period are flagged and dated into the open month | std | Standard | **Absent** |  |

## 4. Financial statements and reporting

*What owners, accountants, banks and KRA read.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Trial balance | As-at date, every account, debits equal credits | QO | Core | **Absent** |  |
| General ledger report | One account, date range, opening balance, running balance, drill to source | O | Core | **Absent** |  |
| Profit and loss with comparatives | This period versus previous period and last year | QXZOSTN | Core | **Partial** | A management view from sales and expenses, with compare and drill-down; not from books |
| Balance sheet | Assets, liabilities, equity as at a date; current-period earnings shown | QXZOSTN | Core | **Absent** | Finance shows a derived list that is not a balance sheet |
| Cash flow statement | Indirect method from the journals | OQTN | Standard | **Partial** | A six-month trend chart only |
| IFRS for SMEs statement set | Statement of changes in equity, notes, Companies Act headings | KE | Standard | **Absent** |  |
| Budget and prior-year comparatives | Variance columns | QZOTS | Standard | **Partial** | Period compare exists in the Overview |
| Drill-down on every figure | Report line to journal lines to the source document | std | Core | **Partial** | Analytics drills to documents; no ledger underneath |
| Report library | A broad set (Zoho lists 70+; QuickBooks 40 to 65+) | ZQ | Standard | **Partial** | A handful of reports and exports |
| Custom report builder and scheduled reports | Saved reports, emailed on a schedule | QZO | Standard | **Partial** | Custom-module reports exist; no scheduling, none on built-in data |
| Dashboards and KPIs | Role-based, with alerts | QXZSO | Standard | **Partial** | Dashboard and Overview exist |
| Export | CSV, Excel, PDF | std | Core | **Partial** | CSV and print exist |
| Segment reporting | By branch, department, product line | QOT | Standard | **Absent** |  |
| Accountant audit pack | Trial balance, general ledger, journal listing, subledger reports in one export | std | Core | **Absent** |  |

## 5. Accounts receivable

*Customers, invoices, collections.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Customer master with terms, credit limit, KRA PIN | Defaults per customer | std | Core | **Partial** | Customers exist; no terms, limit or PIN |
| Credit (pay-later) invoices | Due date, terms, balance | QXZOSTN | Core | **Absent** | The credit tender records a fully paid sale |
| Cash-sale invoice and receipt | Totals, VAT, discount, printed receipt | QXZOST | Core | **Built** | Till, history, receipt |
| Quotation to invoice | Estimates converted with a link | QXZO | Standard | **Built** | Quotations exist |
| Recurring invoices | Memberships, rent, retainers | QZ | Standard | **Absent** |  |
| Customer receipts and allocation | Partial payments, one receipt to many invoices, overpayment kept as credit | OZX | Core | **Partial** | Deni partial payments only; not tied to invoices |
| Reverse a receipt | Reason recorded, balances restored | std | Core | **Absent** |  |
| Credit notes | Full or partial, reason, VAT reversed, stock restored, eTIMS credit note | XZT | Core | **Absent** | Returns are one line, booked as cash, no VAT |
| Debit notes | For under-charging | std | Standard | **Absent** |  |
| Customer deposits and credit balances | Money held on account, applied later | std | Standard | **Absent** |  |
| Ageing buckets | Summary and detail, as-at date, buckets as data | OQTX | Core | **Partial** | A total and an overdue alert |
| Customer statements | Opening balance, documents, receipts, closing balance | QT | Core | **Absent** |  |
| Reminders and dunning | SMS or email with a log of what was sent | XZSTO | Standard | **Absent** | An SMS service exists; no reminder workflow |
| Credit limit checks with approval override | Warn or block at the till | O | Core | **Absent** |  |
| Bad-debt write-off | With VAT bad-debt relief (refund window set by Finance Act 2026) | KE | Standard | **Absent** |  |
| Late fees and interest | Optional per customer | Z | Advanced | **Absent** |  |
| Payment collection (M-Pesa, cards) and matching | Reconcile payments to invoices | XO | Standard | **Partial** | M-Pesa STK push exists; no matching; callback hardcoded |
| Withholding tax receivable | Customer withheld tax from the payment; credit it | KE | Standard | **Absent** |  |
| Collections worklist | Promises to pay, follow-up dates | std | Advanced | **Absent** |  |

## 6. Accounts payable

*Suppliers, bills, payments.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Supplier master | Terms, KRA PIN, bank and M-Pesa details | std | Core | **Partial** | Suppliers with payment terms exist |
| Purchase orders | Order, status, receive | XZOQ | Core | **Built** | Strongest area (v12.5) |
| Goods received and partial receipt | Receive part of an order, keep the balance open | O | Standard | **Partial** | Receiving exists; partial receipt not built |
| Supplier bills with due dates and eTIMS number | Invoice number, e-invoice number, due date, status | QXZOST | Core | **Built** |  |
| Three-way match | Order versus receipt versus bill; flag differences | ZO | Standard | **Absent** |  |
| Approval before payment | Maker and checker | Z | Standard | **Partial** | Receiving is gated; payment does not exist |
| Supplier payments | Allocate to bills, partial, schedule, method | XO | Core | **Absent** | `PurchaseDAO` has no payment function |
| Payment batches and cheque printing | Pay many bills at once | O | Advanced | **Absent** |  |
| Vendor credits and purchase returns | Credit note from a supplier | Z | Standard | **Partial** | A purchase-return DAO exists |
| Payables ageing | Buckets by due date | OX | Core | **Partial** | An outstanding total only |
| Prepayments to suppliers | Advance, applied to later bills | std | Standard | **Absent** |  |
| Withholding tax at payment | Deduct, remit by the 20th, certificate to supplier | KE | Core | **Absent** |  |
| Recurring bills | Rent, subscriptions | ZQ | Standard | **Absent** |  |
| Landed cost | Freight and duty added to stock cost | QO | Standard | **Absent** |  |
| Supplier statement reconciliation | Match their statement to your books | std | Advanced | **Absent** |  |
| Price history and variance | Cost changes over time | std | Standard | **Absent** |  |

## 7. Cash and bank management

*Where the money actually is.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Bank, M-Pesa and cash accounts as records | Each mapped to a ledger account | std | Core | **Absent** | Finance "Cash & Bank" is an estimate |
| Statement import | CSV, OFX, CAMT; M-Pesa statement files | OZT | Core | **Absent** |  |
| Bank feeds | Direct connection to banks | QXZOST | Advanced | **Absent** | Needs a cloud service; not for an offline-first desktop at first |
| Matching | Automatic and manual, one-to-many and many-to-one | QXZOSTN | Core | **Absent** | The most common accounting feature in every product reviewed |
| Bank rules | Fees and repeating lines create entries | QZO | Standard | **Absent** |  |
| Reconciliation report and lock | Statement balance versus book balance | std | Core | **Absent** |  |
| Petty cash (imprest) | Float, vouchers, replenishment | std | Standard | **Absent** |  |
| Transfers between accounts | Cash to bank, bank to M-Pesa | std | Core | **Partial** | A transfer type exists in `transactions`; unused |
| Cash register sessions | Opening float, cash in and out, closing count, variance | O | Core | **Absent** | The till has no shifts |
| Cash position and forecast | Today's cash plus due receivables and payables | ZQN | Standard | **Absent** |  |
| Post-dated cheque register | Common in Kenyan trade | KE | Standard | **Absent** |  |
| Foreign-currency accounts | USD accounts and their revaluation | OX | Advanced | **Absent** |  |
| Bank and M-Pesa charges | Auto-created from statement lines | std | Standard | **Absent** |  |

## 8. Tax management (Kenya)

*Rates and dates are data with effective dates.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Tax classes with rates and effective dates | Standard 16%, zero-rated, exempt; changes when the Finance Act changes | OTZN | Core | **Absent** | One global rate, on or off |
| VAT on every line | Per-line tax class and amount, with line-level rounding | QXZOSTN | Core | **Partial** | VAT is computed on the sale total, not stored per line |
| Exempt and zero-rated treatment | Including apportionment of input VAT | T | Standard | **Absent** |  |
| VAT3 return support | Output minus input, lines behind it, nil-month prompt, 20th deadline | TOSZ | Core | **Partial** | A VAT summary tab exists |
| Input VAT eligibility | E-invoice present; flag expenses without one | KE | Core | **Partial** | Supplier eTIMS number captured on purchases (v12.5) |
| VAT on bad debts | Claim within the statutory window | KE | Advanced | **Absent** |  |
| Withholding tax payable and receivable | Rates as data; returns and certificates | KE | Core | **Absent** |  |
| eTIMS transmission | Items, sales, credit notes, purchases, stock, status queue | TZO | Core | **Absent** | Local numbering and honest labels only |
| PAYE, SHIF, NSSF, Housing Levy | Computed from rates held as data | std | Core | **Built** | Arithmetic correct; housing-levy default and NITA treatment wrong |
| Statutory remittance returns and payslips | Monthly files for each authority | std | Core | **Absent** |  |
| Corporate tax schedules | Capital allowances, instalment tax | KE | Advanced | **Absent** | Usually done by the accountant; export a clean trial balance |
| Excise and stamp duty | Where applicable | KE | Advanced | **Absent** |  |
| Tax calendar | Reminders for the 20th and year-end dates | std | Standard | **Absent** |  |
| Customer PIN capture | On the sale when the buyer wants input VAT | KE | Core | **Absent** |  |
| Tax audit pack | Invoices, credit notes, certificates for a period | std | Standard | **Absent** |  |
| Effective-dated rule changes | A June sale uses June's rules after July's change | KE | Core | **Absent** |  |

## 9. Inventory accounting and costing

*Stock value in the books.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Valuation method | FIFO, weighted average, or standard, as a setting | OTNQ | Core | **Absent** | Cost is stored per sale line; no method |
| Valued stock ledger | Every movement carries quantity and value | std | Core | **Partial** | `stock_movements` exists; not valued |
| Automatic cost of sales and inventory postings | On every sale, return, adjustment | ONT | Core | **Absent** |  |
| Goods received not invoiced | Accrual for stock received before the bill | std | Standard | **Absent** |  |
| Stock adjustments with reasons and approval | Write-offs, gains, damages | std | Core | **Built** | Stock take with approval gate |
| Stock count variance to the books | Posted as shrinkage | std | Core | **Partial** | Variance recorded; no posting |
| Transfers between branches and locations | With goods in transit | O | Standard | **Partial** | Branch transfers exist |
| Batch, lot and expiry costing | Cost by batch | OT | Standard | **Partial** | Batches and expiry exist; no cost by batch |
| Serial numbers | Unit-level tracking | OT | Advanced | **Absent** |  |
| Stock ageing and dead stock value | Slow-moving report | std | Standard | **Absent** |  |
| Reorder rules | Minimum and maximum producing a suggested order | O | Standard | **Absent** |  |
| One definition of stock value | Cost, not selling price, in the books | std | Core | **Absent** | Two definitions exist today |

## 10. Fixed assets

*Equipment, vehicles, buildings.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Asset register | Cost, date, class, location, custodian, tag | QXZON | Standard | **Absent** |  |
| Create an asset from a bill | Capitalise a purchase | O | Standard | **Absent** |  |
| Depreciation methods and schedules | Straight line, reducing balance, by class | OQN | Standard | **Absent** |  |
| Depreciation posting | Monthly or yearly journal | O | Standard | **Absent** |  |
| Disposal with gain or loss | Sale or write-off | O | Standard | **Absent** |  |
| Revaluation and impairment | Where policy requires | N | Advanced | **Absent** |  |
| Capital allowances for tax | Separate from book depreciation | KE | Advanced | **Absent** |  |
| Asset verification | Annual count against the register | std | Advanced | **Absent** |  |

## 11. Payroll accounting

*From payslip to books.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Payroll run, gross to net | Statutory deductions from rates held as data | std | Core | **Built** | Built; needs the housing-levy and NITA corrections |
| Earnings and deductions as data | Allowances, overtime, advances, loans | std | Standard | **Partial** | Allowances supported; overtime, advances and loans not checked |
| Payslips | Per employee per month | std | Core | **Partial** | Payroll screen exists; payslip layout not checked |
| Payroll journal | Salaries expense, PAYE, SHIF, NSSF, Housing Levy payable, net pay payable | XZTOQ | Core | **Absent** |  |
| Statutory returns and payment files | PAYE, SHIF, NSSF, Housing Levy | std | Core | **Absent** |  |
| Employer contributions | NSSF, Housing Levy, NITA treated as employer cost | std | Core | **Partial** | NITA is deducted from the employee |
| Leave liability accrual | Accrued unused leave | std | Advanced | **Absent** |  |
| Salary advances and loans | Recovery by instalments | std | Standard | **Absent** |  |
| Final dues | Termination payments | std | Standard | **Absent** |  |
| Payroll approval | Maker and checker on the run | std | Core | **Absent** | Approvals exist but do not gate payroll |

## 12. Budgeting and forecasting

*Plan against actual.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Budget per account, period and branch | Versions, locked after approval | QZOTS | Standard | **Absent** |  |
| Budget versus actual | Variance and percentage | QZOTS | Standard | **Absent** |  |
| Forecast and rolling forecast | Update through the year | N | Advanced | **Absent** |  |
| Commitment tracking | Open purchase orders against budget | N | Advanced | **Absent** |  |
| Budget approval workflow |  | Z | Advanced | **Absent** |  |

## 13. Multi-currency

*Dollars and shillings together.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Currency master with dated rates | Manual or imported | OXZ | Standard | **Partial** | A currency service exists; display only |
| Foreign-currency documents | Invoice or bill in USD, stored in both | QXZOSTN | Standard | **Absent** | KES is the stored currency |
| Realised gain or loss on settlement | Posted automatically | OXN | Standard | **Absent** |  |
| Unrealised revaluation at period end |  | OXN | Advanced | **Absent** |  |
| Reporting currency | Statements in KES | O | Standard | **Absent** |  |

## 14. Multi-branch, multi-company and consolidation

*More than one place.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Branch on every document | Sales, purchases, expenses, stock movements | std | Core | **Absent** | No financial table records a branch |
| Per-branch document numbering | Required for eTIMS | O | Core | **Absent** | `NumberSequence` is per document type only |
| Branch profit and loss and balance sheet |  | QOT | Standard | **Absent** |  |
| Inter-branch transfers in the books | With transit and settlement | O | Standard | **Partial** | Stock transfers exist |
| Access limited by branch | A user sees only their branch | std | Standard | **Absent** |  |
| Multiple companies | Separate books in one install | TN | Advanced | **Absent** |  |
| Consolidation and eliminations | Group statements | ZON | Advanced | **Absent** |  |
| Intercompany | Mirror entries | N | Advanced | **Absent** |  |

## 15. Cost and management accounting

*Understand profit, not only record it.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Cost centres and departments |  | QOT | Standard | **Absent** |  |
| Project and job costing |  | XZQ | Advanced | **Absent** |  |
| Margin by product, category, customer, cashier |  | std | Standard | **Partial** | Cost is stored on each sale line; margin views not checked |
| Below-cost and discount exception reports |  | std | Standard | **Partial** |  |
| Overhead allocation |  | O | Advanced | **Absent** |  |
| Sales commission |  | std | Advanced | **Absent** |  |
| Rebates and supplier incentives |  | std | Advanced | **Absent** |  |

## 16. Accruals, deferrals and provisions

*Right month, right amount.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Prepaid expenses schedule | Insurance, rent paid ahead | O | Standard | **Absent** |  |
| Accrued expenses | Utilities not yet billed | O | Standard | **Absent** |  |
| Deferred revenue | Memberships, deposits, subscriptions | ON | Standard | **Absent** | Gym memberships and hotel deposits are typical cases (not checked in code) |
| Provisions | Bad debts, warranty | std | Advanced | **Absent** |  |
| Recognition schedules | Spread over months | ON | Advanced | **Absent** |  |

## 17. Expenses and claims

*Money going out day to day.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Expense categories as data | Owner edits them; each maps to an account | std | Core | **Partial** | Ten categories are typed into `ExpenseView`; "Loan Repayment" and "Payroll & Salaries" are among them |
| Expense recording with receipt attached | Method, date, VAT, supplier | XO | Core | **Built** | Expenses with attachments exist |
| Supplier on an expense and eTIMS invoice number |  | KE | Core | **Partial** |  |
| Employee claims and reimbursement | Submit, approve, pay | XO | Standard | **Absent** |  |
| Mileage and per-diem |  | std | Advanced | **Absent** |  |
| Recurring expenses |  | QZ | Standard | **Absent** |  |
| Expense approval by limit |  | Z | Standard | **Absent** | Approvals do not gate expenses |

## 18. Retail and point-of-sale accounting

*The till as an accounting source.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Shift open and close with cash-up | Expected versus counted by tender, difference recorded | O | Core | **Absent** |  |
| Cash over and short | A named account | O | Core | **Absent** |  |
| Tender types mapped to accounts | Cash, M-Pesa, card, bank, credit | O | Core | **Partial** | Payment methods are data; not mapped to accounts |
| Split tender | Part cash, part M-Pesa | std | Standard | **Absent** | A sale has one payment method |
| Loyalty points liability | Points earned are a liability until redeemed | std | Standard | **Partial** | Points earned and redeemed; no liability accounting; rate hardcoded |
| Gift vouchers and store credit |  | std | Standard | **Absent** |  |
| Customer deposits and layaway | Goods reserved against a deposit | std | Standard | **Absent** | Deposits exist inside hotel, laundry and workshop only |
| Discount and price-override control | Limits, approval, report | std | Standard | **Partial** | Discounts exist at the till; limits and approval not checked |
| Daily sales posted as one summary journal | Option for high-volume shops | std | Advanced | **Absent** |  |
| Returns with reason and restock decision |  | std | Core | **Partial** | One line at a time, cash only |

## 19. Controls, audit and security

*Why the books can be trusted.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Audit trail | Who, what, when, from where | QZOTN | Core | **Built** | Built; the IP column is a constant 127.0.0.1 |
| Tamper evidence | Hash chain, and detection of deleted rows | O | Core | **Partial** | Edits detected; deleted newest rows and a full wipe are not (tested) |
| Approval workflows | Rules, requests, decisions | ZQN | Core | **Partial** | Engine strong (192 assertions); two actions gated |
| Maker and checker on journals, payments, payroll |  | N | Core | **Absent** |  |
| Segregation of duties rules | Cannot create and approve the same item | std | Standard | **Partial** | Self-approval can be switched off for leave only |
| Permissions per module and per action | Live re-checks | QO | Core | **Built** | The strongest area |
| Row-level scope | Own, team, branch | std | Standard | **Absent** |  |
| Records kept five years | No purge; archive | KE | Core | **Partial** | Nothing is purged; no archive process |
| Backup, restore and integrity check |  | std | Core | **Partial** | A backup service exists; not checked in detail |
| Login protection | Lockout, forced change of default password | std | Core | **Absent** | No lockout; default admin login seeded and printed in the AI prompt |
| Change history per record | Before and after values | std | Standard | **Partial** | Audit log records actions; before and after values not checked |
| Activity and exception reports | Voids, edits, after-hours entries | std | Standard | **Absent** |  |

## 20. Data, integration and accountant access

*Getting data in, out, and to the accountant.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| Import wizard | Mapping, preview, validation, rollback, opening stock and balances | std | Core | **Absent** | Queued in the handoff |
| Migration templates from QuickBooks, Zoho, Odoo, Tally | Item, customer and vendor exports | std | Standard | **Absent** |  |
| Export in standard formats | CSV, Excel, PDF | std | Core | **Partial** |  |
| Read-only accountant role | Own login, no editing | ZOQX | Core | **Absent** |  |
| API and webhooks | Tokens per integration, events | OZXS | Standard | **Absent** | A mobile API is specified; its gateway is not built |
| Payment gateways | M-Pesa, cards | XO | Standard | **Partial** | M-Pesa push only |
| Messaging | SMS and email for statements, reminders, receipts | XZST | Standard | **Partial** | SMS service exists, two tests fail |
| Document capture (OCR) | Scan a bill into a draft | QXOSZ | Advanced | **Absent** |  |
| Cloud backup | Scheduled, encrypted | std | Standard | **Partial** | Database encryption at rest exists; cloud backup not checked |

## 21. Industry sub-ledgers

*Each vertical keeps its own balances; each must post to the ledger.*

| Feature | What it must do | Seen in | Tier | KaziFlow | Note |
|---|---|---|---|---|---|
| SACCO: shares, savings, loans, repayments, dividends | Member sub-ledgers | std | Standard | **Partial** | Tables and screens exist; no postings |
| Hospital: payer receivables, insurance claims, deposits | Receivable by payer, not only by patient | std | Standard | **Partial** | Patient module exists; payer pricing and claims not built |
| Hotel: folios, deposits, tax |  | std | Standard | **Partial** | Deposits exist |
| Fuel station: pump readings, shortages, density |  | std | Standard | **Partial** |  |
| School canteen: prepaid accounts |  | std | Standard | **Partial** |  |
| Restaurant: tabs, tips, service charge |  | std | Standard | **Partial** |  |

## The Core features KaziFlow still lacks

Every Core feature that is Absent or Partial, by module. This is the working list for the ledger, credit and eTIMS designs.

**1. General ledger and chart of accounts**
- Structured chart of accounts (absent)
- Account types mapped to reports (absent)
- Control accounts (absent)
- Opening balances at cutover (absent)
- Account activity with running balance (absent)

**2. Journals and the posting engine**
- Balanced journal entries (absent)
- Posting rules as data (absent)
- Automatic posting from every document (absent)
- Manual journals with control (absent)
- Reversal journals (absent)
- Immutability (absent)
- Gapless journal numbering (partial)
- Exact money arithmetic (absent)
- Failure handling (absent)
- Subledger to control-account check (absent)

**3. Period-end and financial close**
- Open and closed periods, lock dates (absent)
- Year-end close (absent)
- Financial year end as a setting (absent)

**4. Financial statements and reporting**
- Trial balance (absent)
- General ledger report (absent)
- Profit and loss with comparatives (partial)
- Balance sheet (absent)
- Drill-down on every figure (partial)
- Export (partial)
- Accountant audit pack (absent)

**5. Accounts receivable**
- Customer master with terms, credit limit, KRA PIN (partial)
- Credit (pay-later) invoices (absent)
- Customer receipts and allocation (partial)
- Reverse a receipt (absent)
- Credit notes (absent)
- Ageing buckets (partial)
- Customer statements (absent)
- Credit limit checks with approval override (absent)

**6. Accounts payable**
- Supplier master (partial)
- Supplier payments (absent)
- Payables ageing (partial)
- Withholding tax at payment (absent)

**7. Cash and bank management**
- Bank, M-Pesa and cash accounts as records (absent)
- Statement import (absent)
- Matching (absent)
- Reconciliation report and lock (absent)
- Transfers between accounts (partial)
- Cash register sessions (absent)

**8. Tax management (Kenya)**
- Tax classes with rates and effective dates (absent)
- VAT on every line (partial)
- VAT3 return support (partial)
- Input VAT eligibility (partial)
- Withholding tax payable and receivable (absent)
- eTIMS transmission (absent)
- Statutory remittance returns and payslips (absent)
- Customer PIN capture (absent)
- Effective-dated rule changes (absent)

**9. Inventory accounting and costing**
- Valuation method (absent)
- Valued stock ledger (partial)
- Automatic cost of sales and inventory postings (absent)
- Stock count variance to the books (partial)
- One definition of stock value (absent)

**11. Payroll accounting**
- Payslips (partial)
- Payroll journal (absent)
- Statutory returns and payment files (absent)
- Employer contributions (partial)
- Payroll approval (absent)

**14. Multi-branch, multi-company and consolidation**
- Branch on every document (absent)
- Per-branch document numbering (absent)

**17. Expenses and claims**
- Expense categories as data (partial)
- Supplier on an expense and eTIMS invoice number (partial)

**18. Retail and point-of-sale accounting**
- Shift open and close with cash-up (absent)
- Cash over and short (absent)
- Tender types mapped to accounts (partial)
- Returns with reason and restock decision (partial)

**19. Controls, audit and security**
- Tamper evidence (partial)
- Approval workflows (partial)
- Maker and checker on journals, payments, payroll (absent)
- Records kept five years (partial)
- Backup, restore and integrity check (partial)
- Login protection (absent)

**20. Data, integration and accountant access**
- Import wizard (absent)
- Export in standard formats (partial)
- Read-only accountant role (absent)

## What is not verified

- Vendor evidence is limited to what I found on vendor pages and reviews; **std** rows are accounting practice I did not check against a product.
- KaziFlow states come from the v12.9 code. I did not open every screen or every vertical module, so some Partial rows may be better or worse than stated.
- Tiers are my judgement of importance for a Kenyan SME ERP; the owner may move any feature up or down.
- Kenyan rules are from KRA and tax-firm sources as at December 2026 and change every Finance Act. Confirm each before building.
- Not researched: payroll return deadlines, excise and stamp duty, county levies, and a scan of Kenya-only local accounting products.
