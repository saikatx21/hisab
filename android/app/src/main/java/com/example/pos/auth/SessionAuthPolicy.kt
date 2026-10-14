package com.example.pos.auth

import org.json.JSONObject

/**
 * Pure session-auth logic for talking to the Worker's /auth endpoints. No
 * Android, no network, no persistence — so it is unit-testable on the JVM.
 *
 * It builds request bodies and parses responses; the actual HTTP call lives in
 * PosApi, and the session token is held in memory for the app session (it is a
 * credential, so it is NOT written to plaintext SharedPreferences; encrypted
 * persistence would need androidx.security.crypto, a separately approved
 * dependency).
 */
object SessionAuthPolicy {

    /** A signed-in session: the bearer token and who it belongs to. */
    data class Session(
        val token: String,
        val userId: Int,
        val username: String,
        val role: String,
        val displayName: String,
    )

    /** Build the JSON body for POST /auth/login or /auth/register. */
    fun credentialsBody(username: String, password: String): String =
        JSONObject().put("username", username).put("password", password).toString()

    /** Validate credentials client-side before a network call (fast feedback). */
    fun validate(username: String, password: String): String? {
        val u = username.trim()
        if (u.length < 3 || u.length > 32) return "username must be 3-32 characters"
        if (!Regex("^[a-z0-9._-]+$").matches(u.lowercase())) return "username has invalid characters"
        if (password.length < 8 || password.length > 200) return "password must be 8-200 characters"
        return null
    }

    /**
     * Parse a successful /auth/login response into a Session. Returns null if
     * the JSON is missing the token or user — the caller then treats it as a
     * failed login rather than a half-populated session.
     */
    fun parseLogin(json: String): Session? = runCatching {
        val o = JSONObject(json)
        val token = o.optString("token", "")
        val user = o.optJSONObject("user") ?: return@runCatching null
        if (token.isBlank()) return@runCatching null
        Session(
            token = token,
            userId = user.optInt("id", 0),
            username = user.optString("username", ""),
            role = user.optString("role", ""),
            displayName = user.optString("display_name", ""),
        )
    }.getOrNull()

    /**
     * Does this role carry admin privileges (so the device can reach the
     * admin-gated party/stock features)? Mirrors the server role→permission map:
     * only owner/admin get admin.all.
     */
    fun isAdmin(role: String): Boolean = role == "owner" || role == "admin"
}
