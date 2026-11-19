package com.example.pos.ui.shell

/** Decides whether the catalogue screen should refresh after showing Room data. */
enum class CatalogLoadAction {
    CACHE_ONLY,
    CACHE_THEN_REFRESH,
}

fun catalogLoadAction(apiConfigured: Boolean): CatalogLoadAction =
    if (apiConfigured) CatalogLoadAction.CACHE_THEN_REFRESH else CatalogLoadAction.CACHE_ONLY
