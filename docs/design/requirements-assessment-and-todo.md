# Requirements assessment and TODO (written during v12.6, November 2026)

**Question asked by the owner:** have we met all functional and non-functional requirements and features of an ERP/MIS, compared properly, and what must be attended to seriously?

**Answer: no.** KaziFlow is a solid, honest *core* (sales, stock, purchasing, people, approvals, analytics foundation) with an unusually strong verification habit, but it is not yet a complete ERP, and it has **security, tax-compliance and data-integrity gaps that matter more than any missing feature.** The most serious ones are in section 6, priority P0.

## 1. How to read this document
- **MET** = I ran a check that proves it (the check is named). **PARTLY** = exists but with a stated gap. **NOT MET** = absent or known broken. **NOT MEASURED** = I have no evidence either way; it is a risk, not a finding.
- "Read in code" means I read the source, not that I attacked it.
- Sources for the comparison baseline: generic ERP requirement checklists (TechTarget, NetSuite, SelectHub, ERPResearch) and a published NFR checklist for ERP selection (Resulting IT, "101 NFRs"); for Kenya: the Data Protection Act 2019 and ODPC guidance, KRA's eTIMS pages and 2024 taxpayer guidelines, KPMG's 2026 tax alert on eTIMS validation, KRA's May 2026 guide on income and expense validation, and Odoo's published Kenya localisation (as a reference competitor). These are vendor/advisory sources, a baseline of what buyers and regulators expect, not a certification standard.

## 2. Scoreboard
| Area | Verdict |
|---|---|
| Core transactions (sales, stock, purchasing) | PARTLY — works and is tested, with correctness gaps (returns, VAT/discount, receivables) |
| Accounting / finance | NOT MET — no ledger, no bank reconciliation, no statutory books |
| HR / payroll / leave / attendance | PARTLY — leave and attendance finished in v12.6; payroll's statutory calculations are unverified (its own test file does not compile) |
| Tax compliance (KRA eTIMS, VAT, statutory returns) | NOT MET — honest local numbering only; no certified eTIMS integration, no credit notes |
| Reporting and analytics | PARTLY — overview done; sales and inventory analytics not built |
| Administration (users, roles, audit, approvals, attachments) | PARTLY — strong foundations; login hardening missing |
| Multi-user / multi-branch | NOT MET — LAN mode is unauthenticated (critical); no branch on transactions |
| Security (non-functional) | NOT MET in places that matter (LAN server, hardcoded licence secret, default login in the AI prompt) |
| Reliability and data integrity | PARTLY — strong where measured; 28 transaction sites unmeasured |
| Performance and scalability | NOT MEASURED |
| Usability and localisation | PARTLY — new screens have honest empty states; the UI is almost entirely hardcoded English |
| Data protection (Kenya DPA 2019) | NOT MET — no tooling |
| Maintainability and testing | PARTLY — excellent custom checks; the standard JUnit suite and CI are red |

## 3. Functional requirements

| Module | Expected of an SME ERP/MIS | KaziFlow today | Status |
|---|---|---|---|
| Sales / POS | Till, receipts, tender types, discounts and loyalty, returns with credit notes, customer credit, quotations, price lists, barcode | Till, receipts (local time verified), payment methods as data, loyalty, quotations, M-Pesa STK push. **No credit tender; returns do not touch the sale, VAT or eTIMS and are booked as cash; VAT is computed before the loyalty discount; no price lists; barcode scanning not checked.** | PARTLY |
| Inventory | Products, categories, movements, stock take, transfers, batches/expiry, reorder, valuation, ageing, ABC | Products, movements, stock take (fixed v12.4), transfers, batches. **Two definitions of stock value; POS categories hardcoded; batch dispense inside a sale suspected to deadlock (not tested); inventory analytics not built.** | PARTLY |
| Purchasing | RFQ/PO, goods receipt, supplier invoice match, partial receipt, supplier payments, payables ageing, supplier price history | Order desk, record-goods-received, quick order, approvals, invoice and eTIMS number capture at creation (v12.5). **Receive button takes no invoice number; no partial receipt; no supplier payment or ageing; no price history.** | PARTLY |
| Customers / CRM | Customer file, statements, receivables, follow-ups, pipeline | Customers, loyalty, a separate credit book (Deni), SMS. **Receivables are only what is typed into Deni; no statements; no pipeline.** | PARTLY |
| Finance / accounting | General ledger, journals, trial balance, P&L, balance sheet, bank/M-Pesa reconciliation, budgets, fixed assets, VAT return | Expenses, derived finance summary. **No ledger (`accounts.balance` is never written); no reconciliation, budgets or assets.** | NOT MET |
| HR | Employees, attendance, leave with balances and approvals, payroll with statutory deductions, payslips, statutory returns, contracts and documents | Employees, **leave (types, working-day counting, holidays, balances, approvals) and attendance (honest day report) finished v12.6**, document attachments (v12.3), payroll with SHIF/AHL/NSSF/PAYE. **Payroll calculations not verified by any passing test (`PayrollDAOTest` does not compile); no statutory return outputs; no appraisal/recruitment.** | PARTLY |
| Compliance (Kenya) | Certified eTIMS (OSCU/VSCU), credit/debit notes, buyer PIN and supplier eTIMS number on purchases and expenses, VAT, PAYE/SHIF/NSSF/AHL remittances | Honest `LOCAL-` numbers; supplier invoice and eTIMS number stored on purchases. **No certified integration, no credit notes, no remittance reports.** | NOT MET |
| Reporting / analytics | Dashboards, sales/product/customer/staff analytics, inventory analytics, scheduled and exportable reports | Overview with written metric definitions, drill-downs, safe CSV exports. **Sales and inventory analytics not built; nothing scheduled.** | PARTLY |
| Administration | Users, roles/permissions, audit trail, approvals/workflow, attachments, configuration, custom fields/modules | Dynamic positions and permissions, hash-chained audit log, approvals engine (2 gated actions), attachments, custom modules. **Per-button permissions not swept; AI panel not gated; no login lockout.** | PARTLY |
| Integrations | M-Pesa, SMS, bank, accounting export, API | M-Pesa and SMS present. **M-Pesa callback hardcoded to the old domain; SMS tests failing; no API; no accountant export.** | PARTLY |
| Multi-branch / multi-device | Branch-aware data and reports, secure sync | LAN client/server mode exists. **Insecure (see 6, S1); no `branch_id` on sales, expenses, purchases or products.** | NOT MET |
| Data onboarding | Import of products, customers, opening balances | **No import** (only custom-module CSV). | NOT MET |
| Industry modules | Hotel, restaurant, school, fuel, gym, SACCO, clinic | Present. **Seeded starter content (including fuel prices), `COUNT(*)+1` numbering in 8 DAOs, day boundaries untested.** | PARTLY |

## 4. Non-functional requirements

| Category | Requirement (baseline) | Today | Evidence | Status |
|---|---|---|---|---|
| Security — network | Authenticated, encrypted client/server traffic | **The LAN server runs any SQL a connecting program sends: no login, no key, no encryption, listens on all interfaces.** Anyone on the network could read or change the whole database. | Read in code (`NetworkServer`: `serverSocket.accept()` → `executeUpdate(req.sql)`). Not exploited. | NOT MET (critical) |
| Security — authentication | Strong password policy, lockout, MFA or at least throttling, first-run credential change | Passwords are hashed with BCrypt. **Minimum is 6 characters; no lockout or throttling found; no session idle timeout found; a default admin login exists.** | Read in code | PARTLY |
| Security — authorisation | Role-based, least privilege, enforced server-side | Dynamic positions; permission checks in services; `EnforcementCheck`, `PermissionsCheck`, approvals/attachments/leave services enforce their own rules. **Per-button sweep and AI-panel gating outstanding.** | Checks pass | PARTLY |
| Security — audit | Tamper-evident log of who did what | Hash-chained audit log; every new feature since v12.3 writes to it (counted in checks). **Reads of personal data are not logged.** | `AuditLog`, checks | MET for changes |
| Security — secrets | No secrets in code | **Licence signing secret hardcoded (labelled "CHANGE IN PRODUCTION"); default admin credentials written into the AI assistant's prompt, which is sent to a third party.** | Read in code (guide §11) | NOT MET |
| Security — data at rest | Encrypted database | Optional file-level AES-256-GCM (database encrypted when the app is closed). **While the app runs the plain database file is on disk; behaviour on crash and backup interaction not tested.** | Read in code | PARTLY / NOT MEASURED |
| Reliability — integrity | ACID writes, no lost/partial updates | SQLite transactions; gapless numbering (`NumberSequence`); migration with backup and verified copy. **`completeStockTake` was broken until v12.4 (measured). 30 transaction sites start deferred; one probed (sales: 0 of 300 failed under pressure), 28 not.** | `ApprovalGatesCheck` stress, `TxnRaceProbe` | PARTLY |
| Reliability — backup/recovery | Scheduled backup, tested restore, retention | Daily backup scheduler and a restore function exist. **No check restores a backup; restore with encryption or LAN not tested.** | Read in code | NOT MEASURED |
| Performance | Stated response targets, tested on realistic volume | **No benchmark exists.** Several screens read the database on the UI thread; some lists are unbounded. | — | NOT MEASURED |
| Scalability | Handles growth in users, branches, data | Single-file SQLite; fine for one shop. No volume test; multi-branch not designed. | — | NOT MEASURED |
| Usability | Consistent, accessible, localised, clear errors | New screens give plain-words errors and honest empty states and were rendered and inspected. **Only 1 of 46 view files uses the translation system; 172 strings translated into Swahili; everything I built in v12.3 to v12.6 is English-only. Accessibility and keyboard use not checked.** | Counted | PARTLY |
| Compatibility | Supported OS/runtime, tested | Java 21 + JavaFX 21 on Windows, verified by the owner by hand. Automated checks run on JavaFX 11 headless under Linux. | — | PARTLY |
| Maintainability / testability | Automated tests in CI, current docs | 40+ custom check suites with mutation testing, every unit documented. **Standard JUnit: 25 stale failures and one file that does not compile; no evidence CI runs the custom checks.** | Regression runs | PARTLY |
| Time zones | Correct local days | Fixed in v12.2, checked in 7 zones. | `run-timezones.sh` | MET |
| Data protection (law) | Support DPA 2019 duties | **None built:** no data-subject export or erasure, no retention settings, no personal-data access log, no breach record. Personal data is stored in a plain SQLite file. | Read in code | NOT MET |
| Operations | Installer, upgrade path, versioning, error reporting | Installer exists. **Three different version numbers; EULA names an individual; errors mostly go to `printStackTrace`.** | Guide §11 | PARTLY |

## 5. Regulatory picture (Kenya) — what the sources say
- **KRA validation from 2026.** From 1 January 2026 iTax validates income tax returns against eTIMS data at submission; expenses that do not tie to supplier eTIMS invoices carrying the buyer's correct PIN may be disallowed or block filing (KPMG tax alert; KRA May 2026 user guide). **Implication:** supplier eTIMS number and *buyer PIN* on every purchase and expense matter more than before. v12.5 stores the supplier's invoice and eTIMS number on purchases; expenses and the Receive step do not yet, and there is no check that the buyer PIN was on the invoice.
- **System-to-system integration needs certification.** KRA's pages describe the OSCU/VSCU route: build against the sandbox, submit the integration software and documents, KRA technical and administrative review, then an interim approval certificate; a third-party integrator or self-integration route. It also lists credit notes and an auditable invoicing environment as requirements. **This depends on the owner registering and starting the onboarding with KRA.** Odoo's Kenya localisation ships an OSCU integration with eTIMS as the competitive reference.
- **Data Protection Act 2019.** Businesses holding personal data are data controllers/processors with duties including registration with the ODPC (subject to thresholds), lawful and minimal processing, retention limits, rights of access/rectification/erasure, data protection by design, restrictions on transfers out of Kenya and breach notification to the ODPC within 72 hours (ODPC guidance; law-firm summaries). The business owes these duties, but a product used by SMEs is expected to *support* them. The AI assistant sending business data to a third party is directly relevant.
- **Statutory payroll.** PAYE, SHIF, NSSF and the Housing Levy have monthly remittance obligations; rates must come from data (the project rule) and be verified against official sources, which has not been done in this assessment.

## 6. Prioritised TODO

Sizes: S = hours, M = days, L = a week or more. "Owner" = needs a decision or action from the owner.

### P0 — security and legal exposure (before anyone relies on LAN mode or sells the product)
| ID | Item | Why | Size |
|---|---|---|---|
| S1 | **Secure or disable LAN mode.** Require authentication (shared key handshake), encrypt (TLS), stop accepting raw SQL (named operations only), bind to the chosen interface. Until done: off by default, with a clear warning. | Anyone on the network can read or change everything, including password hashes. | L |
| S2 | **AI assistant:** remove the default login from its prompt; ask before sending business data to a third party; gate the panel by permission. | Credentials leak to a third party; finance data reachable without finance access. | S–M |
| S3 | **Licence signing:** asymmetric signatures (public key in the app, private key kept offline). | Anyone with the jar can forge licences. | M |
| S4 | **Login hardening:** throttling/lockout, 8+ character policy with a common-password check, idle session timeout, forced change of the default admin password at first run. | Basic expectations in every NFR checklist. | M |
| S5 | **Database encryption:** decide the model (plain file while running is weak); test crash, backup and restore with it. | A stolen laptop or backup. | M |
| P1-DPA | **Data-protection toolkit:** export and erase a person's data, retention settings, access log for personal data, breach record, privacy notice text, no third-party transfer without consent. | Legal duty of every Kenyan business using the product; reputational risk. | M–L |

### P0 — money and tax correctness
| ID | Item | Why | Size |
|---|---|---|---|
| T1 | **Credit notes and returns:** a return links to its sale, reverses VAT, issues a credit note, refunds by the original tender. | Currently booked as cash with no VAT and no credit note. | M |
| T2 | **VAT with discounts:** VAT on the discounted taxable value. | VAT is overstated whenever points are redeemed. | S |
| T3 | **eTIMS for real** (owner starts KRA onboarding): OSCU/VSCU integration, sandbox, certification; buyer PIN checks; supplier eTIMS number on expenses and on Receive. | KRA validation from 2026; the product must not look compliant when it is not. | L (+ owner) |
| T4 | **Payroll verification:** fix `PayrollDAOTest`, add hand-computed checks for PAYE, SHIF, NSSF, Housing Levy, rates verified against official sources and held as data; remittance reports. | Payroll is the highest-stakes calculation and has no passing test. | M |
| T5 | **Ledger decision** (owner): real double-entry ledger, or label everything "management accounts" and say so on screen. | Today the finance screens look like accounting but are not. | L / S |

### P0 — data integrity
| ID | Item | Why | Size |
|---|---|---|---|
| D1 | **Transaction-safety sweep** of the 28 unmeasured sites; `BEGIN IMMEDIATE` where a transaction reads then writes; extend `TxnRaceProbe`. | One site was broken in production code until v12.4. | M |
| D2 | **Backup and restore proof:** a check that backs up, wipes, restores and compares; includes encrypted databases; retention policy; restore warning screen. | A backup that has never been restored is a hope. | M |
| D3 | **Batch dispense inside a sale:** reproduce the suspected deadlock with an active batch, then fix. | A sale could fail for batch-tracked products. | S–M |
| D4 | **Numbering** for the eight vertical-module DAOs via `NumberSequence`. | `COUNT(*)+1` fails under concurrency. | M |
| D5 | **LAN concurrency test:** two clients selling at once (after S1). | The known `SQLITE_BUSY_SNAPSHOT` pattern in checkout. | M |

### P1 — verification and quality
| ID | Item | Why | Size |
|---|---|---|---|
| V1 | **Owner's Windows checklist** (owner): a sale, receipt time, midnight "today", Overview, Settings → Payment Methods/Demo/Approval Rules/Leave Types, Record Goods Received, an order from the desk, attach a PDF, leave request and approval, attendance day. | Everything in the sandbox ran on JavaFX 11 under Linux. | S (owner) |
| V2 | **CI:** fix the 25 stale JUnit tests, make `PayrollDAOTest` compile, run the custom check suites and the 7-zone run on every push. | CI has been red since v11.18; the best tests are not in it. | M |
| V3 | **Performance baseline:** generate 100,000 sales and 50,000 products; time the till, search, Overview, exports and imports; add pagination and move UI-thread database reads to background tasks where slow. | Not measured at all. | M |
| V4 | **Accessibility and keyboard pass** on the main screens. | Not checked. | S–M |
| V5 | **Translate everything:** move hardcoded strings of all screens (including the v12.3–v12.6 ones) into the bundles; complete Swahili. | 1 of 46 view files uses i18n. | M–L |

### P1 — features an ERP/MIS is expected to have
| ID | Item | Size |
|---|---|---|
| F1 | Sales analytics (summary with heat map, products, categories, customers, staff, payments, discounts and refunds) | L |
| F2 | Inventory analytics (valuation with one definition of stock value, movement, ageing, ABC, reorder, expiry, shrinkage) | L |
| F3 | Import wizard (products, customers, opening stock, opening balances; preview then confirm) | M |
| F4 | Purchasing completion: Receive step with invoice and eTIMS numbers, partial receipt, supplier payments, payables ageing | M–L |
| F5 | Receivables: till credit tender, customer statements, link with the credit book | M |
| F6 | Branch architecture decision (owner) and `branch_id` on sales, expenses, purchases, products | L |
| F7 | Statutory outputs: PAYE/SHIF/NSSF/Housing Levy remittance reports, VAT return helper | L |
| F8 | Approvals beyond two actions (expenses, discounts, refunds); fold payroll, SACCO, returns and leave flows into one engine | M |
| F9 | Per-button permission sweep | M |
| F10 | Bank/M-Pesa reconciliation (after T5) | L |

### P2 — hygiene and decisions
Vertical modules: remove seeded starter content, never default fuel prices; M-Pesa callback and `brand.properties` addresses; three version numbers; EULA licensor and product name (owner); structured logging and an error report the owner can send; accountant export (CSV/Excel); decide whether half-day attendance and leave carry-over are wanted (both need schema changes).

## 7. Decisions needed from the owner
Ledger or management-accounts label (T5); who starts KRA eTIMS onboarding (T3); LAN mode: secure it or withdraw it for now (S1); branch architecture (F6); EULA licensor, product name and version (P2); whether to allow self-approval of leave and approvals in a one-person business (already a per-rule setting); which items above to do first (my recommendation: S1, S2, D1, T2, T1, V1, then T4, D2, F3).

## 8. Things I introduced or got wrong during this work (so they are not hidden)
- Everything built in v12.3 to v12.6 is English-only (V5).
- Approvals gate only two actions (F8).
- I called three screens "dead code" before reading the changelogs; they were unfinished work and were finished (v12.5, v12.6).
- Early in v12.6 my own tests contained vacuous assertions (`|| true`); they were replaced with real ones and mutation-tested. The pattern to watch for: a database constraint can refuse an input with a generic message, so "was refused" assertions must check the specific message.
