package com.example.pos.ui.shell

/** Prefer the human-facing item code, falling back to the stable Hisab item ID. */
internal object CatalogSharePolicy {
    fun identifier(code: String?, itemId: String): String =
        code?.trim()?.takeIf(String::isNotEmpty) ?: itemId
}
