package com.example.pos.auth

/**
 * Pure session-auth logic for talking to the Worker's /auth endpoints. No
 * Android, no network, no persistence — so it is unit-testable on the plain
 * JVM.
 *
 * It deliberately does NOT use org.json: on the Android unit-test classpath
 * org.json is a stub that throws ("not mocked"), which would make these pure
 * tests fail. Request bodies are built with explicit escaping and the login
 * response is parsed with small, well-scoped string extraction. The real HTTP
 * call lives in PosApi, and the session token is held in memory for the app
 * session (a credential is not written to plaintext SharedPreferences;
 * encrypted persistence would need androidx.security.crypto, a separately
 * approved dependency).
 */
object SessionAuthPolicy {

    /** A signed-in session: the bearer token and who it belongs to. */
    data class Session(
        val token: String,
        val userId: Int,
        val username: String,
        val role: String,
        val displayName: String,
        /** Server-authoritative tenant scope used for local cache isolation. */
        val companyId: String = "default",
        // Local, non-secret identity: a new login must not reuse a previous picker.
        val lookupId: String = java.util.UUID.randomUUID().toString(),
    )

    /** JSON-escape a string value (quotes, backslash, control chars). */
    private fun esc(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Build the legacy body for the compatibility account route. */
    fun credentialsBody(username: String, password: String): String =
        """{"username":"${esc(username)}","password":"${esc(password)}"}"""

    fun loginBody(companyCode: String, username: String, password: String): String =
        """{"company_code":"${esc(companyCode.trim().lowercase())}","username":"${esc(username)}","password":"${esc(password)}"}"""

    /** Prefer the active company session over the deployment-wide till token. */
    fun preferredBearerToken(sessionToken: String?, legacyToken: String): String =
        sessionToken?.takeIf { it.isNotBlank() } ?: legacyToken

    fun createCompanyBody(
        companyCode: String,
        legalName: String,
        username: String,
        password: String,
    ): String =
        """{"company_code":"${esc(companyCode.trim().lowercase())}","legal_name":"${esc(legalName.trim())}","username":"${esc(username)}","password":"${esc(password)}"}"""

    /** Validate credentials client-side before a network call (fast feedback). */
    fun validate(username: String, password: String): String? {
        val u = username.trim()
        if (u.length < 3 || u.length > 32) return "username must be 3-32 characters"
        if (!Regex("^[A-Za-z0-9._-]+$").matches(u)) return "username has invalid characters"
        if (password.length < 8 || password.length > 200) return "password must be 8-200 characters"
        return null
    }

    fun validateCompanyCode(companyCode: String): String? {
        val code = companyCode.trim().lowercase()
        if (code.length !in 3..32 || !Regex("^[a-z0-9][a-z0-9-]*$").matches(code)) {
            return "company code must be 3-32 letters, digits or hyphens"
        }
        return null
    }

    fun validateCompanyName(legalName: String): String? =
        if (legalName.trim().isEmpty() || legalName.trim().length > 120) {
            "legal name is required and must be at most 120 characters"
        } else null

    /**
     * Parse a successful /auth/login response into a Session. Returns null if
     * the token or user is missing — the caller then treats it as a failed
     * login rather than a half-populated session.
     *
     * A small hand parser, not org.json: the response shape is fixed and known
     * (`{"token":"...","user":{"id":..,"username":"..","role":"..",
     * "display_name":"..","company_id":".."}}`), and this must run on the
     * plain JVM in tests.
     */
    fun parseLogin(json: String): Session? {
        val token = stringField(json, "token") ?: return null
        if (token.isBlank()) return null
        // user{} is required
        if (!json.contains("\"user\"")) return null
        val userId = intField(json, "id") ?: 0
        val username = stringField(json, "username") ?: ""
        val role = stringField(json, "role") ?: ""
        val displayName = stringField(json, "display_name") ?: ""
        val companyId = stringField(json, "company_id")?.takeIf { it.isNotBlank() } ?: "default"
        return Session(token, userId, username, role, displayName, companyId)
    }

    private fun stringField(json: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(json) ?: return null
        return unescape(m.groupValues[1])
    }

    private fun intField(json: String, key: String): Int? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)").find(json) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun unescape(s: String): String =
        s.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n")
            .replace("\\r", "\r").replace("\\t", "\t")

    /**
     * Does this role carry admin privileges (so the device can reach the
     * admin-gated party/stock features)? Mirrors the server role→permission map:
     * only owner/admin get admin.all.
     */
    fun isAdmin(role: String): Boolean = role == "owner" || role == "admin"

    /** UI affordance only; GET /customers enforces the live permission on the server. */
    fun canReadCustomers(role: String): Boolean = role == "sales" || isAdmin(role)
}
