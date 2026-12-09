package com.example.pos.ui.shell

import com.example.pos.ui.IndianNumberPolicy
import kotlinx.coroutines.CancellationException

/**
 * Which access state each row of the service workspace is in.
 *
 * The service module's read data is available through the configured
 * `inventory.read` till token. This workspace only lists data; creating or
 * editing rate cards, projects and timesheets remains a separate
 * `inventory.write` flow and is not unlocked by this policy.
 *
 * The one thing a disconnected or till-only build CAN do is browse the cached
 * service items it already pulled into the Stock catalogue. That is a real,
 * read-only capability, so it is reported as such rather than being locked.
 */
enum class ServiceAccess {
    /** Available now with the current credential (e.g. browse cached services). */
    CAPABILITY,

    /** Reserved for a future write flow that needs server-side sign-in. */
    SECURE_SIGN_IN,

    /** Blocked first by a missing till API connection; configure before anything. */
    CONFIGURE,
}

/** The rows the service workspace presents. Read/presentation only — no posting. */
enum class ServiceWorkspaceRow {
    /** Browse the service items cached from the catalogue. */
    CACHED_SERVICES,

    /** Date-effective rate cards (Slice A). Server master data, read-only here. */
    RATE_CARDS,

    /** Projects / engagements (Slice B). Server master data, read-only here. */
    PROJECTS,

    /** Timesheet capture (Slice B). Captured time, read-only here. */
    TIMESHEETS,
}

/**
 * Pure access policy for the service workspace.
 *
 * @param signedIn retained for callers that still pass the session state. Read
 *        access does not depend on it; writes are outside this screen.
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

    // All rows here are read-only. The configured till token has inventory.read;
    // a missing connection is therefore the only blocker to listing them.
    ServiceWorkspaceRow.RATE_CARDS,
    ServiceWorkspaceRow.PROJECTS,
    ServiceWorkspaceRow.TIMESHEETS ->
        when {
            apiConfigured -> ServiceAccess.CAPABILITY
            else -> ServiceAccess.CONFIGURE
        }
}

/**
 * True when server-backed service reads are unavailable because the API is not
 * configured. Cached service items remain available independently.
 */
fun serviceWorkspaceReadOnly(apiConfigured: Boolean): Boolean = !apiConfigured

/**
 * Keeps independent service workspace sections available when one read fails.
 * Cancellation still belongs to the caller and must stop the whole load.
 */
suspend fun <T> captureServiceListRead(fetch: suspend () -> T?): T? = try {
    fetch()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/**
 * Display integer paise without going through a floating-point value. The
 * worker sends money in paise and the screen must not invent a rounding rule
 * merely to render a rate card or project budget.
 */
fun formatServicePaise(paise: Int): String {
    require(paise >= 0) { "paise must not be negative" }
    return IndianNumberPolicy.currencyFromPaise(paise.toLong())
}

/** Render logged minutes as a compact, exact duration. */
fun formatServiceMinutes(minutes: Int): String {
    require(minutes >= 0) { "minutes must not be negative" }
    val hours = minutes / 60
    val remaining = minutes % 60
    return when {
        hours == 0 -> "${remaining}m"
        remaining == 0 -> "${hours}h"
        else -> "${hours}h ${remaining}m"
    }
}

/** GST basis points are hundredths of a percent (1800 = 18%). */
fun formatServiceGstRate(rateBps: Int): String {
    require(rateBps >= 0) { "GST rate must not be negative" }
    val whole = rateBps / 100
    val fraction = (rateBps % 100).toString().padStart(2, '0').trimEnd('0')
    return if (fraction.isEmpty()) "$whole%" else "$whole.$fraction%"
}
