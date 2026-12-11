package com.example.pos.party

/** Online lookup outcomes and non-secret login scope; never grants server access. */
object CustomerLookupPolicy {
    enum class Failure { SIGN_IN_REQUIRED, FORBIDDEN, UNAVAILABLE, CONNECTION }

    fun failureForStatus(status: Int): Failure? = when (status) {
        in 200..299 -> null
        401 -> Failure.SIGN_IN_REQUIRED
        403 -> Failure.FORBIDDEN
        404 -> Failure.UNAVAILABLE
        else -> Failure.CONNECTION
    }

    fun isCurrentSession(selectedSession: String?, currentSession: String?): Boolean =
        !selectedSession.isNullOrBlank() && selectedSession == currentSession

    /** Compare captured local UI scope, allowing unchanged unauthenticated device state. */
    fun isUnchangedScope(
        selectedCompany: String?,
        selectedSession: String?,
        currentCompany: String?,
        currentSession: String?,
    ): Boolean = selectedCompany == currentCompany && selectedSession == currentSession

    /** A server response is displayable only while both its tenant and login remain active. */
    fun isCurrentScope(
        selectedCompany: String?,
        selectedSession: String?,
        currentCompany: String?,
        currentSession: String?,
    ): Boolean =
        !selectedCompany.isNullOrBlank() && selectedCompany == currentCompany &&
            isCurrentSession(selectedSession, currentSession)

    /** UI guard for a Recycle Bin restore; server authorization remains authoritative. */
    fun mayRestoreParty(
        signedIn: Boolean,
        isAdmin: Boolean,
        selectedCompany: String?,
        selectedSession: String?,
        currentCompany: String?,
        currentSession: String?,
    ): Boolean = signedIn && isAdmin &&
        isCurrentScope(selectedCompany, selectedSession, currentCompany, currentSession)
}
