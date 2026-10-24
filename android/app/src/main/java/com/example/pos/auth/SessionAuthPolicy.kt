package com.example.pos.auth

/**
 * Pure client-side boundary for the Worker's named-user auth endpoints.
 * Passwords are used only to construct the login request; the returned bearer
 * token is held in memory and is never written to plaintext preferences.
 */
object SessionAuthPolicy {
    data class EntityMembership(
        val id: Int,
        val companyId: String,
        val legalName: String,
        val roleName: String,
        val roleKey: String,
    )

    data class Session(
        val token: String,
        val userId: Int,
        val username: String,
        val role: String,
        val displayName: String,
        val entities: List<EntityMembership> = emptyList(),
        val selectedEntity: EntityMembership? = null,
        /** Non-secret identity for invalidating UI selections after login/logout. */
        val lookupId: String = java.util.UUID.randomUUID().toString(),
    ) {
        val selectedEntityId: Int? get() = selectedEntity?.id
        val selectedCompanyId: String? get() = selectedEntity?.companyId

        fun withSelectedEntity(entity: EntityMembership): Session {
            val memberships = entities.map { membership ->
                if (membership.id == entity.id) entity else membership
            }
            return copy(
                entities = if (memberships.any { it.id == entity.id }) memberships else memberships + entity,
                selectedEntity = entity,
            )
        }
    }

    private fun escape(value: String): String = buildString {
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character < ' ') append("\\u%04x".format(character.code)) else append(character)
            }
        }
    }

    fun credentialsBody(username: String, password: String): String =
        "{\"username\":\"${escape(username)}\",\"password\":\"${escape(password)}\"}"

    fun validate(username: String, password: String): String? {
        val value = username.trim()
        if (value.length !in 3..32) return "username must be 3-32 characters"
        if (!Regex("^[A-Za-z0-9._-]+$").matches(value)) return "username has invalid characters"
        if (password.length !in 8..200) return "password must be 8-200 characters"
        return null
    }

    fun parseLogin(json: String): Session? {
        val token = stringField(json, "token") ?: return null
        if (!Regex("^[0-9a-f]{64}$").matches(token)) return null
        val user = objectField(json, "user") ?: return null
        val id = intField(user, "id") ?: return null
        val username = stringField(user, "username") ?: return null
        val role = stringField(user, "role") ?: return null
        val displayName = stringField(user, "display_name") ?: ""
        val entities = parseEntities(json) ?: return null
        return Session(token, id, username, role, displayName, entities)
    }

    /** Parses the selected entity returned by POST /entities/{id}/select. */
    fun parseSelectionContext(json: String): EntityMembership? =
        objectField(json, "entity")?.let(::parseEntityMembership)

    fun withLookupId(session: Session, lookupId: String?): Session =
        if (lookupId.isNullOrBlank()) session else session.copy(lookupId = lookupId)

    private fun parseEntities(json: String): List<EntityMembership>? {
        val array = arrayField(json, "entities") ?: return emptyList()
        val objects = jsonObjects(array)
        val entities = objects.map { parseEntityMembership(it) ?: return null }
        return entities
    }

    private fun parseEntityMembership(json: String): EntityMembership? {
        val id = intField(json, "id") ?: return null
        val companyId = stringField(json, "company_id") ?: return null
        val legalName = stringField(json, "legal_name") ?: return null
        val roleName = stringField(json, "role_name") ?: return null
        val roleKey = stringField(json, "role_key") ?: return null
        return EntityMembership(id, companyId, legalName, roleName, roleKey)
    }

    private fun stringField(json: String, key: String): String? {
        val match = Regex("\\\"${Regex.escape(key)}\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"\\\\])*)\\\"").find(json)
            ?: return null
        return match.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
    }

    private fun intField(json: String, key: String): Int? =
        Regex("\\\"${Regex.escape(key)}\\\"\\s*:\\s*(-?\\d+)")
            .find(json)?.groupValues?.get(1)?.toIntOrNull()

    private fun arrayField(json: String, key: String): String? =
        jsonBlock(json, key, '[', ']')

    private fun objectField(json: String, key: String): String? =
        jsonBlock(json, key, '{', '}')

    private fun jsonBlock(json: String, key: String, opening: Char, closing: Char): String? {
        val match = Regex("\\\"${Regex.escape(key)}\\\"\\s*:\\s*")
            .find(json) ?: return null
        val start = match.range.last + 1
        if (start >= json.length || json[start] != opening) return null
        val end = matchingDelimiter(json, start, opening, closing)
        return if (end == null) null else json.substring(start, end + 1)
    }

    private fun jsonObjects(array: String): List<String> {
        val result = mutableListOf<String>()
        var index = 0
        while (index < array.length) {
            if (array[index] != '{') {
                index++
                continue
            }
            val end = matchingDelimiter(array, index, '{', '}') ?: return emptyList()
            result += array.substring(index, end + 1)
            index = end + 1
        }
        return result
    }

    private fun matchingDelimiter(json: String, start: Int, opening: Char, closing: Char): Int? {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until json.length) {
            val character = json[index]
            if (inString) {
                if (escaped) escaped = false
                else if (character == '\\') escaped = true
                else if (character == '"') inString = false
                continue
            }
            when (character) {
                '"' -> inString = true
                opening -> depth++
                closing -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        return null
    }

    fun isAdmin(role: String): Boolean = role == "owner" || role == "admin"
}
