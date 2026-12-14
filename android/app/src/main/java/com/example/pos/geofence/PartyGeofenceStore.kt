package com.example.pos.geofence

import android.content.Context

/** Local opt-in and shift state. It stores no salesperson coordinates or movement history. */
object PartyGeofenceStore {
    const val POLICY_VERSION = "party-geofence-v1"
    const val SHIFT_MAX_DURATION_MILLIS = 12 * 60 * 60 * 1000L

    private const val PREFS = "party_geofence_state"
    private const val KEY_SCOPE = "scope"
    private const val KEY_CONSENT = "consent_version"
    private const val KEY_SHIFT_EXPIRES = "shift_expires_at"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun scope(companyId: String?, sessionId: String?): String? {
        val company = companyId?.trim().orEmpty()
        val session = sessionId?.trim().orEmpty()
        return if (company.isBlank() || session.isBlank()) null else "$company:$session"
    }

    fun scopeFromStore(context: Context): String? = prefs(context).getString(KEY_SCOPE, null)

    /** A company or login change clears prior consent and shift state on this device. */
    fun prepareScope(context: Context, scope: String?) {
        val p = prefs(context)
        if (scope.isNullOrBlank() || p.getString(KEY_SCOPE, null) == scope) return
        p.edit().clear().putString(KEY_SCOPE, scope).apply()
    }

    fun isConsented(context: Context, scope: String?): Boolean {
        val p = prefs(context)
        return !scope.isNullOrBlank() && p.getString(KEY_SCOPE, null) == scope &&
            p.getString(KEY_CONSENT, null) == POLICY_VERSION
    }

    fun grantConsent(context: Context, scope: String) {
        prepareScope(context, scope)
        prefs(context).edit().putString(KEY_CONSENT, POLICY_VERSION).apply()
    }

    fun revokeConsent(context: Context) {
        prefs(context).edit().remove(KEY_CONSENT).remove(KEY_SHIFT_EXPIRES).apply()
    }

    fun startShift(context: Context, scope: String, nowMillis: Long = System.currentTimeMillis()): Long {
        prepareScope(context, scope)
        val expiresAt = nowMillis + SHIFT_MAX_DURATION_MILLIS
        prefs(context).edit().putLong(KEY_SHIFT_EXPIRES, expiresAt).apply()
        return expiresAt
    }

    fun shiftExpiresAt(context: Context, scope: String?): Long? {
        if (!isConsented(context, scope)) return null
        val p = prefs(context)
        if (scope.isNullOrBlank() || p.getString(KEY_SCOPE, null) != scope) return null
        val expiresAt = p.getLong(KEY_SHIFT_EXPIRES, 0L).takeIf { it > 0L } ?: return null
        if (expiresAt <= System.currentTimeMillis()) {
            endShift(context)
            return null
        }
        return expiresAt
    }

    fun isShiftActive(context: Context, scope: String?): Boolean = shiftExpiresAt(context, scope) != null

    fun endShift(context: Context) {
        prefs(context).edit().remove(KEY_SHIFT_EXPIRES).apply()
    }
}
