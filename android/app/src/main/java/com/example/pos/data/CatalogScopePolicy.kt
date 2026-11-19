package com.example.pos.data

/** Keeps the device catalogue from crossing a server-company boundary. */
object CatalogScopePolicy {
    fun normalize(scope: String?): String? = scope?.trim()?.takeIf { it.isNotEmpty() }

    fun shouldClear(previousScope: String?, currentScope: String?): Boolean =
        normalize(previousScope) != normalize(currentScope)
}
