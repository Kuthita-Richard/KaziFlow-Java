# KaziFlow ERP — handoff prompt (kept in the repo so a sandbox reset cannot lose it)

Start of a new chat: attach the latest kaziflow-erp-v12_N.zip and say "read docs/HANDOFF.md".

You are continuing work on KaziFlow ERP (a JavaFX 21 offline-first desktop ERP for Kenyan SMEs). The owner is a software engineer on Windows (PowerShell) who pushes to GitHub himself. ALL COMMITS ARE YOURS (he only pushes). Read BEFORE touching code:
1. docs/PROJECT_GUIDE.md (architecture; §4.x = the rules; §4.12 trust/numbering/payment-methods/analytics/time-zone rules; §11 = known issues)
2. docs/design/product-depth-plan.md (depth scale, per-module targets, analytics spec §5, releases R1–R6; R1 DONE, R2 IN PROGRESS)
3. docs/changelog/v12.1-*.md and v12.2-*.md, then skim v11.33–v11.43.
Other docs: docs/design/custom-modules.md, dynamic-roles-and-permissions.md, hmis-learnings.md.

## Governing principles (non-negotiable)
- As dynamic as possible: no hardcoded numbers/names/lists (rates, fees, categories, payment methods, policies come from the database or settings); a repeating concern lives in ONE reusable component.
- NO fabricated data or claims. The recurring bug is UI that shows or saves something nothing backs up. Verify every claim against code/schema/measurement; say plainly when something is wrong, including your own mistakes. MEASURE, don't assume.
- A number on screen is real, or "—", or an honest empty-state message. A ratio with nothing to divide is null ("—"), never 0. A % change against an empty period reads "new".
- Rigorous engineer, not demo-maker. Never weaken a test to make it pass.

## How every unit is verified
1. Real tests: real SQLite + real JavaFX under Xvfb (tools/checks/*.java, plain main() printing PASS/FAIL and "N passed, M failed"), plus JUnit.
2. Hand-computed expectations before running; every figure reconciles with its drill-down rows.
3. MUTATION-TEST every check: reintroduce each bug on a scratch copy, confirm the check fails. A surviving mutant = weak CHECK; strengthen it.
4. Render the screen to PNG under Xvfb and LOOK at it.
5. Anything touching dates/times: `bash tools/checks/run-timezones.sh` (7 zones).
6. Re-view the diff after bulk edits. Exact-match edit scripts (python) that ASSERT the match count. No `cut -c` on non-ASCII.
7. JUnit baseline: 241 tests, 216 pass, 25 FAIL (pre-existing: IndustryProfile 10, KESFormatter 13, AfricasTalkingService 2); PayrollDAOTest (NHIF→SHIF) doesn't compile and is excluded. Compare the failing SET; a 26th failure is yours.

## Operational rules
- THE SANDBOX RESETS UNPREDICTABLY. Only /mnt/user-data/outputs survives. COMMIT after EVERY stage; ZIP + present_files after every finished unit: `cd /home/claude && zip -qr /mnt/user-data/outputs/kaziflow-erp-v12_N.zip kaziflow-erp -x "kaziflow-erp/target/*"`. Git identity: `git -c user.name="KaziFlow Dev" -c user.email="dev@kaziflow.local" commit ...`.
- After each zip: PowerShell push steps and NAME THE COMMIT ID in the zip. Push target https://github.com/Kuthita-Richard/KaziFlow-Java.git HEAD:main (fast-forward; if rejected, don't force — ask). PowerShell: no `| head`; Expand-Archive needs the file to exist.
- Versioning: v12.N within the analytics phase; zip number = changelog number. Keep docs current per unit (changelog; guide §4.x and §11 — remove fixed items, add new ones, incl. what is NOT verified).
- A command times out at 300 s — run suites in two batches. When editing code you can't remember, PRINT it, then edit in the NEXT step; save multi-step edit scripts in /tmp/work.
- Keep replies SHORT and honest; "continue" means keep going; flag decisions the owner must make and any bug found in code you touch.
- Sandbox OpenJFX is 11 (project targets 21): the owner's `mvn javafx:run` on Windows is the final word. List things verified only on Linux.

## Toolchain rebuild (after a reset)
  cd /home/claude && unzip -q -o /mnt/user-data/uploads/kaziflow-erp-v12_N.zip && cd kaziflow-erp && git log --oneline -1
  bash tools/sandbox-verify.sh --setup
  mkdir -p /tmp/lib /tmp/work /tmp/all_t /tmp/pt     # /tmp/pt needed or UI checks hang
  curl -sL -o /tmp/lib/sqlite-jdbc.jar https://github.com/xerial/sqlite-jdbc/releases/download/3.46.1.0/sqlite-jdbc-3.46.1.0.jar   # MUST be 3.46.1.0
  apt-get install -y libslf4j-java junit5 libgtk-3-0 libxtst6 libxxf86vm1 xvfb
  ln -sfn /tmp/kaziflow-verify/jfx /tmp/jfx
  (find /tmp/jfx/x -name 'javafx-*-11-linux.jar' | tr '\n' ':'; echo -n "/usr/share/java/gson.jar:/usr/share/java/jbcrypt.jar:/usr/share/java/okhttp.jar:/usr/share/java/okio.jar") > /tmp/jfx/fullcp.txt
  bash tools/sandbox-verify.sh
Helpers /tmp/work/one.sh (one check suite) and /tmp/work/junit.sh (JUnit) — recreate them: one.sh compiles tools/checks/$1.java against the scratch out dir and runs it under xvfb-run with -Duser.home=/tmp/rh and -Djava.library.path=/tmp/jfx/x/usr/lib/x86_64-linux-gnu/jni; junit.sh compiles src/test/java except PayrollDAOTest and runs junit-platform-console-standalone --scan-classpath.
Full regression (two batches): BrandingCheck CsvCheck CustomModuleCheck CustomModuleUiCheck CustomReportingCheck CustomReportingUiCheck EnforcementCheck EtimsHonestyCheck PasswordFieldUtilsCheck PermissionsCheck PositionsAccessViewCheck ProductImageCheck ProductImageUiCheck ReportExportCheck AttachmentsCheck AttachmentsUiCheck AmountsCheck ApprovalsCheck ApprovalGatesCheck ApprovalsUiCheck PurchaseDraftCheck PurchaseScreensCheck LeaveServiceCheck AttendanceServiceCheck PeopleScreensCheck | TrustFixesUiCheck InventedFiguresCheck PeopleFiguresCheck DemoCompanyCheck EmptyDatabaseSmokeCheck DateRangePickerCheck NumberSequenceCheck PaymentMigrationCheck PaymentMethodsCheck AnalyticsCoreCheck OverviewPageCheck UserManagementViewCheck, + run-timezones.sh + junit.sh.
Mutation template: list of (name, file under src/main/java/com/kaziflow, exact old string, new string); require exactly 1 match; compile the mutated file alone into /tmp/mut/out and put it ahead of the real classes on the classpath; CAUGHT if any line starts with FAIL or rc != 0. For time-zone mutants run in 4 zones with `TZ=<zone> java -Duser.timezone=<zone>`.
Rendering: a small Java main builds the view, puts it in a Scene (+ /styles/main.css), snapshots to /tmp/pt/x.png, run under xvfb, then view the PNG. TabPane/ScrollPane content is NOT traversable headless — don't wrap tested pages in ScrollPane.

## What exists
v11.26–v11.32: PasswordFieldUtils; Positions & Access; Custom modules; HMIS analysis; brand identity as data; product pictures; depth plan.
R1 "Trust" (v11.33–v11.43) DONE: honest eTIMS; no fake chart data; exports rebuilt; invented figures removed; demo data OPT-IN; DateRangePicker; NumberSequence; SchemaMigrations.runAll(); payment methods = master data (fixture tools/checks/fixtures/legacy-v11.42-populated.db — keep, can't be regenerated); sqlite-jdbc 3.46.1.0.
R2 "See your business" IN PROGRESS: v12.1 analytics engine (com.kaziflow.analytics, views/analytics, utils/Csv, Reports host Overview | Exports). Net sales = before-VAT sales − loyalty discounts − refunds in period; gross profit = net sales − COGS; null when no sold items. v12.2 time zones (DbTime, DateRange.whereClauseUtc; guide §4.12; Linux-verified only).

## "ERP features" work (owner assigned; order is mine) — stays in the v12.xx series until the owner says otherwise
Version numbers are assigned in build order (next free v12.N; zip number = changelog number). Do NOT bump to v13.
Research (generic ERP checklists + Kenya sources; vendor blogs, so a baseline not an authority) found gaps beyond R1–R6: approvals/workflow engine, document attachments, CRM, light manufacturing/BOM, HR beyond payroll, CSV import wizard (no products/customers import exists; `CustomCsv` is only for custom modules), fixed assets + budgets (after the R3 ledger), multi-branch/sync (undecided).
Order chosen: attachments (DONE as v12.3) -> approvals engine (DONE as v12.4: purchase receive + stock count gated; more actions can be added as Subjects) -> import wizard (products, customers, opening stock/balances; preview, validation, nothing saved until confirmed) -> fixed assets/budgets after R3. Sales analytics and Inventory analytics (below; the depth plan had them as v12.3/v12.4) are still queued; do them when the owner says or after the approvals engine.
Approvals facts: services/Approvals (rules, requests, gate), views/ApprovalsPanel/Banner/Prompt, utils/Amounts (typed money), guide §4.14. SQLite rule: a transaction that reads then writes must start with BEGIN IMMEDIATE (audit writer races); tools/checks/TxnRaceProbe measures it (SaleDAO 0/300); 28 other transaction sites unmeasured (a possible next unit: a transaction-safety sweep). Owner should check Stock Take history for old counts stuck in 'draft'.
Attachments facts: services/Attachments (all rules), views/AttachmentsPanel (track/badge/dialog), Attachments.Target registry, guide §4.13 and §11 "Attachments", AuditLog.flush() for tests. Early commit messages say "v13.1" (unpushed-history was left alone); the changelog is v12.3.

## Owner instruction (v12.4): NOTHING is deleted — "unfinished work" is finished
AddPurchaseDialog / NewPurchaseView / PurchaseOrderView (purchasing drafts) -> DONE in v12.5 (guide §4.15); LeaveRequestView (leave types, entitlements, balances, approvals) -> DONE in v12.6 (guide §4.16, together with the real AttendanceView). Then the import wizard, a transaction-safety sweep, Sales analytics. Read the changelogs (v11.17, v11.20, v11.39) for why they exist.

## Read docs/design/requirements-assessment-and-todo.md
The owner asked "have we met all functional and non-functional requirements?" — the honest answer, with a prioritised TODO (P0 security: the LAN server runs any SQL with no login or encryption; hardcoded licence secret; default login in the AI prompt; P0 tax and data integrity; P1 verification and features), is in that file. Work from it.

## NEXT
Sales analytics (depth plan §5; was labelled v12.3): TabbedAnalyticsPage base (shared period/compare, button tab bar, per-tab definitions + export); tabs Summary (sales over time + weekday×hour heat map using localtime), Products, Categories, Customers (no credit tender at the till), Staff/cashier (voids not recorded), Payments (check sales.mpesa_ref exists first), Discounts & refunds. NO Shifts/Z-report tab, no placeholders. Add a "Sales" tab to the Reports host. Every number = definition + engine function + drill + hand-computed check + mutation test + render + zone run.
Inventory analytics (was labelled v12.4): Summary, Valuation (stock pie moves here), Movement, Ageing/dead stock, ABC, Reorder, Expiry, Shrinkage.
Then R3 finance, R4 compliance (eTIMS needs KRA onboarding), R5 people/payroll, R6 verticals/starter packs.

## Verified open issues (details in guide §11)
25 failing JUnit + non-compiling PayrollDAOTest; Finance Chart of Accounts is derived (no ledger); AI prompt contains default admin login and goes to a third party; M-Pesa callback hardcoded; LicenseService.SIGNING_SECRET hardcoded; three inconsistent version numbers; EULA names an individual as licensor; brand.properties support email/website stale; per-button permissions not swept; AI panel not permission-gated; VAT computed BEFORE loyalty discount; returns don't touch sale/VAT/eTIMS and are recorded as cash; receivables = only the Deni book; no table records a branch; two definitions of "stock value"; hardcoded seeded categories/POS chips; vertical modules use COUNT(*)+1 numbering in 8 DAOs, seeded content incl. fuel PRICES; LeaveRequestView dead code; attendance "late" 8:30 typed in code; suspected-not-verified: batch dispense on a separate connection inside the sale transaction deadlocks.

## Pending on the owner's side (ask, don't assume)
Confirm v12.1/v12.2 pushed. Windows checks: (1) a sale completes, (2) receipt time equals clock, (3) "today's sales" around midnight, (4) Reports → Overview, (5) Settings → Payment Methods and Demo Company, (6) M-Pesa flow.
Decisions owed: support email + website; EULA licensor entity; product version number; final product name; which verticals first; statutory books?; who handles KRA eTIMS; starter packs locked vs editable; stock value definition (Overview assumes COST); branch architecture; (LeaveRequestView: owner said do NOT delete, finish it); clean old demo rows from his DB.
