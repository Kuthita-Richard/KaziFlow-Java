> **VERIFIED against the source in December 2026 (v12.7 work in progress).** All 41 bug/security claims (B1-B33, S1-S8) were tested line by line.
> **True (32):** B1-B5, B7-B11, B13-B19, B22-B26, B29-B31, B33, S1-S8 (S6: the LAN server runs raw SQL from any connection, no login/key/encryption).
> **Partly true or stale (6):** B6 (the till's return dialog DOES limit a return to the quantity on that sale line, but ignores earlier returns of the same line); B12 (the eTIMS serial IS generated on a fire-and-forget thread, but it retries 4 times on database contention; there is no external submission to retry); B20 (STALE: fixed in v12.6; cut-off, entitlements, holidays, work week are data now); B21 (PurchaseDAO now uses NumberSequence; the vertical modules still have 8 `COUNT(*)+1` sites in 7 DAOs); B27 (every schema default in the current code uses 'localtime'; could only hold for databases made by older builds, untestable here); B32 (sidebar built once, never rebuilt: supported by the code, not observed running).
> **False (1):** B28 (SchemaMigrations creates the Deni tables at start-up).
> **Not verifiable without running it:** B7 at runtime (stock/batch drift), B31's per-button sweep (needs the sweep itself), B30 on a real database.
> Line numbers below drifted by up to ~10 lines; the substance holds. Ignore the document's own "v12.8" planning claims.

# KaziFlow: register of what is missing, unfinished, unverified or undecided

**Goes in the repo as** `docs/design/outstanding-work.md`.
**Taken at** v12.5 (the latest zip I have). v12.6 and v12.7 are being built by the owner and are not in it, so anything they finish should be ticked off when their zips arrive. v12.8 is the next free version.
**Purpose:** one flat list to tick off. The reasons and designs live elsewhere (`PROJECT_GUIDE.md` section 11, `HANDOFF.md`, `capability-map.md`, `design-ledger.md`, `design-credit-sales-and-credit-notes.md`, `design-etims.md`, `mobile-field-tasks.md`).

## How to read the labels

| Label | Meaning |
|---|---|
| **[S]** | Found or re-checked by me in the v12.5 source this session |
| **[G]** | Taken from `PROJECT_GUIDE.md` or `HANDOFF.md`; I have **not** re-checked it in code |
| **[D]** | A gap named in a design or depth-plan document, not a bug |
| **[R]** | From research on QuickBooks, Zoho Books, Odoo or KRA pages (capability map); not checked for Kenya |

| State | Meaning |
|---|---|
| **Missing** | Nothing exists |
| **Partial** | Something exists but it does not do the whole job |
| **Bug** | Does the wrong thing today |
| **Unverified** | Written but not proven (for example Windows only) |
| **Decision** | Waiting on the owner |

Severity: **H** will hurt a real business or breaks a stated rule, **M** matters soon, **L** small.

---

## 0. In flight (owner, not in my zip)

| ID | Item | State |
|---|---|---|
| W1 | v12.6, finish `LeaveRequestView` (leave types, entitlements, balances, approvals; nothing is deleted) | Owner building [G] |
| W2 | v12.7, content unknown to me | Owner building |
| W3 | v12.8, next free version for this work | Proposed: receivables unit (see section 9) |
| W4 | Merge point: re-run the full regression, the JUnit baseline and the 7-zone run after merging 12.6 to 12.8 | Pending |

---

## 1. Decisions owed by the owner

| ID | Decision | Source |
|---|---|---|
| D1 | Statutory books, or beside an accountant's system? (changes the ledger's strictness) | [G] [D] |
| D2 | LAN-only mobile first, or a cloud relay? | [D] |
| D3 | eTIMS route: VSCU or OSCU; become a registered integrator or use one; who handles KRA onboarding | [G] [D] |
| D4 | Who is the legal licensor on the EULA | [G] |
| D5 | Support email and website in `brand.properties` | [G] |
| D6 | Which version number is the product version (three exist) | [G] |
| D7 | Final product name (KaziFlow is interim) | [G] |
| D8 | Which verticals to deepen first | [G] |
| D9 | Starter packs: locked or editable | [G] |
| D10 | Which definition of "stock value" (cost or selling price) | [G] |
| D11 | Branch architecture (module set per branch; group roll-up) | [G] |
| D12 | VAT and the loyalty discount: should the discount reduce VAT? | [G] [S] |
| D13 | Refund rule on a credit note: refund what was paid (pro rata share of the loyalty discount)? delivery charge refunded or not? | [S] new |
| D14 | Restock of batch-tracked products from a credit note: block until original dispensing is recorded, or accept drift | [S] new |
| D15 | Self-integrate with eTIMS or sell through a certified integrator | [D] |
| D16 | The mobile app: standalone server (works with any accounting system) or embedded in KaziFlow; may it create tasks | [D] |
| D17 | How to generate the self-signed HTTPS certificate (`keytool` or a dependency) | [D] |
| D18 | Clean old demo rows from the owner's own database | [G] |
| D19 | Confirm v12.1 and v12.2 were pushed | [G] |

---

## 2. Bugs and rule violations (the code does the wrong thing today)

| ID | Item | Sev | Evidence |
|---|---|---|---|
| B1 | The `credit` payment kind exists but nothing treats it as credit. Choosing it records a fully paid, completed sale (`amountPaid = total` for every non-cash tender) | H | [S] `SalesView.completeSale`; no use of `Kind.CREDIT` anywhere |
| B2 | The KRA PIN has two settings keys: Tax Settings saves `kra_pin`, but receipts and Business Info use `business_pin`. A PIN entered in Tax Settings reaches nothing | H | [S] `SettingsView` lines 380 to 406 versus 1464 and 1479; `ReceiptPrinter` line 54 |
| B3 | Every new database is seeded with an invented business name, address, PIN and receipt footer ("Kamau Hardware & Supplies", "P051234567A") | H | [S] `DatabaseManager` lines 727 to 738 |
| B4 | The seed also inserts a chart of accounts and branches (Head Office, Westlands, Mombasa Road) into every database | M | [S] `DatabaseManager` seed; branches seen earlier in the same method |
| B5 | `SaleReturnDAO` docstring says a fully returned sale is marked `refunded`; the code never updates `sales.status` | M | [S] |
| B6 | Returns are one product line at a time; refund is always recorded as a cash expense; no VAT, no credit note, no limit check against the quantity sold | H | [S] `SaleReturnDAO`; also [G] |
| B7 | Returns restore `products.stock_quantity` but not batch quantities; sales dispense batches on a **separate connection with exceptions ignored**, so batch totals and product stock can drift apart | H | [S] code read; the runtime behaviour is **unverified** ([G] "suspected") |
| B8 | `DeniDAO.delete` hard-deletes an entry and its payments, against the "nothing is deleted" instruction | M | [S] |
| B9 | Deni payments are not numbered, cannot be reversed, and have no allocation; Deni is not linked to sales | M | [S] |
| B10 | The till falls back to user id 1 (the default admin) if no session user exists | M | [S] `SalesView.completeSale` |
| B11 | `AuditLog.log` writes `127.0.0.1` as the IP for every row | M | [S] |
| B12 | eTIMS number is created on a fire-and-forget thread after the sale and never retried; failure returns `ETIMS-PENDING` | H (for real eTIMS) | [S] `SaleDAO`, `ETIMSService` |
| B13 | VAT is computed on the full subtotal, then the loyalty discount is taken off the VAT-inclusive total, so VAT collected is not reduced by it | H | [G] and consistent with [S] till arithmetic |
| B14 | All money is stored as `REAL` (floating point); `Amounts` does not use `BigDecimal` | M | [S] |
| B15 | `deliveries.rider_name` and `rider_phone` are free text; `DeliveryDAO` numbers with `DEL-<millis>`, not `NumberSequence`; status CHECK cannot be extended in place | M | [S] |
| B16 | `accounts.balance` is never written; the Finance "Chart of Accounts" is a derived summary; "Cash & Bank" is estimated | H | [G] [S] |
| B17 | Finance Summary export uses an older profit definition than Analytics | M | [G] |
| B18 | Two definitions of "stock value" (selling price versus cost) | M | [G] |
| B19 | Loyalty earn-rate is hardcoded (1 point per KES 100) | L | [G] |
| B20 | Attendance "late" cut-off 8:30 and standard leave entitlements are typed in code | M | [G] |
| B21 | `PurchaseDAO.generatePurchaseNumber` and 8 vertical DAOs (hotel, gym, restaurant, fuel, laundry, workshop, patient, encounter) still number with `COUNT(*)+1` | M | [G] |
| B22 | `BranchDAO` stock-transfer number is allocated after earlier reads in the transaction, so it can hit `SQLITE_BUSY_SNAPSHOT` under LAN contention | M | [G] |
| B23 | Vertical starter content is seeded into every database (rooms, plans, tables, pumps, **fuel prices**) | M | [G] |
| B24 | POS category chips and seeded categories (Cement, Paints, ...) are hardcoded | L | [G] |
| B25 | `FuelStationView` keeps its own typed payment list; `ReportExportService` prints raw payment values; older purchases and expenses hold free-text methods that do not equal the new codes | M | [G] |
| B26 | Finance revenue chart shows the **oldest** six months with data | M | [G] |
| B27 | Old vertical tables with `DEFAULT (date('now'))` keep the UTC date | L | [G] |
| B28 | `ReportsView` logs `no such table: deni_entries` when the module's table is not yet created | L | [G] |
| B29 | `SessionManager.getBusinessSetting()` is a dead stub returning `""` | L | [G] |
| B30 | Stock counts completed on a build before v12.4 may be stuck in `draft` with stock already changed | M | [G] owner must check |
| B31 | Per-button permissions not swept; AI panel not permission-gated | M | [G] |
| B32 | Own position changes show in the sidebar only after the next sign-in | L | [G] |
| B33 | Receivables are read directly from Deni in six places (`analytics/Positions`, `Overview`, `Drills`, `FinanceView`, `DashboardView` twice, `AIService`); they must move to one function before credit sales exist, or screens will disagree | H (for v12.8) | [S] |

---

## 3. Security

| ID | Item | Sev | Evidence |
|---|---|---|---|
| S1 | Default account `admin@kaziflow.co.ke / admin123` is seeded and printed in the README | H | [G] [S] |
| S2 | The AI assistant's system prompt contains the default admin login and is sent to a third party | H | [G] |
| S3 | `LicenseService.SIGNING_SECRET` is hardcoded ("CHANGE IN PRODUCTION"); licences can be forged from the jar | H | [G] |
| S4 | M-Pesa callback URL hardcoded to `kaziflow.co.ke` | M | [G] |
| S5 | No login throttling or lockout in `UserDAO.authenticate` | H | [S] |
| S6 | The LAN protocol runs client-sent SQL with no login and no encryption | H (when exposed) | [S] |
| S7 | Credentials stored in settings in plain text (M-Pesa keys, and so on); encryption at rest for the database exists but I did not check the settings rows | M | [S] partial |
| S8 | The EULA names an individual as licensor | M | [G] |

---

## 4. Built but incomplete (partial)

| ID | Area | What is missing | Source |
|---|---|---|---|
| P1 | eTIMS | Honest labels only. No transmission, no tax class, no per-line VAT, no customer PIN, no per-branch numbers, no queue | [S] |
| P2 | Approvals | Only purchase receiving and stock count are gated. Not gated: expenses, discounts, refunds, price changes, product-form stock edits, payroll runs, SACCO loans, leave. No notification to the requester. Requests for deleted records stay | [G] |
| P3 | Purchasing (v12.5) | Receive-existing-order takes no supplier invoice or eTIMS number; no edit-after-save; no partial receipt; no supplier payments or payables settlement; no order-date or backdating; no input-VAT report; old quick dialog has rough edges; old and new totals not comparable | [G] |
| P4 | Attachments | Only some records can carry files (quotations, sales, suppliers, customers and verticals cannot); permission is per module, not per file; database growth and LAN transfer of big files untested; no delete for employees and purchases (must call `removeAllFor` if added) | [G] |
| P5 | Analytics | Only Overview. Sales and Inventory analytics are queued; Customers, People, Compliance pages not started; no saved or scheduled reports; no report builder on built-in entities | [G] [D] |
| P6 | Dashboard | One chart; alert strip partial; no period compare | [D] |
| P7 | Sales / POS | No shift cash-up, no held sales, no price tiers, no tax class per line, no split tender | [D] [S] |
| P8 | Inventory | No valuation, ageing, ABC, turnover, reorder, variants, unit conversions, locations, serials, barcode scan workflow or labels (the `barcode` column exists) | [D] [S] |
| P9 | Customers | No credit limit, terms, balance, KRA PIN, statements, reminders, repeat-purchase view | [S] [D] |
| P10 | Payroll | Statutory rates are data. Not built: payslip items as data, remittance returns, payroll journal | [D] |
| P11 | Employees / HR | HR beyond payroll and leave is shallow (documents, contracts, org, performance); self-service needs row-level permission scope | [D] [G] |
| P12 | Permissions | No row-level scope (all, own, team) | [D] |
| P13 | Custom modules | Starter packs, links to built-in records and entity-level permissions are not done | [G] |
| P14 | Delivery | No status workflow report, no proof of delivery, rider not linked to an employee | [S] |
| P15 | Vertical modules | Mostly D1; a few D2 features | [D] |
| P16 | Quotations | No expiry handling, conversion audit, templates, proforma status | [D] |
| P17 | LAN mode | Works, but unauthenticated and plaintext (S6); no install guide for the firewall prompt | [S] |
| P18 | Multi-currency | Display only; KES is the stored currency (by design) | [G] |
| P19 | Dialogs | About 76 dialogs still build their own boilerplate instead of `DialogUtils.styledDialog()` | [G] |
| P20 | Country-specific report formats are not swappable | [G] |

---

## 5. Not built at all (features)

**Money and tax**

| ID | Item | Design |
|---|---|---|
| M1 | Real ledger: journals, posting rules, periods, opening balances, trial balance, balance sheet, cash flow | `design-ledger.md` |
| M2 | Credit sales, customer receipts, allocations, ageing, statements, reminders | `design-credit-sales...md` |
| M3 | Credit notes and debit notes; proper returns | same |
| M4 | Real eTIMS: tax classes, outbox, sandbox client, item and stock registration, purchase matching | `design-etims.md` |
| M5 | Bank and M-Pesa reconciliation | capability map A8 |
| M6 | Recurring invoices, bills, expenses | A9 |
| M7 | Price lists and customer-specific pricing (payer-type pricing) | A5, [G] |
| M8 | VAT3 helper and statutory remittance summaries (PAYE, SHIF, NSSF, Housing Levy) | B2 |
| M9 | Fixed assets and budgets | A13 (after M1) |
| M10 | Petty cash | [D] |

**Operations**

| ID | Item | Design |
|---|---|---|
| O1 | Multiple locations per branch, reorder rules (suggested POs), serial and lot tracking, valuation method setting | A6 |
| O2 | Barcode scan workflow and label printing | A7 |
| O3 | CSV import wizard (products, customers, opening stock and balances) with QuickBooks, Zoho and Odoo templates | A10 |
| O4 | Transaction-safety sweep (28 unmeasured transaction sites) | [G] |
| O5 | Shift cash-up | P7 |
| O6 | CRM and leads | A11 |
| O7 | Light manufacturing, bills of materials | A12 |
| O8 | Branch on every transactional table; per-branch numbering; group roll-up reporting; sync | A15 |
| O9 | API, webhooks, connectors | A14 |
| O10 | Workflow rules beyond approvals | [R] |

**Mobile field-task app** (separate project, not started, designs only)

| ID | Item |
|---|---|
| F1 | Request-scoped user (the process has one signed-in user; `SessionManager` and `PermissionService` cache one user) |
| F2 | Task tables, state machine, `FieldTasks` service, `NumberSequence.FIELD_TASK` |
| F3 | Mobile HTTPS server (`com.kaziflow.mobile`), pairing, tokens, lockout; `jdk.httpserver` in `module-info.java` and all three installer scripts (currently absent from the jlink `--add-modules` lists) |
| F4 | Dispatch Board module and Settings screens (Task Types, Mobile Devices) |
| F5 | Delivery and stock-transfer integration; proofs through `Attachments` (a bytes-based add) |
| F6 | React Native app (pairing, login, tasks, offline queue, signature, photo, receipt photo, optional SMS code, Swahili) |
| F7 | API contract file (`openapi.yaml`), agreed before the app is built |

---

## 6. Engineering health

| ID | Item | Evidence |
|---|---|---|
| E1 | 25 JUnit tests fail on a clean tree (IndustryProfile 10, KESFormatter 13, AfricasTalkingService 2); each needs "update the expectation or fix the code" | [G] baseline not re-run by me |
| E2 | `PayrollDAOTest` does not compile (NHIF replaced by SHIF) and is excluded | [G] |
| E3 | CI would be red | [G] |
| E4 | Three version numbers: `UpdateService.CURRENT_VERSION` 2.0.0, `pom.xml` and installers 1.0.0, and old commit messages say v13.1 | [G] |
| E5 | `TxnRaceProbe` measures only `SaleDAO.save` (0 of 300); 28 other transaction sites not measured | [G] |
| E6 | The legacy fixture `legacy-v11.42-populated.db` cannot be regenerated; keep it | [G] |
| E7 | The zip contains `.git`, but my review copy was extracted without it; work on v12.8 must start from a copy with history so each stage can be committed | [S] |

---

## 7. Unverified or only checked on Linux

| ID | Item |
|---|---|
| U1 | The Windows build of everything: time zones (v12.2), attachments "Open" (`java.awt.Desktop`), approvals dialogs and banner, purchasing page host, emoji glyphs |
| U2 | Owner's Windows checks still pending: a sale completes; receipt time equals the clock; "today's sales" around midnight; Reports Overview; Settings, Payment Methods and Demo Company; M-Pesa flow |
| U3 | OpenJFX here is 11, the project targets 21: `mvn javafx:run` on Windows is the final word |
| U4 | The Approvals wiring in `PurchasesView` and `StockTakeView` is covered by DAO checks and compilation, not a simulated click |
| U5 | Restoring an old backup without the `attachments` table runs the migrations; not tested with a real old backup |
| U6 | The batch dispense behaviour (B7) at the till |
| U7 | Vertical modules' "today" figures after the time-zone change |
| U8 | Everything in the three design documents: designed from reading code, nothing compiled or run |
| U9 | No KRA specification has been read; the route recommendation is inference |
| U10 | The vendor findings in the capability map come from vendor pages, not checked for Kenya |
| U11 | I have not re-run the full regression or the JUnit baseline here; v12.5 compiles (442 classes) in the sandbox |

---

## 8. External dependencies (outside the code)

| ID | Item |
|---|---|
| X1 | KRA: integrator onboarding, sandbox access, OSCU/VSCU specifications, certification test cases, what a receipt must show while pending, offline VSCU behaviour |
| X2 | Each client's own KRA PIN and eTIMS onboarding, with the integrator's details on KRA's form |
| X3 | Legal text: EULA licensor, retention and audit expectations if statutory books are claimed |
| X4 | Statutory rates (PAYE, SHIF, NSSF, Housing Levy, VAT) re-checked whenever touched; Employment Act leave minimums checked before seeding |

---

## 9. Proposed order (dependencies, not dates)

1. **Fix the cheap, true bugs first:** B2 (PIN key), B3 and B4 (seeded identity), B10, B11, S5, S1. Each is small and independent.
2. **v12.8, receivables unit:** M2 with B1, B8, B9, B33 (credit tender at the till, receipts and allocations, customer limit and terms, one `Receivables` service replacing the six Deni readers, one ageing page). Keeps Deni entries; nothing deleted.
3. **Engineering health:** E1 to E3, O4.
4. **Credit notes** (M3, with B5 to B7 and decisions D13, D14).
5. **Tax classes and eTIMS data prerequisites** (start the KRA paperwork now), then the queue and sandbox client.
6. **Ledger** (M1), after the documents it posts exist.
7. **Mobile** (F1 first), after the transaction sweep.
8. **Analytics, import wizard, reconciliation, price lists, locations and barcodes** as the owner orders them.

## 10. How to keep this register honest

- Tick an item only with a check that failed before the change and passes after (mutation-tested, per `HANDOFF.md`).
- When an item is finished, move its text into that version's changelog and delete it here; do not leave "fixed" rows.
- Add an item the moment a bug is found, with where it was found and whether it was re-checked.
- Items marked [G] must be re-checked in code before anyone works on them.
