# Hisab Phase 2 frontend — manual device checks

Use the APK from the latest **successful** cloud verification of
`feat/p2-client-foundation`. Record the build URL/commit, device model, Android
version, selected theme and any failed step when reporting results.

## Getting the APK

- **GitHub Actions:** open the successful Android verification run and download
  its `hisab-ui-debug-<run number>` artifact. Extract `app-debug.apk` and install
  it. Push/workflow builds use the stable `hisab-debug-key` after the four
  `HISAB_DEBUG_*` GitHub Actions secrets are configured; this makes successive
  GitHub Actions APKs update-compatible with Codemagic's `android-ui-verify`.
  Pull-request builds intentionally use a temporary signer because secrets are
  unavailable to forked pull requests. This build has no API credentials: a
  fresh installation has an empty catalogue and explicitly says the API is not
  configured unless the GitHub Actions `API_BASE` and `API_TOKEN` secrets have
  also been supplied. `API_TOKEN` must be the low-privilege till token, never
  the admin token.
- **Codemagic:** manually select `feat/p2-client-foundation` and the
  `android-ui-verify` workflow. It uses Mac mini M2 and the existing secure
  `posapi` group plus the stable `hisab-debug-key`, so the catalogue can be
  refreshed with the configured till access. Install the debug APK from that
  successful build's artifacts.
- **Automatic build handoff:** pushes to `feat/p2-client-foundation` already
  trigger `android-ui-verify`, cancel older builds, and publish the APK artifact.
  After the stable key is configured, do not manually start a second build;
  wait for the successful run and download its artifact.
- Signed Hisab updates continue to use the existing `android-fast-verify`
  workflow and permanent Hisab signing identity. Preserve installed-app data,
  especially pending/rejected sales; do not uninstall to work around a signing
  mismatch.

### One-time stable debug key setup

Generate the second keystore privately, then upload it in Codemagic Team
settings → **codemagic.yaml settings** → **Code signing identities** →
**Android keystores**:

```bash
keytool -genkeypair -v -keystore hisab-debug.keystore -storetype PKCS12 \
  -keyalg RSA -keysize 2048 -validity 10000 -alias hisab-debug
```

Use reference name `hisab-debug-key`, keep the keystore and passwords backed up,
and never commit them. The workflow supplies the key through the `CM_DEBUG_*`
variables defined in `codemagic.yaml`.

For GitHub Actions, add the same keystore and values as encrypted repository
secrets under **Settings → Secrets and variables → Actions**:

```text
HISAB_DEBUG_KEYSTORE_B64       base64 contents of hisab-debug.keystore
HISAB_DEBUG_KEYSTORE_PASSWORD  keystore password
HISAB_DEBUG_KEY_ALIAS          hisab-debug
HISAB_DEBUG_KEY_PASSWORD       key password
```

The workflow decodes the keystore only in the runner's temporary directory and
deletes it with the runner after the job. Never add the keystore, passwords or
base64 text to Git, an issue, a log, or chat.

To build a connected GitHub Actions APK, add these encrypted repository secrets
using the same values as Codemagic's `posapi` group:

```text
API_BASE   deployed Worker HTTPS URL
API_TOKEN  low-privilege till token
```

Without them, the APK remains intentionally unconfigured and can only use its
device-local cache.

### Android install error: parsing or existing package

- The release package is `com.hisab.pos`; the debug APK package is
  `com.hisab.pos.debug`. The older `com.example.pos` app is a separate package
  and can remain installed beside either Hisab build.
- The automatic `android-ui-verify` Codemagic debug APK is for UI checks and is
  signed with the stable `hisab-debug-key`, so successive Codemagic debug builds
  can update one another. GitHub Actions and local debug APKs use other debug
  signers and are not update-compatible with that Codemagic package.
- Install the complete `app-debug.apk` downloaded from a successful cloud build,
  not a preview, HTML error page, or partially extracted archive.
- If Android says that a package already exists with a conflicting signature,
  compare the two APKs with `aapt2 dump badging` and
  `apksigner verify --print-certs`. A release APK must be signed with the same
  permanent `hisab-upload-key`; for a disposable debug install, remove only
  the old `com.hisab.pos.debug` app after checking that its local data is not
  needed. The first build signed with `hisab-debug-key` cannot update an older
  debug APK signed by a generated key, so this removal is a one-time migration.
  Do not remove `com.example.pos`, because it is the existing POS installation.

## Acceptance checklist

1. **Launch:** Hisab opens Home. Navi headline/body fonts, navy/teal surfaces,
   labels and icons are readable. No controls overlap the system bars.
2. **Navigation:** Home, Stock, Books and More each show their own page. Sell
   opens the full-screen till; Android Back returns to the previous workspace
   page. From another workspace page, Back returns Home before leaving the app.
3. **Themes:** in More, choose Light, Dark and Use device setting. Each selection
   survives a relaunch. The selected workspace page and navigation highlight
   agree after a theme change and rotation. On a tablet, verify the rail layout.
4. **Cart preservation:** create a draft cart in Sell, switch its theme, and
   rotate the screen. Item prices, quantities, displayed totals and settings
   quoted for that draft must remain the same. This check does not submit a sale.
5. **Device dashboard:** Home shows cached-item, pending-sale and rejected-sale
   counts, labelled as device-local. Counts update when returning from Sell.
   Confirm these are not labelled company-wide sales, payment collection or
   cash-in-hand. Tap the pending and rejected metrics and confirm they open Sell
   for queue/status review without silently retrying or posting a sale.
   In Sell, tap the sales-queue status line and confirm the local queue dialog
   lists pending/rejected client references and explicitly says it does not retry
   or post a sale.
6. **Catalogue:** on a configured Codemagic build, open Sell to refresh, then
   return to Stock. Search by name, code, barcode and HSN/SAC. Verify All, Goods,
   Services and Out of stock filters. A service is not treated as a zero-stock
   good. Open an item to check the exact saved price and metadata.
7. **Empty/offline states:** on a fresh unconfigured build, Home shows actual
   local zero counts and Stock explains how to obtain a catalogue. With a saved
   catalogue, browse Stock offline; the screen must still label quantities as
   cached. An unmatched search explains how to change the search/filter.
8. **Books:** the Current access boundary section identifies Sell, cached
   Stock/catalogue and the device-local queue as till capabilities. Financial,
   invoice/document, purchase-return/debit-note and GSTR entries open
   explanatory access-required dialogs. No balances, login success, report data
   or posting confirmations are fabricated. Accounting access awaits server
   sign-in.
9. **Accessibility:** increase Android font size, test long item names and the
   on-screen keyboard, and use TalkBack if available. Check both themes for
   clipped text and usable touch targets at phone/tablet widths.
10. **Capture protection:** Android screenshots/screen recording remain blocked
    on the workspace and till through `FLAG_SECURE`. Report UI issues in text.
11. **Confirmed split-payment draft preservation (device acceptance pending):**
     - With a cached catalogue offline, record Home's pending/rejected-sale counts.
       Create a draft in Sell, select SPLIT, enter supported allocations totalling
       the displayed cart total and tap Apply. Confirm “Split payment set” and
       enabled Charge. Rotate, then change the till theme to recreate the screen;
       after each, SPLIT remains selected, the cart/total are unchanged and the
       confirmed split remains set with Charge enabled, without re-entering amounts.
     - Reopen the split-payment editor after a confirmed split. Confirm each
       previously entered amount is prefilled. Change one field and verify the
       live status shows the remaining amount or the amount over the sale total.
       Enter malformed text and tap Apply: the dialog must remain open, identify
       the invalid field, and leave the previously confirmed split unchanged.
     - Change a quantity so the cart total no longer matches those allocations.
       Confirm “Set split payment” and disabled Charge, including after rotation
       and theme recreation. After recreation, Charge becomes enabled only after
      applying valid replacement allocations matching the current cart total.
    - Select a supported single-payment mode; verify it remains selected after
      rotation and theme recreation. Do not tap Charge during these draft checks;
      return Home and confirm pending/rejected-sale counts are unchanged.
     - Checking that allocations clear for the next sale requires an already-
       approved disposable posting test environment. Only there, after a test sale
       is queued, create a new draft with the same total and select SPLIT: expect
       “Set split payment” and disabled Charge until new valid allocations are applied.

12. **Rejected-sale recovery:** on a configured disposable till build, create a
    retained rejected sale through an approved test setup, open the local sales
    queue, and confirm the dialog names the rejected client reference and
    explains the retry. Tap **Retry rejected** only after confirming the
    rejection and connection; verify the row returns to Awaiting sync and the
    existing worker is triggered. On an unconfigured build, verify the dialog
    remains review-only and does not offer a retry action or change the row.

13. **Service workspace access boundary:** from More, open **Service workspace**.
    Confirm the top shows the "Secure sign-in required" access state, the
    **On this device** section lists *Cached service items* as an available
    (unlocked) row, and the **Server master data** section shows *Service rate
    cards*, *Projects & engagements* and *Timesheets*. On a configured build each
    master row opens a dialog explaining it needs secure sign-in; on an
    unconfigured build each opens a dialog telling you to configure the
    connection first. Verify the screen never offers a create/edit/post action
    and that system Back returns to More, not Home. No accounting entry is
    created by anything on this screen.

Device checks do not establish banking-standard security. Existing shared till
credentials and the local offline database require separately reviewed security
work. GST-adjusted credit notes and damage/ITC actions remain pending the existing
CA decisions. Checkout posting, refunds and printer flows need a separately
approved test environment and must not be trialled against production as part of
this UI acceptance pass.
