package com.example.pos.data

/** Keeps the device catalogue from crossing a server-company boundary. */
object CatalogScopePolicy {
    fun normalize(scope: String?): String? = scope?.trim()?.takeIf { it.isNotEmpty() }

    fun shouldClear(previousScope: String?, currentScope: String?): Boolean =
        normalize(previousScope) != normalize(currentScope)

    /** A single active product table cannot claim readiness for either company after a switch. */
    fun bootstrapScopesToInvalidate(previousScope: String?, currentScope: String?): Set<String> {
        if (!shouldClear(previousScope, currentScope)) return emptySet()
        return setOfNotNull(normalize(previousScope), normalize(currentScope))
    }

    /** A server snapshot cannot replace local stock after queued or ledger-posted sales. */
    fun canReplaceCatalogSnapshot(pendingSalesCount: Int, localVoucherCount: Int): Boolean =
        pendingSalesCount == 0 && localVoucherCount == 0
}
