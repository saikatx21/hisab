package com.example.pos.ui.shell

/**
 * Which access state each row of the service workspace is in.
 *
 * The service module's master data lives behind admin / inventory-write
 * permission on the server (the Slice A/B routes require `inventory.read` /
 * `inventory.write`). The till token shipped in the APK holds neither write
 * permission, and an admin credential must never be compiled into the app, so
 * managing service rate cards, projects or timesheets is a truthful
 * "secure sign-in required" state until server-side user sign-in exists —
 * exactly the boundary the Books tab already shows.
 *
 * The one thing a disconnected or till-only build CAN do is browse the cached
 * service items it already pulled into the Stock catalogue. That is a real,
 * read-only capability, so it is reported as such rather than being locked.
 */
enum class ServiceAccess {
    /** Available now with the current credential (e.g. browse cached services). */
    CAPABILITY,

    /** Blocked until a server-side admin sign-in exists. Never a till capability. */
    SECURE_SIGN_IN,

    /** Blocked first by a missing till API connection; configure before anything. */
    CONFIGURE,
}

/** The rows the service workspace presents. Read/presentation only — no posting. */
enum class ServiceWorkspaceRow {
    /** Browse the service items cached from the catalogue. */
    CACHED_SERVICES,

    /** Date-effective rate cards (Slice A). Server master data, admin-gated. */
    RATE_CARDS,

    /** Projects / engagements (Slice B). Server master data, admin-gated. */
    PROJECTS,

    /** Timesheet capture (Slice B). Server master data, admin-gated. */
    TIMESHEETS,
}

/**
 * Pure access policy for the service workspace.
 *
 * @param signedIn whether a server-side admin/user session exists. This is
 *        always false today: the app has no user sign-in yet, only the two
 *        shared tokens. The parameter exists so the UI reads the real boundary
 *        rather than hard-coding "locked", and so the row flips to a capability
 *        automatically once sign-in ships — no copy change required.
 * @param apiConfigured whether the till API base/token are configured.
 */
fun serviceRowAccess(
    row: ServiceWorkspaceRow,
    signedIn: Boolean,
    apiConfigured: Boolean,
): ServiceAccess = when (row) {
    // Cached services are read from local storage, so they are browsable even
    // offline and without sign-in. Nothing to configure, nothing to unlock.
    ServiceWorkspaceRow.CACHED_SERVICES -> ServiceAccess.CAPABILITY

    // All management rows are server admin master data. A signed-in admin gets
    // the capability; otherwise the first blocker is surfaced: a missing
    // connection must be fixed before sign-in can even be attempted.
    ServiceWorkspaceRow.RATE_CARDS,
    ServiceWorkspaceRow.PROJECTS,
    ServiceWorkspaceRow.TIMESHEETS ->
        when {
            signedIn -> ServiceAccess.CAPABILITY
            !apiConfigured -> ServiceAccess.CONFIGURE
            else -> ServiceAccess.SECURE_SIGN_IN
        }
}

/**
 * True when the whole workspace is currently read-only — i.e. no management row
 * is a capability. Used to decide whether to show the top "secure sign-in"
 * banner. Browsing cached services does not count as management.
 */
fun serviceWorkspaceReadOnly(signedIn: Boolean): Boolean = !signedIn
