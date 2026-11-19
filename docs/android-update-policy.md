# Hisab private Android update policy

Hisab is currently distributed privately, not through Google Play. Native
behavior therefore continues to ship as a signed APK from the existing release
workflow. The release package remains `com.hisab.pos` and must continue using
the permanent `hisab-upload-key`.

## What can update without an APK

The app may receive a small, deployment-owned update manifest from:

```text
GET /client-update
```

The existing low-privilege till credential is required. The response contains
only:

- schema version
- latest version code and name
- minimum supported version code
- HTTPS download URL
- bounded release notes
- optional bounded plain-text announcement

The app compares the manifest with its compiled `versionCode`. When a newer
version is available, the shell shows a notice and opens the HTTPS download URL
in the device browser after the user chooses **Open download link**.

The app does not download, verify, or install APKs itself. The operator uses
the normal Android package installer, preserving the signed-package update
boundary and allowing a pending offline sale to remain in the app data.

## Deployment configuration

Configure these non-secret Worker deployment variables when a signed APK is
published:

```text
CLIENT_UPDATE_VERSION_CODE
CLIENT_UPDATE_VERSION_NAME
CLIENT_UPDATE_MIN_VERSION_CODE
CLIENT_UPDATE_URL
CLIENT_UPDATE_NOTES
```

`CLIENT_UPDATE_URL` must use HTTPS. An incomplete, unsafe, or inconsistent
configuration returns a disabled manifest, so the app keeps working without an
update prompt.

The website or a direct download host can be used later by changing
`CLIENT_UPDATE_URL`; no APK code change is needed for the link destination.

For small operational messages that do not require new code, configure:

```text
CLIENT_UPDATE_ANNOUNCEMENT_VERSION
CLIENT_UPDATE_ANNOUNCEMENT_TITLE
CLIENT_UPDATE_ANNOUNCEMENT_MESSAGE
```

The Android shell shows the plain-text announcement once per version. It does
not accept HTML, JavaScript, executable resources, or arbitrary layout data.

## What still requires a signed APK

An APK update is required for:

- Kotlin/XML behavior or new screens
- Room schema or sync changes
- permissions, printing, scanner, payment, or device integrations
- authentication, secure storage, or security behavior
- any change that affects sale construction, money presentation, GST, FIFO,
  invoice numbering, or ledger posting

The update manifest must never contain executable code, DEX/JAR/SO resources,
API credentials, permission grants, ledger rules, GST rules, or invoice rules.
Arbitrary native-code OTA and self-installing APKs are not part of this system.

## Release checklist

1. Increase `android/version.json` `versionCode` monotonically.
2. Build and sign the release with `hisab-upload-key`.
3. Upload the APK to the controlled website/direct-download location.
4. Configure the five update variables and, when needed, the three optional
   announcement variables.
5. Verify the update notice on a configured debug/release device.
6. Install over the existing app and confirm pending/rejected sales remain.
7. Confirm WorkManager resumes synchronization and the package signature is
   unchanged.

Google Play In-App Updates are not configured because Hisab is not currently
distributed through Google Play. If that distribution channel changes, it
requires a separate release/deployment plan.
