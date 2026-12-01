# Reference-app parity programme

## Goal, authority and current checkpoint

Reproduce the reference application's useful user workflows in Hisab, with the
same observable inputs, actions and results where those have been confirmed.
Keep Hisab's Kotlin/XML/Material 3 stack and ledger-first accounting engine.

The user approved **all discovered modules, implemented in stages**, including
later-phase candidates. Financial posting, tax/numbering, schema/API changes and
external deployments still require individually reviewed slices under AGENTS.md.
The first implementation is the previously proposed Phase 6 Parties list slice
(specification 9.1–9.3 and 10). No tax interpretation is inferred from this APK.

Reference identity, REA/JADX versions, evidence IDs and known decompiler failures
are in [reference-apk-analysis.md](reference-apk-analysis.md).
The complete exported manifest-component and layout/menu inventory (all packaged
qualifiers) is
[reference-apk-inventory.csv](reference-apk-inventory.csv). It includes library
components/resources so discovery does not silently discard candidates.
It has **1,425 rows**: 345 manifest components, 1,032 layouts and 48 menus.

**Current state:** discovery plus the first implementation slice. This is not a
claim of full feature parity. A manifest activity/resource name is evidence of
packaged structure, not a working feature, its exact UI, or reachable navigation.
Compose screens, dynamic navigation and remote configuration can add workflows
that this inventory does not describe. Hisab capabilities outside the inspected
screens are marked unaudited rather than assumed absent.

## Repeatable implementation process

For each module/subfeature, record its ID and advance through these gates:

1. **Catalogue:** pin the reference APK digest and exact REA evidence location.
2. **Confirm the flow:** record starting state/role, navigation, fields/defaults,
   actions, validation, success result and empty/offline/error states. Use focused
   REA Android inspections; when static analysis is insufficient, use a reference
   device/emulator walkthrough and screenshots. Unknowns stay explicit.
3. **Map Hisab:** trace current screens, API calls, permissions, local cache and
   ledger effects. Reuse existing capabilities before adding contracts.
4. **Approve a bounded slice:** name files, acceptance criteria, phase/spec,
   Dr/Cr effects and any migration/API/compliance decision. Split large modules.
5. **Prove the gap:** add a meaningful failing behavior test. Do not test only
   that a label, route or class exists.
6. **Implement:** expose the complete usable flow, with failure handling and
   identity-scoped asynchronous results. Money changes remain server-authoritative.
7. **Verify:** targeted tests, build/lint and applicable domain tests; exercise
   the actual screen. Record the exact command, result and missing evidence.
8. **Accept and checkpoint:** compare reference and Hisab using the same scenario,
   verify persistence/readback, update this log and PROGRESS.md. Only then mark
   runtime parity accepted. Commit/push/deployment follow repository authority.

Allowed statuses: `catalogued`, `flow-confirmed`, `contract-mapped`,
`tests-failing`, `implemented`, `unit-verified`, `build-verified`,
`device-accepted`, `blocked`. An existing feature is not automatically accepted.
No percentage of completeness is assigned until the workflow list is confirmed.

## Module discovery register

The evidence column is an exact activity suffix under `in.android.vyapar.` or
an exact archive path. Each row requires smaller workflow/acceptance cards;
several activities may belong to one workflow, and one activity may host many.
Unless noted, status is **catalogued; exact behavior and Hisab parity unaudited**.

| ID | Feature group | Reference anchor | Implementation order / dependency |
|---|---|---|---|
| F01 | Company creation, profile, multiple companies | `NewCompany`, `companies.ManageCompaniesActivity`, `businessprofile.BusinessProfileActivity` | Identity and tenant-isolation acceptance first |
| F02 | Account/onboarding, OTP and login | `newftu.SignUpActivity`, `newftu.OtpVerificationActivity`, `userRolePermission.login.LoginDialog` | Map Hisab authentication; provider credentials needed for OTP |
| F03 | Home, dashboard, search and navigation | `home.HomeActivity`, `BusinessDashboardActivity`, `Searchresults` | Validate company scope and dashboard data source |
| F04 | Party list/search/customer-supplier filters | `res/layout/fragment_party_listing_new_design.xml`, `res/layout/layout_search_party_lisitng.xml` | **First slice: build-verified; 139 Android tests pass, device acceptance pending** |
| F05 | Party master/edit/grouping | `ui.party.party.ui.party.PartyActivity`, `AddPartiesToGroupsActivity`, `PartyGroupDetailActivity` | Audit existing master/group APIs |
| F06 | Party details, ledger, statements and outstanding | `newDesign.partyDetails.PartyDetailsActivity`, `reports.partyStatement.presentation.PartyStatementReportActivity`, `ReceivablePayableDashboardActivity` | **Party profile/statement slice implemented; build-verified; date-range and device acceptance remain** |
| F07 | Reminders, message templates and WhatsApp sharing | `PaymentReminderActivity`, `activities.MultiplePartyReminderActivity`, `MessageToSendToParty` | Separate user-initiated sharing from scheduled delivery |
| F08 | Items, pricing, stock detail and adjustments | `item.activities.TrendingItemDetailActivity`, `item.activities.TrendingItemAdjustmentActivity`, `activity_item_category_stock_summary_report.xml`, `activity_item_stock_tracking_report.xml` | **Item/stock summary, low-stock, dated stock detail, category stock and transfer reports, in-app touch actions, Android launcher shortcuts for item creation/catalogue/actions/reports/stock addition, category create/edit/cache, and three-decimal Android catalogue stock cache implemented; Android build/device verification pending; broader adjustment parity remains unaudited** |
| F09 | Categories, units/conversions and custom fields | `item.activities.TrendingItemUnitConversion`, `item.activities.TrendingItemCategoryDetail`, `itemCustomFields.ItemCustomFieldSettingsActivity` | Item categories now flow through existing API and Room cache; unit conversion and custom fields remain unaudited and need verified data/ledger rules before schema work |
| F10 | Barcode lookup and continuous/device scanning | `barcode.SingleBarcodeScanningActivity`, `barcode.ContinuousBarcodeScanningActivity`, `barcode.ContinuousScanningWithDeviceActivity` | Camera/device behavior and item lookup |
| F11 | Item/party Excel and CSV import/export, item library | `importItems.ImportItemsActivity`, `ItemImportConfirmationActivity`, `importparty.ImportPartyActivity`, `ExportItemsActivity` | Hisab item CSV export now uses the seven-column import layout and the authoritative stock report; exact Vyapar export preview/partial-error semantics still need runtime confirmation |
| F12 | Sale/purchase transaction entry, lines and payments | `NewTransactionActivity`, `lineItem.activity.LineItemActivity`, `res/layout/new_transaction_amount_layout.xml` | Separate sales and purchase acceptance; posting review |
| F13 | Estimates, quotations, orders and conversions | `EstimateDetailsActivity`, `orderdetail.OrderDetailActivity`, `catalogue.orderList.OrderListActivity` | Confirm document types and transitions |
| F14 | Delivery challans, delivery and conversion | `DeliveryChallan.DeliveryChallanActivity`, `DeliveryChallan.DeliveryChallanConversionActivity`, `DeliveryDetailsActivity` | Confirm stock movement timing and invoicing linkage |
| F15 | Returns, credit/debit correction and transaction history | `ViewOrEditTransactionDetailActivity`, `activities.TxnListActivity`, `res/layout/nav_drawer_purchase_transactions.xml` | Exact return flows still need reference walkthrough; immutable corrections |
| F16 | Discounts, additional charges, payment terms and prefixes | `transaction.ui.AdditionalChargeForTxnActivity`, `PaymentTermActivity`, `activities.ChangePrefixActivity` | Money/numbering changes require reviewed contracts |
| F17 | Expenses and other income | `expense.ExpenseActivity`, `ExpenseOrOtherIncomeCategoryListActivity`, `OtherIncomeReport` | Separate posting and category slices |
| F18 | Cash, bank accounts, statements and transfers | `cashInHand.CashInHandDetailActivity`, `payment.bank.list.BankListActivity`, `BankStatement`, `p2ptransfer.P2pTransferActivity` | Ledger reconciliation and permissions |
| F19 | Cheques and clearance | `chequedetail.activity.ChequeListActivity`, `chequedetail.activity.CloseChequeActivity` | Confirm pending/cleared/bounced behavior |
| F20 | Loans, EMI, interest/expenses and loan statement | `loanaccounts.activities.LoanAccountsActivity`, `loanaccounts.activities.PayEmiActivity` | Product/spec extension and accounting decisions |
| F21 | Fixed assets and asset details | `fixedAsset.view.FixedAssetsListActivity`, `fixedAsset.view.AddOrEditFixedAssetActivity` | Product/spec extension; confirm depreciation scope |
| F22 | Manufacturing, raw materials and assembly | `manufacturing.ui.activities.ManufacturingActivity`, `manufacturing.ui.activities.DefaultAssemblyActivity` | BOM/valuation/posting design required |
| F23 | Stores/godowns, stock transfer and reports | `store.presentation.ui.ManageStoreActivity`, `store.presentation.ui.StockTransferActivity` | Server stock and transfer-state acceptance |
| F24 | GST/tax setup, HSN/SAC and bulk tax updates | `settings.activities.TaxesAndGstSettingsActivity`, `HSNLookUpActivity`, `bulkUpdateItems.BulkUpdateTaxSlabActivity` | Effective-dated configuration; no copied tax constants |
| F25 | E-invoice and e-way bill | `einvoice.EInvoiceActivity`, `ewaybill.EWayBillActivity` | Authorized provider/sandbox, thresholds and cancellation flow |
| F26 | TDS/TCS settings and reporting | `tds.ManageTdsActivity`, `tcs.ManageTcsActivity`, `reports.tds.ui.TdsReportActivity` | Reviewed effective-date/accounting behavior |
| F27 | Financial, cash-flow and aging reports | `reports.profitAndLoss.presentation.ProfitAndLossReportActivity`, `reports.balanceSheet.presentation.BalanceSheetActivity`, `reports.cashflow.ui.CashFlowReportActivity` | Dedicated pages over supported server reports |
| F28 | Sales/purchase, party/item profit and stock reports | `reports.salePurchaseByParty.presentation.PartyWiseSalePurchaseReportActivity`, `reports.stockDetails.presentation.StockDetailReportActivity`, `reports.billWiseProfitAndLoss.presentation.BillWiseProfitLossReportActivity`, `activity_item_category_sale_purchase_report.xml` | **Item, current-category, and item-by-party sales/purchases and returns are available from frozen source-document values. A new nullable company-scoped party link on sales/purchases powers `/reports/item-party-activity`; historical credit invoices backfill from `party_invoices`, while unlinked historical purchases remain “Unattributed.” Android Books and item details expose this report. Salesperson-wise and remaining filters are unaudited.** |
| F29 | GSTR, HSN/tax and jurisdiction-specific returns | `reports.gstr.presentation.GSTR1ReportActivity`, `reports.gstr.presentation.GSTR3BReportActivity`, `reports.vat.presentation.Vat201ReturnActivity` | Jurisdiction/applicability decision; no assumed GST/VAT equivalence |
| F30 | Custom reports, scheduling, graphs and exports | `CustomizedReport`, `reports.scheduleReports.ReportScheduleActivity`, `GraphActivity` | Confirm report fields, scheduling ownership and delivery |
| F31 | Invoice PDF, themes, headers and print layout | `activities.TxnPdfActivity`, `themechooseractivity.TransactionThemeChooserActivity`, `CustomHeaderSettingActivity` | Preview/export correctness and stable document numbers |
| F32 | Thermal/Wi-Fi printers and receipt settings | `thermalprint.ui.ThermalPrinterActivity`, `thermalprint.ui.addwifiprinter.AddWifiThermalPrinterActivity` | Physical printer/device testing |
| F33 | Backup/restore, import other bookkeeping apps and device support | `DriveAutoBackupSettingActivity`, `activities.OpenBackupActivity`, `importMBB.ImportMyBillBookActivity`, `devicemigration.DeviceSupportDropAccessBlockedActivity` | Backup format, restore isolation and migration validation |
| F34 | Sync/share, user profiles, roles and audit logs | `syncAndShare.activities.SyncAndShareActivity`, `syncAndShare.activities.RolePermissionEditorActivity`, `userRolePermission.logs.SecurityLogNewActivity` | Server RBAC, replay/idempotency and tenant isolation |
| F35 | Financial-year closing, recycle bin and deletion confirmation | `closebook.CloseBookActivity`, `recycleBin.presentation.RecycleBinActivity`, `DeleteAuthenticationActivity` | Preserve posted-entry immutability and fiscal locks |
| F36 | Settings, security lock, custom fields and multi-currency | `settings.activities.SettingsListActivity`, `PasscodeCheck`, `SettingsUDFScreens.UDFFirmTxnSettingsActivity`, `settings.activities.MultiCurrencySettingsActivity` | Distinct UI-preference/security/currency slices |
| F37 | Online catalogue/store and storefront orders | `catalogue.CatalogueActivity`, `catalogue.store.reports.presentation.StoreReportActivity` | Hosting/order/stock contracts and ownership |
| F38 | Loyalty, rewards and customer profiling | `loyalty.dashboard.LoyaltyDashboardActivity`, `customerprofiling.ui.activities.CustomerProfilingActivity` | Define points and redemption accounting separately |
| F39 | Field sales, leads, orders and tasks | `dms.LeadsActivity`, `dms.FieldSalesmanOrdersActivity`, `dms.FieldSalesmanTaskActivity` | Later-phase expansion approved; opt-in location and roles |
| F40 | Voice/AI assistant | `vaani.VaaniConversationActivity` | Later-phase expansion approved; confirm behavior, propose-and-confirm money actions |
| F41 | Payment gateway, KYC and payment links | `paymentgateway.kyc.activity.KycVerificationActivity`, `paymentgateway.kyc.activity.OnlinePaymentWebviewActivity`, `PaymentWebsiteActivity` | Authorized Hisab provider account and webhook reconciliation |
| F42 | Third-party marketplace/network integrations | `indiamart.ui.activities.IndiaMartActivity`, `partnerstore.activity.PartnerStoreActivity`, `vyaparNetwork.activity.VyaparNetworkActivity` | Define Hisab-owned equivalent and available integration APIs |
| F43 | Plans, licensing, referrals and commercial promotions | `planandpricing.pricing.PlanAndPricingActivity`, `referral.ReferralRewardsActivity`, `astroVyapar.AstroVyaparActivity` | Product decision: Hisab commercial rules/accounts, not assumed vendor services |
| F44 | Notifications, inbox, tutorials, greetings and feedback | `activities.AppInboxActivity`, `LearnVyapar`, `greetings.uilayer.views.WhatsappCardsActivity`, `nps.NPSFeedbackActivity` | Define Hisab content, notification lifecycle and explicit sharing |

## First slice acceptance card — F04

**User flow:** signed-in owner/admin → More → Parties → enter name/code/phone →
choose All/Customers/Suppliers → select the intended row → existing server ledger.

- Search is trimmed and case-insensitive; it supports native-script names.
- Search and party type combine with AND; duplicate names retain their own IDs.
- Clearing search/selecting All restores the authorized response's original order.
- Display matching and total counts; distinguish no parties, no matches and a
  failed server request. Refresh reloads data without discarding current filters.
- Same-login recreation restores filters. A different login discards them and
  stale async responses/row selections cannot reuse the old party list.
- Existing new-party, group, edit, receipt/payment and ledger flows remain linked.
- No new query, permission, money calculation or posting behavior.

**Implementation files:** `PartiesFragment.kt`, `PartyPolicy.kt`,
`view_party_filters.xml`, `strings_party.xml`, `PartyPolicyTest.kt` under Android.

**Verification log:**
- Tests added first: Kotlin compile failed on the missing `matchesListFilter`,
  establishing the feature gap.
- `python3 /tmp/opencode/run-party-policy-tests.py`: **9/9 passed** after the
  implementation (three new behavioral tests plus six existing party-policy tests).
  Uses cached Kotlin 2.0.20/JVM 17 and the already-declared JUnit 4.13.2 dependency.
- Windows Gradle 8.9/JDK 17/SDK ran
  `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` successfully in
  10m 45s. JUnit XML reports **139 tests across 21 suites**, zero failures,
  errors or skips. Lint completed with no errors (95 warnings across the app).
  The initial stdout-console failure was resolved by launching Gradle with
  stdout/stderr redirected to normal files.
- One new result-count pluralization warning was corrected with Android's native
  quantity resources. The final full check passed in **6m 28s**: **139/139 tests**,
  debug APK assembled, lint **zero errors / 94 warnings** across the app. The
  new count warning is absent from the final lint XML.
- Final build logs: `C:\Users\swastika\tools\parity-gradle-final.stdout.log` and
  `C:\Users\swastika\tools\parity-gradle-final.stderr.log`. JUnit and lint reports
  are under `C:\Users\swastika\tools\pos-build\app\`.
- `cd worker && npm run test:unit`: **594/594**, matching the baseline.
- XML parsing and base string resolution passed. All 124 module anchors and all
  1,425 inventory rows matched the retained REA manifest and APK archive.
- REA `list-adb-devices --format json`, with `REA_ADB_PATH` selecting the existing
  Windows SDK adb, completed and returned **zero connected devices**. Its local
  evidence is `/tmp/opencode/parity-adb-devices.json`.
- Device acceptance and exact reference-screen behavior remain unverified.

## Next execution order and current blockers

1. Perform F04 device acceptance; Android unit/build/lint verification is complete.
2. Compare the new F06 profile/statement screen with the extracted Party Details
   resources; keep edit/payment actions in the existing quick-ledger flow until
   the reference action contract is confirmed.
3. Finish catalogue session-isolation acceptance before F08 item editing; the
   prior resume card records a legacy-token catalogue-read concern.
4. Proceed through sales/purchases/returns, reports, imports and printing as
   separately tested modules; maintain Dr/Cr and rate/date invariants.
5. Add operational and later-phase groups after their workflow/contracts are
   confirmed. Server-backed services need Hisab accounts/configuration; an APK
   does not supply the reference vendor's hosted functionality.

**Blocking evidence gap for exact parity:** no reference device walkthrough or
runtime screenshots are available here; Home/Reports handler decompilation failed
as recorded in the analysis report. Those gaps do not establish their exact
validation, ordering or offline behavior. Obtain a disposable reference device or
screen recordings for each workflow before declaring it matched.

**Open compliance questions:** none introduced by F04. Loan, fixed-asset,
manufacturing, tax-return and currency behavior require separate specification/CA
review when their actual acceptance cards are written.

## Commands and acceptance record

Run REA through the installed version-pinned local launcher, preserving complete
JSON evidence outside the repository:

```bash
APK="$PWD/apk/Vyapar v31.0.1 (Premium).apk"
~/.local/share/rea-mcp/rea inspect-artifact "$APK" --format json
~/.local/share/rea-mcp/rea inspect-android-package "$APK" --format json
~/.local/share/rea-mcp/rea inspect-android-class "$APK" \
  in.android.vyapar.newDesign.partyDetails.PartyDetailsActivity --format json
```

Use the advertised MCP/CLI schema before selecting a method or overload; the
existing large-handler failures are retained and should not be retried unchanged.
For source-side checks, use the existing project commands:

```bash
cd worker
npm run test:unit
```

Android's required tasks are
`:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`, through the configured
Gradle/JDK/SDK or the existing cloud verification workflow. A debug verification
APK is not the permanently signed release required for production acceptance.

The working local Windows invocation (run from PowerShell) uses file redirection
to avoid WSL console-handle incompatibility:

```powershell
$env:JAVA_HOME = 'C:\Users\swastika\tools\jdk-17.0.20.1+1'
$env:ANDROID_HOME = 'C:\Users\swastika\tools\android-sdk'
$arguments = '/d /c C:\Users\swastika\tools\gradle-8.9\bin\gradle.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug -PbuildOut=C:/Users/swastika/tools/pos-build --no-daemon --max-workers=1 --console=plain -Dorg.gradle.jvmargs=-Xmx1024m'
$process = Start-Process -FilePath $env:ComSpec -ArgumentList $arguments `
  -WorkingDirectory 'C:\Users\swastika\OneDrive\Desktop\pos-hybrid\android' `
  -RedirectStandardOutput 'C:\Users\swastika\tools\parity-gradle-final.stdout.log' `
  -RedirectStandardError 'C:\Users\swastika\tools\parity-gradle-final.stderr.log' `
  -NoNewWindow -Wait -PassThru
exit $process.ExitCode
```

This verifies the local `com.hisab.pos.debug` variant with default build inputs;
it does not produce or validate the permanently signed cloud release. Local
artifact/report directory: `C:\Users\swastika\tools\pos-build\app\`.

| F04 scenario | Required result | Actual evidence/status |
|---|---|---|
| Mixed-case/trimmed name or code | Matching rows only | Pure JVM test passed |
| Native-script name | Matching row retained | Pure JVM test passed |
| Phone substring / missing phone | Correct match / no crash or false match | Pure JVM test passed |
| Search plus customer/supplier type | Both conditions required | Pure JVM test passed |
| Duplicate names | Retain distinct matching records and original order | Pure JVM test passed |
| Clear input, select All | Restore all authorized rows | Pure JVM test passed |
| No matches versus empty company | Different empty-state copy | Implemented; device check pending |
| Server unavailable and Refresh | Failure state; retry preserves filters | Implemented; device check pending |
| Same-session rotation | Retain filters, reload current records | Implemented; device check pending |
| Sign-out, new login or delayed old response | No old-session list/selection reuse | Implemented guards; device check pending |
| Tap a filtered row | Open that ID's existing server ledger | Existing callback retained; device check pending |
| Reference versus Hisab walkthrough | Same confirmed workflow outcomes | Blocked: no connected reference/test device |

## F06 implementation slice — Party profile and statement

The extracted reference resource `activity_party_details_new_design.xml` shows a
separate Party Details surface with profile information, outstanding/statement
content and action affordances. Hisab now adds a dedicated read-only
`PartyDetailsFragment` reached from the existing quick ledger dialog.

The screen uses the existing authorized `GET /parties/{id}/ledger` response for
outstanding, aging and statement rows. It does not calculate balances or post
entries locally. The existing quick ledger retains receipt/payment/edit actions,
avoiding a second implementation of financial writes until the reference action
contract is confirmed.

Changed files: `PartyDetailsFragment.kt`, `PartyDetailsPolicy.kt`,
`PartyDetailsPolicyTest.kt`, `ShellActivity.kt`, `PartiesFragment.kt`,
`dialog_party_ledger.xml`, and `strings_party.xml`.

Verification: focused presentation tests **2/2 passed**; full Android Gradle
verification passed with **141 tests across 22 suites**, zero failures/errors/
skips, debug APK assembled, and lint with zero errors / 94 app-wide warnings.
The final rerun after stale-session protection completed in **4m 30s**.
Device acceptance remains pending.

## REA extraction checkpoint — 2026-10-29

Focused class inventories completed successfully with pinned JADX 0.7.1:

| Reference class | Methods | Evidence ID |
|---|---:|---|
| `in.android.vyapar.newDesign.partyDetails.PartyDetailsActivity` | 21 | `ev_10338993b6cb224f8d9b14d637d9ee4ff17f8f40f9fc014e1946b35d0adf6d40` |
| `in.android.vyapar.item.activities.TrendingItemDetailActivity` | 18 | `ev_e80aca43b35ea81feed580ffb75a20f4567f3e9d609e2f22541dd98ea6c2a736` |

The complete JSON evidence is retained outside the repository at
`/tmp/opencode/reference-resume-20261029/`. Method-body probes for the same
obfuscated classes still fail in JADX; the class inventories and extracted
resource trees are therefore the reliable evidence for this slice.

## F08 implementation slice — Cached item details

REA class inventories and the extracted `add_edit_item_pricing_details.xml`
resource identify a separate item detail surface. Hisab now opens a dedicated
read-only `ItemDetailsFragment` from the existing Stock item dialog. It shows
the cached item summary, price, price basis, GST rate, stock/unit status and
available identifiers (ID, code, barcode and HSN/SAC).

The screen reads the existing tenant-scoped `ProductEntity` cache. It does not
edit catalogue data or post stock changes. The existing admin-only stock
adjustment action remains separate and continues through the server ledger path.

Focused REA evidence:

| Reference class | Methods | Evidence ID |
|---|---:|---|
| `in.android.vyapar.item.activities.TrendingItemDetailActivity` | 18 | `ev_b4687a30ec8bffad89a4700b188314524a278333586bccb71f2ed99929c30e2b` |
| `in.android.vyapar.item.activities.TrendingItemAdjustmentActivity` | 19 | `ev_dfa5c92ef1c098a2d751d1a33e5239d793765cff1edc2de0f188d6032fe96073` |

## F08 / F28 implementation slice — Stock reports and direct stock actions — 2026-12-01

The supplied reference is `apk/Vyapar v31.0.1 (Premium).apk`, SHA-256
`0689182b2d5a0e5a5db8bb67a4c103da69037fefe96020c5b5cdf5630b4b9de7`. REA
completed a full APK ZIP inventory (9,847 entry occurrences; evidence
`ev_5434b4ffd83e6c247d90c81490a0638fd64dac1e6047b4cddbc6effea9b8870b`). The
resource inventory includes item summary, category stock summary, item stock
tracking, stock detail, low-stock dialog, item category sale/purchase report,
and stock transfer report layouts. This is static resource evidence only; it
does not establish navigation, field rules, calculations, or runtime behavior.

This bounded Hisab slice adds item code/category/sale and purchase prices,
active/minimum-stock state and FIFO movements to the existing stock report. It
adds active-item low-stock filtering and a server-grouped stock-by-category
summary, plus Android stock summary, category, low-stock and stock-detail views.
Stock detail expands the existing dated movement stream. One touch menu now
exposes create, adjust, import, reconcile, bulk-add, scan and report navigation;
the search camera icon now launches barcode scanning.

No schema, posting or tax logic changed. Worker stock report tests passed
15/15, API recovery tests 16/16, and report recovery tests 17/17. The full
Worker unit suite passed 676/677; the only failure remains the pre-existing
`field-encryption.test.js` assertion at line 411. Android build and unit tests
were not run because this checkout has no Java, Gradle, or Gradle wrapper. REA
class/resource decoding is also unavailable in the current host (`REA_JADX_MCP_JAR`
unset, no `apktool` launcher, and no connected ADB device). Therefore this is
**implemented / Worker-unit-verified**, not build-verified or device-accepted.

Next F08/F28 work needs decoded flows or a reference-device walkthrough before
copying item editing/adjustment/report filters and category sale/purchase
semantics. Do not infer these from resource names alone.

## F11 continuation — Seven-column item export shortcut — 2026-12-01

REA re-inventoried the supplied APK with the same digest; its full 9,847-entry
ZIP inventory confirms the export activity/layout resources exist, but static
inventory does not reveal the screen's exact columns or actions. Hisab now adds
“Export stock items (CSV)” to the Stock touch quick-action menu. The export
reads the existing permission-protected `/reports/stock` response and writes
the approved seven columns: Hisab ID, item name, sale price, purchase price,
closing quantity, FIFO closing value and category. It includes goods regardless
of active state, matching the stock report's valuation scope. Money stays in
integer paise until decimal CSV formatting; quantity retains up to three places.

`StockItemExportPolicyTest` covers column order, paise-to-rupee values, quantity
precision, absent purchase price and quoted punctuation. Worker stock report
tests passed 15/15. Android tests/build are still pending because Java and
Gradle are not installed in this checkout; do not treat this as device-accepted.

## F28 continuation — Category sales and purchases report — 2026-12-01

Added a Category sales & purchases report to the Books stock section. It reuses
the existing read-only item activity response and groups its saved item totals
for sales, returns, net sales, FIFO COGS/gross profit, purchases and purchase
returns by category. This is a presentation-only rollup; the endpoint and
ledger calculations do not change. The product table does not preserve category
history on each sale line, so the report groups historical transactions by the
item's **current** category and displays that limitation in the report.

`BookReportPresentationTest` now covers mixed item aggregation, uncategorized
items, fractional quantities, paise totals, case-distinct categories and the category-history notice. The
test is added but cannot be executed on this host because Java/Gradle are absent.

## F28 continuation — Item sales and purchases report — 2026-12-01

Added `GET /reports/item-activity` and a native Books report over frozen sale,
credit-note, purchase and debit-note line values. It reports sale/purchase
quantities and taxable values before and after returns, FIFO COGS and COGS
reversals, and gross profit. It does not recompute current prices or GST. The
report is protected by `reports.view`, uses the server-selected company and the
same India-business-date half-open interval as the other registers. Android
exposes date presets/custom range and CSV/PDF sharing through the shared report
renderer.

Regression coverage confirms item returns net against their source document
values, purchase returns reduce the net purchase total, saved COGS reversals
affect gross profit, and another company's activity remains invisible. No
schema, posting or tax logic changed. `node --test test/report-recovery.test.js`
passed 18/18 and `node --test test/api-recovery.test.js` passed 16/16. Full
`npm run test:unit` produced 677 pass, 1 fail; the existing unrelated failure is
`field-encryption.test.js:411` (bank-account number omitted from response).
Android build and JVM tests remain unverified because this checkout has no Java
runtime or `android/gradlew`.

The item details page now has direct “Sales and purchase history” and “Stock
movement history” shortcuts. They reuse `GET /reports/item-activity` and
`GET /reports/stock`, filter by immutable Hisab product ID, replace global
report totals with the selected item's totals, and share the item-only report
as CSV or PDF. `ItemActivityReportPolicyTest` and `ItemStockReportPolicyTest`
cover selected ID, isolated totals and unknown items; Android test execution
remains unavailable here.

## F08 continuation — Android launcher touch shortcuts — 2026-12-01

Added five launcher long-press shortcuts: create item, stock actions, stock
reports, item catalogue, and bulk stock addition. They are registered at runtime
using the installed application ID, so release and `.debug` package variants
route to the same shell correctly. Write shortcuts invoke the existing Stock
screen controls and their permission checks. The full Stock action menu still
contains adjustment, item import, reconciliation, scan, reports and export.

The current Windows host has no Java/Gradle toolchain, so these Android changes
have not been compiled or device-verified. REA's full archive inventory is
complete, but resource decoding failed because no `apktool` launcher is on the
REA host PATH; exact Vyapar screen behavior remains unaudited.

## F08 continuation — Stock adjustment history in item detail — 2026-12-01

The stock register response carries a live `qty`/`value_paise` snapshot for the
current date alongside reconstructed `closing_qty` movements. The item-detail
report now uses that current snapshot for the closing quantity, and reads the
existing tenant-scoped `GET /stock-adjustments?product_id=...` records to add
dated stock-out adjustments and their recorded FIFO cost to that item's movement
timeline. The selected-item ID and report date range are checked before display.
No ledger, valuation, schema, or Worker behavior changed. Android build and
device verification remain pending because Java/Gradle are unavailable here;
this continuation has no dedicated regression test yet.
