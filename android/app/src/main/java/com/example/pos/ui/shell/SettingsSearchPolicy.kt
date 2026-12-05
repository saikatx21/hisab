package com.example.pos.ui.shell

/** Case-insensitive search for settings that have a working destination. */
internal object SettingsSearchPolicy {
    fun matches(query: String, title: String, description: String): Boolean {
        val term = query.trim()
        return term.isEmpty() || title.contains(term, ignoreCase = true) || description.contains(term, ignoreCase = true)
    }
}
