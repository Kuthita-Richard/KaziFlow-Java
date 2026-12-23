# Plan: real eTIMS integration

**Goes in the repo as** `docs/design/etims-integration.md`. Capability map item A4 (and the Compliance page of the depth plan, R4).
**Status:** plan from reading the source (v12.5) and KRA, Zoho and Odoo material found during research. Nothing built, nothing run, **no KRA specification was read in full**. The first step of this plan is to read it.
**Depends on:** `design-credit-sales-and-credit-notes.md` (credit notes), and data prerequisites in section 4 (tax classes, per-line VAT, customer PIN, real business PIN). Those prerequisites are valuable even if KRA integration is delayed.

## 1. What exists today (checked in the source)

| Fact | Where |
|---|---|
| `ETIMSService` creates a **local** counter `LOCAL-<year>-<seq>` (status `local`) after each sale. Nothing is sent to KRA. `isConnected()` returns `false`. `getTransmittedSerial` returns a number only for status `transmitted` or `verified`, so receipts cannot print a KRA number that KRA never issued. | `ETIMSService`, `ReceiptPrinter` |
| The serial is generated on a **new thread started after the sale commits** (`new Thread(...).start()`), and on failure returns the text `ETIMS-PENDING` and is never retried. Fine for a local counter; **not acceptable for real transmission**. | `SaleDAO.saveOnce`, `ETIMSService` |
| `etims_serials` stores one row per sale (`serial`, `sale_id`, `status`). No request, response, attempts or error. | `ETIMSService.ensureTable` |
| VAT is **one global rate** (`VATConfig`), switchable on or off. There is no tax class on a product or sale line, and a sale stores only total VAT. | `VATConfig`, schema |
| `customers` has no KRA PIN column. | schema |
| `purchases` has `supplier_invoice_no` and `supplier_etims_no` (v12.5), captured as typed text and not checked with KRA. | `PurchaseDAO.ensureColumns` |
| The default database seeds `business_name = 'Kamau Hardware & Supplies'`, an invented KRA PIN and a receipt footer into **every** new database. A real eTIMS integration cannot start from an invented PIN. | `DatabaseManager.seedDefaultData` |
| `NumberSequence` is per document type only. There is no per-branch scope, and `sales` has no `branch_id`. | `NumberSequence`, schema |
| Existing guards: `EtimsHonestyCheck`, `TrustGuardTest` (fake-serial phrase). | `tools/checks`, tests |

## 2. What KRA and the other products tell us (verified on the pages found; not the full specification)

- **Routes.** KRA lists the online portal (eTIMS Online / eCitizen), the eClient solutions (Windows, Android, multi-paypoint), and **system-to-system integration through OSCU or VSCU**. OSCU is described as suited to taxpayers using an **online** invoicing system; VSCU as suited to taxpayers with **many transactions or bulk invoicing**. A practitioner article says OSCU needs a **stable connection** at the branch.
- **Integrators.** KRA lets a taxpayer **self-integrate** or use a **KRA-verified third-party integrator**. Zoho Books and Odoo each act as integrators: on KRA's form the taxpayer enters the vendor's PIN and name and the software's name and version, plus a **device serial number** that the software generates. KRA publishes the OSCU and VSCU specifications and a **sandbox registration guide**.
- **Document types.** The technical specification (v2.0, April 2023) lists receipt types SALE, CREDIT NOTE and DEBIT NOTE, and receipt labels including normal, copy, training and **proforma**. A credit note must reference the original invoice; KRA's online guide describes **partial and full** credit notes with a reason.
- **Credit notes come from the same solution** that issued the invoice (practitioner guidance; confirm with KRA).
- **Buyer PIN.** The buyer must give their PIN at the time of sale if they want to claim input VAT; a wrong PIN is fixed by a **full credit note and a new invoice**.
- **Branches.** KRA needs **independent sequences per branch**; Odoo keeps separate invoice sequences per branch for this reason. A returned sale is credited through the integration that issued the invoice, even if the goods came back at another branch.
- **Stock and items.** Zoho pushes and fetches **items**; Odoo registers products and **sends stock movements** to KRA automatically.
- **Failure handling.** A practitioner article notes a document can sit in the books but not at KRA if transmission fails, so pending and failed documents must be reviewed.

**What I do not know and must read in the specification before coding:** the exact API endpoints and payload fields; how a VSCU signs a receipt while the PC is offline and when it uploads; the tax-type codes and their rates; the item classification, packaging and quantity unit code lists; how decimals and rounding are validated; the time format and zone KRA expects; the reasons list for credit notes; what a receipt must print (QR, SCU data, invoice number) and what may print while a document is pending; certification steps and any fees for an integrator.

## 3. Route decision

| Option | Fits KaziFlow? | Notes |
|---|---|---|
| eClient or eTIMS Lite used **beside** KaziFlow | Poor | Double entry; defeats the point. Acceptable as an interim for a small client only. |
| **OSCU** integration | Partly | Online; a branch without internet cannot sell a compliant invoice. KaziFlow is offline-first. |
| **VSCU** integration | Best on paper (inference) | Designed for high volume. Whether it can sign receipts offline, and how it uploads later, is the question the specification must answer. |
| Use a **certified integrator's API** instead of certifying KaziFlow | Possible (inference, not researched) | Faster to start, costs a dependency and fees, and ties the product to a vendor. |

**Recommendation (inference, not verified):** target **VSCU**, with the transmission queue (section 5) built so that OSCU can be added behind the same interface. Confirm with KRA, and decide between becoming a registered integrator and using someone else's before writing integration code.

## 4. Data prerequisites (build these first; they stand alone)

| Prerequisite | Change |
|---|---|
| **Tax classes as data** | `tax_classes(code, label, rate, kra_code, active)`. Rates and KRA codes are rows, not constants. `VATConfig` becomes "the default class". Empty until the owner or the starter pack creates them; the KRA codes come from the specification. |
| **Tax class on products and sale lines** | `products.tax_class_code`; `sale_items.tax_class_code` and `sale_items.vat_amount`, written at sale time (a snapshot, like `cost_price`). Old sale lines stay NULL and are treated through the sale's own VAT ratio. |
| **Real business identity** | Settings for business legal name, KRA PIN, VAT-registered yes/no, branch code. **Stop seeding an invented PIN, name and footer** (this bug is independent and should be fixed first). A business with no PIN set cannot enable eTIMS, and the screen says so. |
| **Customer PIN** | `customers.kra_pin` (shared with the credit design), captured at the till when the customer asks for it, validated for format only (the check against KRA is a later step). |
| **Branch on documents** | `branch_id` on `sales`, and per-branch numbering in `NumberSequence` (scope key). Also needed by the ledger. |
| **Loyalty discount and VAT** | The treatment of the discount before VAT is decided (capability map B2), because a KRA invoice must show the correct taxable amounts. |
| **Per-line rounding rule** | One documented rounding rule at the line level, shared with the ledger. KRA validates the arithmetic of its payload. |

## 5. Architecture

A JavaFX-free package `com.kaziflow.etims`, like `com.kaziflow.network`, so it can be compiled and tested headless against real SQLite and a fake KRA server.

```
SaleDAO / CreditNoteService  --(same transaction)-->  etims_documents (status 'pending')   [outbox]
                                                          |
EtimsWorker (background, one at a time) --> EtimsMapper --> EtimsClient (HTTP, okhttp already a dependency) --> VSCU or OSCU
                                                          |
                         response stored; status 'transmitted' or 'rejected' or 'failed' (with retry and backoff)
```

- **Outbox, not a fire-and-forget thread.** A sale's `etims_documents` row is inserted **inside the sale transaction**. If the sale rolls back, so does the row. A worker drains the queue and retries with backoff. This replaces the current `new Thread(...)`.
- **Idempotency.** `UNIQUE(doc_type, source_type, source_id)`. A retry after a timeout must not create a second invoice at KRA; the client checks for an existing result before resending (details depend on the specification).
- **Configuration.** Mode (sandbox or production), device serial, branch code, credentials. Credentials are stored encrypted (the project already encrypts the database at rest) and never printed or logged.
- **Interface.** `EtimsGateway` with `submitSale`, `submitCreditNote`, `registerItem`, `sendStockMovement`, `fetchPurchases`. A `FakeKraServer` implements it for tests, and an `EtimsClient` talks to KRA.
- **Single owner.** Only the host PC (or the SERVER in network mode) runs the worker, so two PCs do not both transmit the same queue.
- **Offline.** A sale made offline is saved with a pending document. The receipt prints the local number and a plain status line, never a KRA number. What the receipt may legally show while pending needs KRA's answer.

### Data (additive)

```sql
CREATE TABLE IF NOT EXISTS tax_classes (code TEXT PRIMARY KEY, label TEXT NOT NULL, rate REAL NOT NULL, kra_code TEXT, active INTEGER NOT NULL DEFAULT 1);

CREATE TABLE IF NOT EXISTS etims_documents (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  doc_type TEXT NOT NULL CHECK(doc_type IN ('SALE','CREDIT_NOTE','DEBIT_NOTE','PROFORMA')),
  source_type TEXT NOT NULL, source_id INTEGER NOT NULL,
  branch_code TEXT,
  local_number TEXT NOT NULL,                       -- the existing LOCAL-… for sales, CN-… for credit notes
  status TEXT NOT NULL DEFAULT 'pending'
    CHECK(status IN ('not_required','pending','sending','transmitted','rejected','failed')),
  attempts INTEGER NOT NULL DEFAULT 0, last_error TEXT, next_try_at TEXT,
  request_json TEXT CHECK(request_json IS NULL OR json_valid(request_json)),
  response_json TEXT CHECK(response_json IS NULL OR json_valid(response_json)),
  kra_invoice_no TEXT, scu_serial TEXT, receipt_signature TEXT, qr_data TEXT,
  transmitted_at TIMESTAMP,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  UNIQUE(doc_type, source_type, source_id));

CREATE TABLE IF NOT EXISTS etims_items (
  product_id INTEGER PRIMARY KEY REFERENCES products(id),
  item_code TEXT, classification_code TEXT, packaging_unit TEXT, quantity_unit TEXT,
  status TEXT NOT NULL DEFAULT 'unregistered', last_error TEXT, registered_at TIMESTAMP);
```

`etims_serials` stays (history) and is read, not written, once the new flow is live. **Nothing is deleted.** `getTransmittedSerial` is rewritten to read the new table and keeps its contract: a KRA number appears **only** when `status = 'transmitted'` and a stored response contains it.

## 6. Screens

1. **Settings, eTIMS:** business PIN and VAT status, branch code, device serial (generated), mode, integrator details to copy onto KRA's form, a **connection test**, and the checklist of onboarding steps with a tick for each.
2. **Tax classes** editor (Settings), and a tax class field on the product form.
3. **eTIMS status page** (Compliance): counts of pending, failed, rejected, transmitted; a list of documents needing attention with the error text in plain words and a **Retry** button; a sale-level badge in Sales History.
4. **Till:** customer PIN field (optional), a clear banner when eTIMS is on but unreachable ("Sales are being queued").
5. **Receipt:** prints KRA data only for transmitted documents (existing rule); otherwise the local number and a plain "pending" line.
6. **Compliance report:** transmitted versus pending by day; documents rejected; expenses lacking an eTIMS invoice (uses `supplier_etims_no`); input VAT.

## 7. Credit and debit notes

- Created from the credit note service (credit design), queued as `CREDIT_NOTE` referencing the original document's KRA invoice number. If the original was never transmitted, the credit note is **flagged and not sent** (it would reference nothing), and the screen says so.
- Validation matches KRA's: quantities and values cannot exceed the original.
- A wrong buyer PIN is corrected by a full credit note plus a new invoice, which the credit note dialog offers as a guided action.
- Reasons come from KRA's list, stored as data (`credit_note_reasons`).

## 8. Items, stock and purchases (later phase)

- **Item registration:** every product that is sold must be registered with KRA with its classification and unit codes. Products that are not registered cannot be on a transmitted invoice, and the till warns before the sale.
- **Stock movements:** Odoo sends these automatically; Zoho pushes items. The specification must say which of KaziFlow's movements (receipts, adjustments, transfers, sales) must be reported. Build after sales transmission works.
- **Purchases:** fetching and matching supplier invoices already held in KRA's portal (Zoho and Odoo both do) lets the owner confirm input VAT. Build last.

## 9. Testing (what "done" means)

- **Sandbox first.** Register in KRA's sandbox and keep recorded fixtures of requests and responses. Production only after the sandbox suite passes and a pilot client is ready.
- **Fake KRA server** in `tools/checks` for failure injection: timeout, 5xx, a duplicate response, a rejection with a reason, partial acceptance, an unreachable network that returns mid-queue.
- **Checks:** a sale produces exactly one pending document in the same transaction; a rolled-back sale leaves none; a retry after a timeout does not create a second KRA invoice; the receipt prints a KRA number only for `transmitted`; credit note references and validation; per-branch numbering under two PCs; rounding at line level matches the payload totals; the queue drains in order after an outage; secrets never appear in logs (a scan check); `EtimsHonestyCheck` and `TrustGuardTest` still pass.
- **Mutations to confirm are caught:** print a KRA number for a pending document; send without storing the response; drop the unique constraint; insert the document outside the sale transaction; ignore a rejection; retry without a limit; use the global rate instead of the line's class; log the credential.
- **Time:** the specification's timestamp format and zone are read first; the existing `DbTime` rules (UTC storage, local display) are kept, with an explicit conversion at the KRA boundary and a 7-zone check.

## 10. Owner-side work (external; start now)

These are not code. I do not know their exact steps, durations or fees; each must be confirmed with KRA.
1. Decide: become a registered integrator, or use an existing integrator.
2. KRA contact for integrator onboarding, sandbox access, the OSCU and VSCU specifications, and certification test cases.
3. For each client business: their own KRA PIN, eTIMS onboarding on the portal, and the form where they enter the integrator's PIN and name, the software's name and version, and the device serial KaziFlow generates (the same shape Zoho Books and Odoo document).
4. Ask KRA what a receipt must show while a document is pending, and how a VSCU behaves offline.
5. Ask whether a business can hold more than one device or branch under one PIN with KaziFlow, to match the branch design.

## 11. Order of work

| Step | Content | Done when |
|---|---|---|
| E0 | Read the OSCU and VSCU specifications; fill the "do not know" list in section 2; settle the route; start the KRA paperwork | A written note with answers and the chosen route |
| E1 | Data prerequisites (section 4), including **removing the seeded invented PIN and name** | Tax classes and per-line VAT stored for new sales; old sales still report correctly |
| E2 | Outbox, worker, gateway interface, fake KRA server, sandbox sale transmission, status page | Sandbox sale round-trips; failure injection passes; receipts honest |
| E3 | Credit notes (after the credit design R4) | Partial and full credit notes accepted in sandbox |
| E4 | Item registration, stock movements, purchase matching | Items registered before first sale; movements reported as the specification requires |
| E5 | Production pilot with one client | A week of real sales with zero untracked documents |
| E6 | Compliance report and the remaining depth-plan items | Pending and failed counts match the queue |

## 12. Risks and what is not verified

- **I read no KRA specification.** Everything in section 2 comes from KRA's public pages and guides and vendor documentation found in searches, not from the API documents. The route recommendation is an inference.
- **Regulation and requirements move.** Re-check obligations and dates with KRA or an accountant before promising compliance to any client.
- **Certification can take time** outside the owner's control.
- **Offline selling** is the hardest requirement for an offline-first product and depends on how VSCU works.
- **Money is stored as `REAL`.** Line-level rounding and the payload's decimal checks must be measured against real data in E1.
- **Concurrency.** Every new write must follow the transaction rules (`BEGIN IMMEDIATE`, number first) and be run through `TxnRaceProbe`.
- **Windows.** Untested: the worker, the HTTP client, the settings and status screens.
