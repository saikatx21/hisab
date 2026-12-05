package com.example.pos.ui.shell

import java.util.Locale

/** Builds stable, case-insensitive category and unit views from the cached catalog. */
internal object CatalogBrowsePolicy {
    data class Group(val name: String, val count: Int)

    fun groups(values: List<String>): List<Group> = values.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .groupBy { it.lowercase(Locale.ROOT) }
        .map { (_, names) ->
            val displayName = names.minWith(compareBy<String>({ it.lowercase(Locale.ROOT) }, { it }))
            Group(displayName, names.size)
        }
        .sortedBy { it.name.lowercase(Locale.ROOT) }

    fun contains(groupName: String, value: String): Boolean = groupName.equals(value, ignoreCase = true)
}
