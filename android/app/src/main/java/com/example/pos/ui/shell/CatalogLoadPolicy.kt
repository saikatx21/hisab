package com.example.pos.ui.shell

/**
 * Decides whether the stock catalogue screen should refresh its Room snapshot
 * after opening. The screen always renders the tenant-scoped cache first.
 *
 * - Not configured / offline: Room cache is the best we have.
 * - A configured catalogue always renders its scoped Room snapshot first, then
 *   refreshes it asynchronously when the screen opens.
 * - An unconfigured app keeps using its Room snapshot without a network call.
 */
enum class CatalogLoadAction {
    /** Use what is already in Room. No server call is made for this visit. */
    CACHE_ONLY,
    /** Show the Room cache immediately, then refresh the cache in the background. */
    CACHE_THEN_REFRESH,
}

fun catalogLoadAction(apiConfigured: Boolean): CatalogLoadAction {
    return if (apiConfigured) CatalogLoadAction.CACHE_THEN_REFRESH else CatalogLoadAction.CACHE_ONLY
}
