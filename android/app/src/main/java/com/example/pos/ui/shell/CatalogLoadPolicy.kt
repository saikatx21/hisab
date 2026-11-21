package com.example.pos.ui.shell

import com.example.pos.net.PosApi

/**
 * Decides where the catalogue/parties screen should get its data from when it
 * opens. The bug this fixes: a signed-in online visit opens from the Room cache,
 * which can be stale after a server-side import or item create, so newly added
 * rows are hidden until the user taps Refresh.
 *
 * - Not configured / offline: Room cache is the best we have.
 * - Configured + signed in: refresh from the server first so server-authoritative
 *   changes are visible immediately.
 * - Otherwise: show the cache, refresh asynchronously if we can.
 */
enum class CatalogLoadAction {
    /** Use what is already in Room. No server call is made for this visit. */
    CACHE_ONLY,
    /** Show the Room cache immediately, then refresh if the device is online. */
    CACHE_THEN_REFRESH,
    /**
     * Online signed-in visit: refresh the device cache from the server before
     * relying on it, so server-side changes (imports, item creates, stock imports)
     * are not hidden behind a stale Room cache left over from a previous session.
     */
    REFRESH_ONLINE_ONLY,
}

fun catalogLoadAction(apiConfigured: Boolean, signedIn: Boolean): CatalogLoadAction {
    return when {
        !apiConfigured -> CatalogLoadAction.CACHE_ONLY
        signedIn -> CatalogLoadAction.REFRESH_ONLINE_ONLY
        else -> CatalogLoadAction.CACHE_THEN_REFRESH
    }
}
