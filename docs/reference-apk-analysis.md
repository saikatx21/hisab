# Reference APK analysis — Vyapar to Hisab

## Scope and status

User-requested static reconnaissance of `apk/Vyapar v31.0.1 (Premium).apk`.
This is the first discovery step toward independently implementing selected
workflows in Hisab's native Kotlin/Material 3 client. Current product scope:
Phase 6; functional specification sections 3.1, 7, 9.1–9.3 and 10.

REA 6.8.0 performed archive inventory, signing-metadata inspection and Android
package inspection. The user approved installing the local Android analysis
provider: JADX headless MCP 0.7.1, using the existing Java 17 runtime.
OmniRush's built-in MCP integration remains unavailable for REA; CLI calls and
a direct local REA stdio MCP client provide the analysis transport.

## Exact artifact and provenance

| Property | Observed value |
|---|---|
| APK size | 79,818,219 bytes |
| SHA-256 | `0689182b2d5a0e5a5db8bb67a4c103da69037fefe96020c5b5cdf5630b4b9de7` |
| Package | `in.android.vyapar` |
| Manifest version | `31.0.1` / code `728` |
| Minimum / target SDK | 23 / 36 |
| Classes reported by JADX | 37,807 |
| Declared components | 345 |
| ZIP entries | 9,846 |
| Default layout / menu entries | 988 / 48, including library resources |
| Declared signing schemes | v1, v2, v3 |

The signing reader found a certificate whose common name is `youarefinished`.
Official publisher authenticity has not been established. REA's signing reader
does not cryptographically verify signatures. The uploaded APK is a reference
for these exact bytes, not a verified representation of an official release.

JADX release JAR SHA-256, matched against the published GitHub release digest:
`6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75`.

## Preliminary feature map

APK paths below are packaged-resource evidence. Names and manifest declarations
identify candidates; they do not establish that a screen is reachable or that
its behavior succeeds at runtime. Hisab findings are from source inspection.

| Workflow candidate | Reference evidence inside APK | Current Hisab Android surface | Proposed bounded work |
|---|---|---|---|
| Business home and shortcuts | `res/layout/fragment_new_home.xml`, `res/layout/home_quick_link_layout.xml`; activity `in.android.vyapar.home.HomeActivity` | `HomeFragment.kt`: company identity, device-cache/queue counts and four shortcuts | Easier workspace discovery; financial dashboard values require an authorized server source |
| Party browsing and search | `res/layout/fragment_party_listing_new_design.xml`, `res/layout/layout_search_party_lisitng.xml` | `PartiesFragment.kt`: owner/admin list, creation and groups, reached through More | Search and customer/supplier filters over the existing authorized response |
| Party detail and statement | `res/layout/activity_party_details_new_design.xml`, `res/layout/activity_party_statement_new.xml`; activity `in.android.vyapar.newDesign.partyDetails.PartyDetailsActivity` | Party selection opens a ledger dialog | Dedicated detail/statement presentation after checking existing API fields |
| Item detail and pricing | `res/layout/add_edit_item_pricing_details.xml`; activity `in.android.vyapar.item.activities.TrendingItemDetailActivity` | `StockFragment.kt`: catalogue search/filter, detail dialog, item creation and stock adjustment | Full item-detail page; editing is a separate write contract to review |
| Import preview | `res/layout/activity_import_items_confirmation.xml`, `res/layout/activity_import_party_confirmation.xml` | Stock offers item CSV and separate opening-stock CSV actions | Validation preview with explicit confirmation; preserve server validation and costed stock posting |
| Invoice workflow | `res/layout/new_txn_party_details.xml`, `res/layout/new_txn_invoice_details.xml`, `res/layout/new_transaction_amount_layout.xml`, `res/layout/activity_invoice_preview.xml` | Sell lives in `MainActivity.kt`; requires focused source/flow review before a redesign | Independently designed party → items → payment → review flow, retaining idempotency and ledger rules |
| Reports hub | `res/layout/activity_day_book_report.xml`, `res/layout/activity_profit_and_loss_report.xml`; activity `in.android.vyapar.activities.report.ReportActivity` | `BooksFragment.kt`: financial/document/GST groups; reports render in a dialog | Dedicated report pages with date filtering only where the existing endpoint supports it |
| Reminders and sharing | `res/layout/activity_payment_reminder.xml`, `res/layout/layout_share_reminder.xml` | Requires separate client/API capability review | Phase 6 candidate; explicit user action for sharing, no inferred automated messaging service |

## First implementation slice — approved and implemented

**Goal:** make the existing Parties workspace useful for a larger customer/vendor
list through search and type filters, before undertaking a full UI redesign.

**Assumptions:** reuse the existing `/parties` response; preserve its owner/admin
gate and existing create/group/ledger actions. Search is local to the returned
list. No new balances are calculated on the device.

**Files:**
- `android/app/src/main/java/com/example/pos/ui/shell/PartiesFragment.kt`:
  search input, All/Customers/Suppliers selection and distinct empty states.
- Existing `party/PartyPolicy.kt` and `PartyPolicyTest.kt`: independently tested
  combined name/code/phone search and type filtering.
- `android/app/src/main/res/layout/view_party_filters.xml` and
  `android/app/src/main/res/values/strings_party.xml`: controls and empty-state copy.

**Acceptance:** combined search/type filters show the expected existing parties;
clearing filters restores the list; no matches differs from an empty company;
signed-out/non-admin access stays gated; a selected row opens the same party's
ledger. Test first, then implement and run JVM tests plus available Android
checks. Financial-year/tax/posting behavior is outside this UI slice.

**Journal entries affected:** none. No schema, public API, dependency or
production changes were made. The user subsequently approved staged implementation
of all discovered modules. The first slice is implemented: nine pure JVM policy
tests and the full Android check (139 tests, debug build and lint) pass. Device
acceptance is pending. See
[feature-parity-log.md](feature-parity-log.md) for the programme and execution log.

## Direct MCP class inspection results

REA's `inspect_android_class` completed for all four selected classes over a
direct local stdio MCP session:

| Class | Parsed method count | Evidence ID |
|---|---:|---|
| `in.android.vyapar.home.HomeActivity` | 40 | Retained in `/tmp/opencode/vyapar-mcp/class-0.json` |
| `in.android.vyapar.newDesign.partyDetails.PartyDetailsActivity` | 21 | `ev_10338993b6cb224f8d9b14d637d9ee4ff17f8f40f9fc014e1946b35d0adf6d40` (rerun 2026-10-29) |
| `in.android.vyapar.item.activities.TrendingItemDetailActivity` | 18 | `ev_e80aca43b35ea81feed580ffb75a20f4567f3e9d609e2f22541dd98ea6c2a736` (rerun 2026-10-29) |
| `in.android.vyapar.activities.report.ReportActivity` | 5 | `ev_3f408040611dc2095039cd2d7f330f6c4507215f7b5833883532647c8bf75f61` |

Most non-lifecycle methods use short obfuscated names. Home metadata includes a
toolbar, search EditText and DrawerLayout. Party and item detail metadata include
menu creation/selection handlers. These are structural facts, not a recovered
navigation graph or a demonstrated interaction.

Two handler probes did not produce usable method bodies:
- Home `onCreate(Bundle)` with a 1,536 MiB heap: `Java heap space`.
- Reports `onCreate(Bundle)` with a 2,048 MiB heap:
  `JADX could not disassemble onCreate(Landroid/os/Bundle;)V`.

No unchanged retry was made. Class inventories succeeded after excluding the
failed large Home handler. Full screen-handler reconstruction remains unresolved;
the report's proposals are based on packaged resources, parsed metadata and
Hisab source, not copied or successfully decompiled business logic.

## Verification and retained evidence

- REA `inspect-artifact` completed. Evidence ID:
  `ev_b25021faff694f81c7d9e69c58ec195c785e10a2c6188279e3018c7971cedf21`.
- REA `inspect-apk-signature` completed. Evidence ID:
  `ev_20ae8528360f5c4968e3e52d7c21fd938c014f92c57987abfc160cc059fe7c51`.
- REA `inspect-android-package` completed after provider setup. Evidence ID:
  `ev_c2140a5da1f7fa5c3803f096e297c06318a2c2b9af80b4c5e61a90cffc80e56d`.
- `~/.local/share/rea-mcp/rea doctor --provider jadx --format json`: healthy.
- Direct REA stdio MCP initialize and tools/list succeeded, reporting REA 6.8.0.
- All 17 APK resource paths and all four activity declarations cited in the
  feature table were checked against the archive and decoded manifest.
- `cd worker && npm run test:unit`: 594 passed, zero failed/skipped (baseline).
- Whole-tree `git -c core.whitespace=cr-at-eol diff --check` found pre-existing
  trailing whitespace at functional specification line 248. That user-edited
  protected file was preserved.

Raw analysis stays outside committed documentation in `/tmp/opencode/`:
`vyapar-artifact.json`, `vyapar-signature.json`, `vyapar-android-package.json`,
`rea-jadx-doctor.json`, and the `vyapar-mcp/` directory. These are local working
artifacts, not application dependencies. The Reports handler failure is retained
in `/tmp/opencode/vyapar-report-oncreate.json`; the Home failure is retained in
`/tmp/opencode/vyapar-mcp/method-0.json`. The analysis jobs have finished.

No APK installation, runtime screen capture or device acceptance
was performed in the reconnaissance step. No new tax/compliance interpretation
is introduced. Static observations must be followed by user-flow testing when an
implementation is approved.

The changed progress note passed scoped `git diff --check`; the new Markdown
report passed a direct trailing-whitespace/newline check. Subsequent implementation
checks are tracked in `feature-parity-log.md` rather than treated as reference
APK runtime evidence.
