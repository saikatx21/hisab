package com.example.pos.net

import android.content.Context
import com.example.pos.BuildConfig
import com.example.pos.auth.SessionRefreshPolicy
import com.example.pos.data.ProductEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalGrnEntity
import com.example.pos.data.LocalGrnLineEntity
import com.example.pos.data.LocalProductGstRateEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.OfflineBillSettings
import com.example.pos.data.LocalShopSnapshotPolicy
import com.example.pos.party.PartyOpeningBalancePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.data.SaleEntity
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.auth.SessionCredentialStore
import com.example.pos.party.CustomerLookupPolicy
import com.example.pos.update.ClientUpdate
import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.sync.OfflineDeviceKeyStore
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.io.IOException
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class ImportRowIssue(val line: Int?, val message: String)

private const val MAX_OFFLINE_STOCK_LOT_PAGES = 201
private const val MAX_OFFLINE_STOCK_LOTS = 100_000
private const val OFFLINE_STOCK_LOT_PAGE_SIZE = 500
private const val MAX_OFFLINE_OPENING_VOUCHER_PAGES = 401
private const val MAX_OFFLINE_OPENING_VOUCHERS = 100_000
private const val OFFLINE_OPENING_VOUCHER_PAGE_SIZE = 250
private const val MAX_OFFLINE_GST_RATE_PAGES = 201
private const val OFFLINE_GST_RATE_PAGE_SIZE = 500

/**
 * Client for the POS Worker API (Cloudflare Workers + D1).
 *
 * Two endpoints, so no SDK and no JSON library: org.json ships with Android.
 *
 * The bearer token is compiled into the APK and can be extracted from it, so
 * it only keeps strangers out of a write-only sales endpoint. Rotate it by
 * setting a new Worker secret and rebuilding.
 */
object PosApi {
    data class OfflineInvoiceCounter(
        val companyId: String,
        val businessDate: String,
        val financialYear: String,
        val financialYearStart: String,
        val series: String,
        val nextNumber: Long,
        val billSettings: OfflineBillSettings,
        val paymentInSeries: String,
        val paymentInNextNumber: Long,
        val creditNoteSeries: String,
        val creditNoteNextNumber: Long,
    )

    data class OfflineJournalCounter(
        val companyId: String,
        val businessDate: String,
        val financialYear: String,
        val financialYearStart: String,
        val nextNumber: Long,
        val isLocked: Boolean,
    )

    data class OfflineOpeningVoucher(
        val id: Long,
        val type: String,
        val reference: String?,
        val narration: String,
        val date: String,
        val lines: List<com.example.pos.ledger.LocalJournalLine>,
    )

    @Volatile private var itemImageUrlRevision = System.currentTimeMillis()

    private val BASE = BuildConfig.API_BASE.trimEnd('/')
    private val TOKEN = BuildConfig.API_TOKEN

    val configured: Boolean get() = BASE.isNotBlank() && TOKEN.isNotBlank()

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .authenticator { _, response ->
            val authorization = response.request.header("Authorization") ?: return@authenticator null
            val sentToken = authorization.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
                ?.substringAfter(' ')
                ?.trim()
            val activeToken = sessionToken
            when (SessionAuthPolicy.unauthorizedRetryAction(
                sentToken,
                activeToken,
                responseCount(response),
            )) {
                SessionAuthPolicy.UnauthorizedRetryAction.STOP -> null
                SessionAuthPolicy.UnauthorizedRetryAction.RETRY_WITH_CURRENT_TOKEN ->
                    activeToken?.let { currentToken ->
                        response.request.newBuilder()
                            .header("Authorization", "Bearer $currentToken")
                            .build()
                    }
                SessionAuthPolicy.UnauthorizedRetryAction.REFRESH_SESSION ->
                    refreshAfterUnauthorized(sentToken!!)?.let { refreshedToken ->
                        response.request.newBuilder()
                            .header("Authorization", "Bearer $refreshedToken")
                            .build()
                    }
            }
        }
        .build()

    private fun responseCount(response: Response): Int {
        var count = 1
        var previous = response.priorResponse
        while (previous != null) {
            count += 1
            previous = previous.priorResponse
        }
        return count
    }

    private val JSON = "application/json".toMediaType()

    private fun importRowIssues(body: JSONObject?, field: String = "errors"): List<ImportRowIssue> {
        val errors = body?.optJSONArray(field) ?: return emptyList()
        return (0 until errors.length()).mapNotNull { index ->
            val row = errors.optJSONObject(index) ?: return@mapNotNull null
            val message = row.optString("error").trim().takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val line = row.optInt("line", 0).takeIf { it > 0 }
            ImportRowIssue(line, message)
        }
    }

    /** Session requests must stay in the signed-in company; legacy calls use the till token. */
    private fun Request.Builder.auth() = header(
        "Authorization",
        "Bearer ${SessionAuthPolicy.preferredBearerToken(sessionToken, TOKEN)}",
    )

    // --- session auth (Phase 5) ---------------------------------------------
    // A real login session token, held in memory for the app session only. It
    // is a credential, so it is NOT persisted to plaintext SharedPreferences;
    // encrypted persistence would need androidx.security.crypto (a separately
    // approved dependency). On process death the user signs in again.
    @Volatile private var sessionToken: String? = null
    @Volatile private var session: com.example.pos.auth.SessionAuthPolicy.Session? = null
    @Volatile private var persistenceContext: Context? = null
    private val sessionRefreshOperationLock = Any()

    /** Retry a stale-token 401 after any foreground refresh has completed. */
    private fun refreshAfterUnauthorized(failedToken: String): String? =
        synchronized(sessionRefreshOperationLock) {
            val currentToken = sessionToken ?: return@synchronized null
            if (currentToken != failedToken) return@synchronized currentToken
            if (!refreshSessionAfterDeviceUnlock()) return@synchronized null
            sessionToken?.takeIf { it != failedToken }
        }

    /**
     * The last sign-in / two-factor error text the server returned, so the UI can
     * tell a wrong-password failure from an email-not-configured failure instead of
     * always saying "check your username and password". Cleared on a successful
     * session restore so a stale message does not reappear after a restart.
     */
    @Volatile var lastLoginError: String? = null
    /**
     * Fast session-scoped customer cache. The durable cache is tenant-scoped in
     * Room; this copy avoids a database hop when the same login opens the picker
     * repeatedly. A customer ID from one login must never be reused by another
     * login through this fast path.
     */
    private val customerCache = mutableMapOf<String, List<Customer>>()

    val signedIn: Boolean get() = sessionToken != null
    val currentDisplayName: String? get() = session?.displayName?.takeIf(String::isNotBlank)
    val currentRole: String? get() = session?.role

    /** True when the signed-in user carries admin privileges (owner/admin). */
    val isAdmin: Boolean
        get() = session?.let { com.example.pos.auth.SessionAuthPolicy.isAdmin(it.role) } == true
    val isSalesUser: Boolean get() = session?.role == "sales"

    /** Matches server inventory.write, including the dedicated inventory role. */
    val canWriteInventory: Boolean
        get() = session?.let { SessionAuthPolicy.canWriteInventory(it.role) } == true

    /** The signed-in username, or null. */
    val currentUsername: String? get() = session?.username
    val currentSessionUserId: Int? get() = session?.userId

    /** Non-secret session identity for rejecting stale local UI reads. */
    val currentSessionScopeId: String?
        get() = session?.lookupId

    /** Stable local identity for saved checkout drafts across Activity/process restore. */
    val currentPosDraftScopeId: String?
        get() = SessionAuthPolicy.posDraftScopeId(session)

    /** Server-authoritative company scope for the current account. */
    val currentCompanyId: String? get() = session?.companyId

    @Volatile private var cachedShop: Shop? = null
    @Volatile private var cachedShopScope: Pair<String?, String?>? = null

    /** Company/session-scoped settings for synchronous UI affordance updates. */
    fun cachedShopForCurrentScope(): Shop? = cachedShop.takeIf {
        cachedShopScope == (currentCompanyId to currentSessionScopeId)
    }

    /** Non-credential scope for a picker/selection; never persisted as authentication. */
    val customerLookupSessionId: String?
        get() = session?.takeIf { signedIn && SessionAuthPolicy.canReadCustomers(it.role) }?.lookupId

    /** Server-authoritative tenant scope for the minimal local customer cache. */
    val customerCacheScope: String?
        get() = session?.takeIf { signedIn && SessionAuthPolicy.canReadCustomers(it.role) }?.companyId

    /** Login outcome: a session, or a pending second-factor challenge. */
    sealed class LoginResult {
        data class SignedIn(val session: com.example.pos.auth.SessionAuthPolicy.Session) : LoginResult()
        data class Challenge(
            val challengeId: String,
            val factor: SessionAuthPolicy.LoginFactor,
            val methods: List<String>,
        ) : LoginResult()
        object Failed : LoginResult()
    }

    data class TotpEnrollment(val secret: String, val uri: String)
    data class TotpStartResult(val enrollment: TotpEnrollment? = null, val error: String? = null)

    /** Store an accepted session and its encrypted persisted copy. */
    private fun acceptSession(json: String): com.example.pos.auth.SessionAuthPolicy.Session? {
        val session = com.example.pos.auth.SessionAuthPolicy.parseLogin(json) ?: return null
        setActiveSession(session)
        return session
    }

    private fun setActiveSession(session: SessionAuthPolicy.Session) {
        sessionToken = session.token
        this.session = session
        lastLoginError = null
        persistenceContext?.let { context ->
            SessionCredentialStore(context).save(
                SessionCredentialStore.SavedSession(
                    token = session.token,
                    userId = session.userId,
                    username = session.username,
                    role = session.role,
                    displayName = session.displayName,
                    companyId = session.companyId,
                    refreshToken = session.refreshToken,
                ),
            )
        }
    }

    /**
     * Log in with a username/password. A person-level account returns a 2FA
     * challenge (HTTP 202) instead of a session; the final session is minted
     * only by verifyLogin/verifyRecovery.
     */
    fun login(companyCode: String, username: String, password: String): LoginResult {
        if (!configured) return LoginResult.Failed
        val body = com.example.pos.auth.SessionAuthPolicy.loginBody(companyCode, username, password)
        val req = Request.Builder()
            .url("$BASE/auth/login")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return http.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (res.code == 202) {
                lastLoginError = null
                val challengeId = SessionAuthPolicy.challengeId(text) ?: return@use LoginResult.Failed
                val method = SessionAuthPolicy.challengeMethod(text) ?: return@use LoginResult.Failed
                val factor = SessionAuthPolicy.loginChallenge(challengeId, method)
                    ?: return@use LoginResult.Failed
                val methods = runCatching {
                    val array = JSONObject(text).optJSONArray("methods") ?: JSONArray()
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
                }.getOrElse { listOf(method) }
                return@use LoginResult.Challenge(challengeId, factor.factor, methods)
            }
            if (!res.isSuccessful) {
                lastLoginError = runCatching {
                    JSONObject(text).optString("error", "").ifBlank { "Sign-in failed (HTTP ${res.code})." }
                }.getOrElse { "Sign-in failed (HTTP ${res.code})." }
                return@use LoginResult.Failed
            }
            acceptSession(text)?.let(LoginResult::SignedIn) ?: LoginResult.Failed
        }
    }

    private fun loginVerify(body: String): com.example.pos.auth.SessionAuthPolicy.Session? {
        if (!configured) return null
        val req = Request.Builder()
            .url("$BASE/auth/login/verify")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            acceptSession(res.body?.string().orEmpty())
        }
    }

    fun verifyLogin(challengeId: String, code: String): com.example.pos.auth.SessionAuthPolicy.Session? =
        loginVerify(SessionAuthPolicy.loginVerifyBody(challengeId, code))

    fun verifyRecovery(challengeId: String, recoveryCode: String): com.example.pos.auth.SessionAuthPolicy.Session? =
        loginVerify(SessionAuthPolicy.recoveryBody(challengeId, recoveryCode))

    /** Ask the server to email a fallback code; returns its new challenge id. */
    fun requestEmailCode(challengeId: String): String? {
        if (!configured) return null
        val req = Request.Builder()
            .url("$BASE/auth/login/email-otp")
            .header("Content-Type", "application/json")
            .post(SessionAuthPolicy.emailFallbackBody(challengeId).toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                SessionAuthPolicy.challengeId(res.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    /** Begin authenticator-app enrollment; the secret is shown once. */
    fun startTotp(password: String): TotpStartResult {
        if (!configured || sessionToken == null) {
            return TotpStartResult(error = "Sign in again before setting up an authenticator.")
        }
        val req = Request.Builder()
            .url("$BASE/auth/totp/start")
            .header("Content-Type", "application/json")
            .auth()
            .post(SessionAuthPolicy.totpStartBody(password).toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                val response = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val serverMessage = runCatching { JSONObject(response).optString("error") }
                        .getOrNull()?.takeIf(String::isNotBlank)
                    return@use TotpStartResult(
                        error = serverMessage ?: "Authenticator setup failed (HTTP ${res.code}).",
                    )
                }
                lastLoginError = null
                val json = JSONObject(response)
                val secret = json.optString("secret")
                val uri = json.optString("uri")
                if (secret.isBlank() || uri.isBlank()) {
                    TotpStartResult(error = "The server returned incomplete authenticator setup details.")
                } else {
                    TotpStartResult(enrollment = TotpEnrollment(secret, uri))
                }
            }
        }.getOrElse {
            lastLoginError = "Could not reach the server. Check your connection and try again."
            TotpStartResult(error = "Could not reach the server. Check your connection and try again.")
        }
    }

    /** Confirm an authenticator code and return the one-time recovery codes. */
    fun confirmTotp(code: String): List<String>? {
        if (!configured || sessionToken == null) return null
        val req = Request.Builder()
            .url("$BASE/auth/totp/confirm")
            .header("Content-Type", "application/json")
            .auth()
            .post(SessionAuthPolicy.totpConfirmBody(code).toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val array = JSONObject(res.body?.string().orEmpty()).optJSONArray("recovery_codes")
                    ?: return@use null
                (0 until array.length()).map { array.optString(it) }
            }
        }.getOrElse {
            lastLoginError = "Authenticator setup failed (network or server error)."
            null
        }
    }

    /** Step 1 of email signup: request an OTP for this email address. */
    fun signupStart(email: String): String? {
        if (!configured) return null
        val body = JSONObject().put("email", email).toString()
        val req = Request.Builder()
            .url("$BASE/auth/signup/start")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                JSONObject(res.body?.string().orEmpty()).optString("challenge_id").takeIf { it.isNotBlank() }
            }
        }.getOrElse {
            lastLoginError = "Could not reach the server. Check your connection and try again."
            null
        }
    }

    /** Step 2: prove the email; returns the single-use signup token. */
    fun signupVerify(challengeId: String, code: String): String? {
        if (!configured) return null
        val body = JSONObject()
            .put("challenge_id", challengeId)
            .put("otp", code)
            .toString()
        val req = Request.Builder()
            .url("$BASE/auth/signup/verify")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                JSONObject(res.body?.string().orEmpty()).optString("signup_token").takeIf { it.isNotBlank() }
            }
        }.getOrElse {
            lastLoginError = "Could not reach the server. Check your connection and try again."
            null
        }
    }

    /** Step 3: create the person and their first company, then sign in. */
    fun signupComplete(
        signupToken: String,
        username: String,
        password: String,
        companyCode: String,
        legalName: String,
        gstin: String = "",
        stateCode: String = "",
        address: String = "",
    ): com.example.pos.auth.SessionAuthPolicy.Session? {
        if (!configured) return null
        val body = JSONObject()
            .put("signup_token", signupToken)
            .put("username", username)
            .put("password", password)
            .put("company_code", companyCode)
            .put("legal_name", legalName)
        // Optional: omitted keys keep the server's safe defaults.
        if (gstin.isNotBlank()) body.put("gstin", gstin.trim())
        if (stateCode.isNotBlank()) body.put("state_code", stateCode.trim())
        if (address.isNotBlank()) body.put("address", address.trim())
        val payload = body.toString()
        val req = Request.Builder()
            .url("$BASE/auth/signup/complete")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                val responseText = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    lastLoginError = runCatching {
                        JSONObject(responseText).optString("error").trim()
                    }.getOrNull()?.takeIf(String::isNotBlank)
                        ?: "Profile creation failed (HTTP ${res.code}). Please check your details and try again."
                    return@use null
                }
                lastLoginError = null
                return@use acceptSession(responseText)
            }
        }.getOrElse {
            lastLoginError = "Sign-in failed (network or server error)."
            null
        }
    }

    /** Create a company and its first owner; the Worker returns the first session. */
    fun createCompany(
        companyCode: String,
        legalName: String,
        username: String,
        password: String,
    ): com.example.pos.auth.SessionAuthPolicy.Session? {
        if (!configured) return null
        val body = com.example.pos.auth.SessionAuthPolicy.createCompanyBody(
            companyCode, legalName, username, password,
        )
        val req = Request.Builder()
            .url("$BASE/companies")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val created = com.example.pos.auth.SessionAuthPolicy.parseLogin(res.body?.string().orEmpty())
            if (created != null) {
                setActiveSession(created)
            }
            created
        }
    }

    /** Restore an encrypted session after process death, if one exists. */
    fun restoreSession(context: Context) {
        persistenceContext = context.applicationContext
        if (sessionToken != null) return
        val saved = SessionCredentialStore(context).load() ?: return
        if (saved.token.isBlank() || saved.username.isBlank() || saved.role.isBlank()) return
        val restored = SessionAuthPolicy.Session(
            token = saved.token,
            userId = saved.userId,
            username = saved.username,
            role = saved.role,
            displayName = saved.displayName,
            companyId = saved.companyId,
            refreshToken = saved.refreshToken,
        )
        sessionToken = restored.token
        session = restored
        lastLoginError = null
    }

    /** Rotate the session after device unlock, including when its access token expired. */
    fun refreshSessionAfterDeviceUnlock(): Boolean {
        return synchronized(sessionRefreshOperationLock) {
            if (!configured) return@synchronized false
            val accessToken = sessionToken ?: return@synchronized false
            val activeSession = session ?: return@synchronized false
            val refreshToken = activeSession.refreshToken
                ?: return@synchronized refreshLegacySession(accessToken, activeSession)
            val request = Request.Builder()
                .url("$BASE/auth/token/refresh")
                .header("Content-Type", "application/json")
                .post(SessionAuthPolicy.refreshTokenBody(refreshToken).toRequestBody(JSON))
                .build()
            runCatching {
                http.newCall(request).execute().use { response ->
                    if (response.code == 404) {
                        refreshLegacySession(accessToken, activeSession)
                    } else {
                        if (!response.isSuccessful) return@use false
                        val refreshed = SessionAuthPolicy.parseLogin(response.body?.string().orEmpty())
                            ?: return@use false
                        if (refreshed.userId != activeSession.userId ||
                            refreshed.companyId != activeSession.companyId ||
                            refreshed.refreshToken == null
                        ) return@use false
                        setActiveSession(refreshed.copy(lookupId = activeSession.lookupId))
                        true
                    }
                }
            }
                .getOrDefault(false)
        }
    }

    /** Upgrade older encrypted sessions by obtaining their first refresh token. */
    private fun refreshLegacySession(
        accessToken: String,
        activeSession: SessionAuthPolicy.Session,
    ): Boolean {
        val request = Request.Builder()
            .url("$BASE/auth/refresh")
            .header("Authorization", "Bearer $accessToken")
            .post("{}".toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                val payload = JSONObject(response.body?.string().orEmpty())
                val refreshToken = payload.optString("refresh_token")
                if (!refreshToken.matches(Regex("^[0-9a-f]{64}$"))) return@use false
                setActiveSession(activeSession.copy(refreshToken = refreshToken))
                true
            }
        }.getOrDefault(false)
    }

    /** Renew on app foreground, including phone-level fingerprint unlocks. */
    fun refreshSessionOnForeground(): Boolean {
        if (!configured || sessionToken == null) return false
        val now = System.currentTimeMillis()
        synchronized(sessionRefreshLock) {
            if (!SessionRefreshPolicy.shouldAttempt(
                    now,
                    sessionRefreshLastSuccessAtMs,
                    sessionRefreshLastAttemptAtMs,
                )
            ) return false
            sessionRefreshLastAttemptAtMs = now
        }
        val refreshed = refreshSessionAfterDeviceUnlock()
        if (refreshed) synchronized(sessionRefreshLock) {
            sessionRefreshLastSuccessAtMs = System.currentTimeMillis()
        }
        return refreshed
    }

    private val sessionRefreshLock = Any()
    private var sessionRefreshLastSuccessAtMs = 0L
    private var sessionRefreshLastAttemptAtMs = 0L

    /** Revoke the current session server-side and clear it locally. */
    fun logout(): Boolean {
        val t = sessionToken ?: return true
        persistenceContext?.let { context ->
            if (isSalesUser) {
                com.example.pos.geofence.PartyGeofenceManager.stopShift(context)
                runCatching { updatePartyGeofenceState(action = "shift_end") }
            }
        }
        val req = Request.Builder()
            .url("$BASE/auth/logout")
            .header("Authorization", "Bearer $t")
            .post("".toRequestBody(JSON))
            .build()
        val ok = runCatching { http.newCall(req).execute().use { it.isSuccessful } }.getOrDefault(false)
        sessionToken = null
        session = null
        synchronized(customerCache) { customerCache.clear() }
        persistenceContext?.let { SessionCredentialStore(it).clear() }
        return ok
    }

    /** Outcome of a register attempt, so the UI can message precisely. */
    enum class RegisterOutcome { CREATED, NEEDS_ADMIN, FAILED, NOT_CONFIGURED }

    /**
     * Create an account. The FIRST account on a fresh deployment becomes the
     * owner and registration is open; after that the server requires an
     * owner/admin session (403), which this app does not escalate to here.
     */
    fun register(username: String, password: String): RegisterOutcome {
        if (!configured) return RegisterOutcome.NOT_CONFIGURED
        val body = com.example.pos.auth.SessionAuthPolicy.credentialsBody(username, password)
        val req = Request.Builder()
            .url("$BASE/auth/register")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return http.newCall(req).execute().use { res ->
            when {
                res.isSuccessful -> RegisterOutcome.CREATED
                res.code == 403 -> RegisterOutcome.NEEDS_ADMIN
                else -> RegisterOutcome.FAILED
            }
        }
    }

    /** The merchant UPI VPA + payee name currently configured on the server. */
    data class MerchantUpi(val vpa: String, val name: String)

    /** Read the merchant UPI settings (via /shop, which the till token can read). */
    fun fetchMerchantUpi(): MerchantUpi? {
        if (!configured) return null
        val req = Request.Builder().url("$BASE/shop").auth().build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val o = JSONObject(res.body?.string().orEmpty())
            MerchantUpi(o.optString("merchant_upi_vpa", ""), o.optString("merchant_upi_name", ""))
        }
    }

    /**
     * Set the merchant UPI VPA + payee name. Writing settings is admin-gated,
     * so this uses the SESSION token (the user must be signed in as owner/admin).
     * Returns true on success; false if not signed in or the server rejects it
     * (e.g. a malformed VPA → 400).
     */
    fun updateMerchantUpi(vpa: String, name: String): Boolean {
        val t = sessionToken ?: return false
        val body = JSONObject()
            .put("merchant_upi_vpa", vpa)
            .put("merchant_upi_name", name)
            .toString()
        val req = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .put(body.toRequestBody(JSON))
            .build()
        return runCatching { http.newCall(req).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    /**
     * Pull the catalog for local caching. Throws on network/HTTP failure.
     *
     * Reads /items rather than /products: the legacy route reports a large
     * sentinel stock for services so that older builds can still sell them, and
     * carries no GST rate, HSN, entry code or image. This client needs all of
     * those, and gets an honest null stock for a service.
     */
    fun fetchProducts(includeInactive: Boolean = false): List<ProductEntity> {
        val suffix = if (includeInactive) "?all=1" else ""
        val req = Request.Builder().url("$BASE/items$suffix").auth().build()

        http.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            require(res.isSuccessful) { "items ${res.code}: $body" }

            val arr = JSONArray(body)
            val rows = List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val active = o.optInt("is_active", 1) == 1
                active to ProductEntity(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    pricePaise = o.getInt("price_paise"),
                    // null, not 0: a service has no stock rather than none left.
                    stockMilli = if (o.isNull("stock")) null else
                        StockQuantityPolicy.parseMilli(o.get("stock").toString()),
                    kind = o.optString("kind", "good"),
                    taxCode = o.optString("tax_code", ""),
                    gstRateBps = o.optInt("gst_rate_bps", 0),
                    unit = o.optString("unit", "PCS"),
                    primaryUnitLabel = o.optString("primary_unit_label", o.optString("unit", "PCS")),
                    secondaryUnitLabel = o.optString("secondary_unit_label", ""),
                    secondaryUnitUqc = o.optString("secondary_unit_uqc", ""),
                    secondaryToPrimaryMilli = if (o.isNull("secondary_to_primary_milli")) null else o.optLong("secondary_to_primary_milli"),
                    priceMode = o.optStringOrNull("price_mode"),
                    code = o.optStringOrNull("code"),
                    barcode = o.optStringOrNull("barcode"),
                    category = com.example.pos.item.ItemCategoryPolicy.normalize(o.optString("category", "general")),
                    imageKey = o.optStringOrNull("image_key"),
                    purchasePricePaise = if (o.isNull("purchase_price_paise")) null
                        else o.optLong("purchase_price_paise").takeIf { it >= 0 },
                )
            }
            return rows.filter { (active, _) -> active != includeInactive }.map { it.second }
        }
    }

    /** Current company-scoped FIFO stock by godown; values come from the Worker, not client arithmetic. */
    fun fetchItemLocationStockSnapshot(): ItemLocationStockSnapshot? {
        val request = Request.Builder().url("$BASE/items/location-stock").auth().build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = JSONObject(response.body?.string().orEmpty())
                val locationsJson = body.optJSONArray("locations") ?: JSONArray()
                val stockJson = body.optJSONArray("items") ?: JSONArray()
                val locations = List(locationsJson.length()) { index ->
                    val row = locationsJson.getJSONObject(index)
                    StockLocation(
                        id = row.getString("id"),
                        name = row.optString("name", ""),
                        active = row.optInt("is_active", 1) == 1,
                    )
                }
                val items = List(stockJson.length()) { index ->
                    val row = stockJson.getJSONObject(index)
                    ItemLocationStock(
                        itemId = row.getString("item_id"),
                        locationId = row.getString("location_id"),
                        quantityMilli = StockQuantityPolicy.parseMilli(row.optString("stock_qty", "0")),
                        valuePaise = row.optLong("stock_value_paise"),
                    )
                }
                ItemLocationStockSnapshot(locations, items)
            }
        }.getOrNull()
    }

    /** Download saved opening vouchers for the signed-in admin's company. */
    fun fetchOfflineOpeningVouchers(): List<OfflineOpeningVoucher>? {
        if (!signedIn || !isAdmin) return null
        val scope = currentCompanyId?.takeIf(String::isNotBlank) ?: return null
        val vouchers = ArrayList<OfflineOpeningVoucher>()
        var afterId = 0L
        var pageCount = 0
        while (true) {
            if (scope != currentCompanyId || ++pageCount > MAX_OFFLINE_OPENING_VOUCHER_PAGES) return null
            val payload = fetchReport("/offline/opening-vouchers?after_id=$afterId") ?: return null
            val page = runCatching {
                val body = JSONObject(payload)
                require(body.getString("company_id") == scope) { "Opening voucher company mismatch" }
                val rows = body.getJSONArray("vouchers")
                val pageSize = body.getInt("page_size")
                require(pageSize == OFFLINE_OPENING_VOUCHER_PAGE_SIZE && rows.length() <= pageSize) {
                    "Opening voucher page size is invalid"
                }
                val parsed = List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    val id = row.getLong("id")
                    require(id > afterId) { "Opening voucher page is not strictly ordered" }
                    val linesJson = row.getJSONArray("lines")
                    require(linesJson.length() >= 2) { "Opening voucher has too few lines" }
                    val lines = List(linesJson.length()) { lineIndex ->
                        val line = linesJson.getJSONObject(lineIndex)
                        com.example.pos.ledger.LocalJournalLine(
                            line.getString("account_code"),
                            line.getLong("debit_paise"),
                            line.getLong("credit_paise"),
                        )
                    }
                    com.example.pos.ledger.LocalLedgerPostingPolicy.validate(lines)
                    OfflineOpeningVoucher(
                        id, row.getString("type"), if (row.isNull("ref")) null else row.getString("ref"),
                        row.getString("narration"), row.getString("date"), lines,
                    )
                }
                val nextId = if (body.isNull("next_after_id")) null else body.getLong("next_after_id")
                require(nextId == null || parsed.size == pageSize) { "Opening voucher page is incomplete" }
                require(nextId == null || (parsed.isNotEmpty() && nextId == parsed.last().id && nextId > afterId)) {
                    "Opening voucher cursor is invalid"
                }
                parsed to nextId
            }.getOrNull() ?: return null
            vouchers.addAll(page.first)
            if (vouchers.size > MAX_OFFLINE_OPENING_VOUCHERS) return null
            afterId = page.second ?: break
        }
        return vouchers.takeIf { scope == currentCompanyId }
    }

    /** Download the immutable effective product-rate history needed for offline POS invoices. */
    fun fetchOfflineProductGstRates(): List<LocalProductGstRateEntity>? {
        if (!signedIn || !isAdmin) return null
        val scope = currentCompanyId?.takeIf(String::isNotBlank) ?: return null
        val rates = ArrayList<LocalProductGstRateEntity>()
        var afterId = 0L
        var pageCount = 0
        while (true) {
            if (scope != currentCompanyId || ++pageCount > MAX_OFFLINE_GST_RATE_PAGES) return null
            val payload = fetchReport("/offline/gst-rates?after_id=$afterId") ?: return null
            val page = runCatching {
                val body = JSONObject(payload)
                require(body.getString("company_id") == scope) { "GST rate company mismatch" }
                val rows = body.getJSONArray("rates")
                val pageSize = body.getInt("page_size")
                require(pageSize == OFFLINE_GST_RATE_PAGE_SIZE && rows.length() <= pageSize) {
                    "GST rate page size is invalid"
                }
                val parsed = List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    val id = row.getLong("id")
                    require(id > afterId) { "GST rate page is not strictly ordered" }
                    val productId = row.getString("product_id").also { require(it.isNotBlank()) }
                    val effectiveFrom = row.getString("effective_from")
                    require(effectiveFrom.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) &&
                        java.time.LocalDate.parse(effectiveFrom).toString() == effectiveFrom) {
                        "GST rate effective date is invalid"
                    }
                    val rate = row.getInt("gst_rate_bps")
                    require(rate >= 0) { "GST rate must be non-negative" }
                    LocalProductGstRateEntity(scope, productId, rate, effectiveFrom)
                }
                val nextId = if (body.isNull("next_after_id")) null else body.getLong("next_after_id")
                require((parsed.size == pageSize) == (nextId != null)) { "GST rate page is incomplete" }
                require(nextId == null || (nextId > afterId && parsed.isNotEmpty())) { "GST rate cursor is invalid" }
                parsed to nextId
            }.getOrNull() ?: return null
            rates.addAll(page.first)
            if (rates.size > 100_000) return null
            afterId = page.second ?: break
        }
        if (scope != currentCompanyId) return null
        return rates.takeIf { it.map { row -> row.productId to row.effectiveFrom }.distinct().size == it.size }
    }

    /**
     * Download every costed FIFO lot for the signed-in admin's company. This
     * is bootstrap data for Room; once local posting is enabled, the sale flow
     * must use Room for availability and cost calculations.
     */
    fun fetchOfflineFifoLots(): List<LocalFifoLotEntity>? {
        if (!signedIn || !isAdmin) return null
        val scope = currentCompanyId?.takeIf(String::isNotBlank) ?: return null
        val lots = ArrayList<LocalFifoLotEntity>()
        var afterId = 0L
        var pageCount = 0

        while (true) {
            if (scope != currentCompanyId) return null
            if (++pageCount > MAX_OFFLINE_STOCK_LOT_PAGES) return null
            val payload = fetchReport("/offline/stock-lots?after_id=$afterId") ?: return null
            val page = runCatching {
                val body = JSONObject(payload)
                val rows = body.getJSONArray("lots")
                val pageSize = body.getInt("page_size")
                require(pageSize == OFFLINE_STOCK_LOT_PAGE_SIZE && rows.length() <= pageSize) {
                    "FIFO lot page size is invalid"
                }
                val parsed = List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    val id = row.getLong("id")
                    require(id > afterId) { "FIFO lot page is not strictly ordered" }
                    LocalFifoLotEntity(
                        scope = scope,
                        lotId = id,
                        productId = row.getString("product_id"),
                        locationId = if (row.isNull("location_id")) null else row.getString("location_id"),
                        qtyRemainingMilli = row.getLong("qty_remaining_milli"),
                        costRemainingPaise = row.getLong("cost_remaining_paise"),
                        receivedAt = row.getString("received_at"),
                    )
                }
                val nextId = if (body.isNull("next_after_id")) null else body.getLong("next_after_id")
                require((parsed.size == pageSize) == (nextId != null)) {
                    "FIFO lot page is incomplete"
                }
                require(nextId == null || (parsed.isNotEmpty() && nextId == parsed.last().lotId && nextId > afterId)) {
                    "FIFO lot page cursor is invalid"
                }
                parsed to nextId
            }.getOrNull() ?: return null

            lots.addAll(page.first)
            if (lots.size > MAX_OFFLINE_STOCK_LOTS) return null
            val nextId = page.second ?: break
            afterId = nextId
        }

        if (scope != currentCompanyId) return null
        return runCatching { com.example.pos.ledger.LocalFifoLotSnapshotPolicy.validate(scope, lots) }
            .getOrNull()
    }

    /** Fetch the trusted invoice sequence seed before offline local posting begins. */
    fun fetchOfflineInvoiceCounter(businessDate: String): OfflineInvoiceCounter? {
        if (!signedIn || !isAdmin || !businessDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return null
        val scope = currentCompanyId?.takeIf(String::isNotBlank) ?: return null
        val payload = fetchReport("/offline/invoice-counter?business_date=$businessDate") ?: return null
        if (scope != currentCompanyId) return null
        return runCatching {
            val body = JSONObject(payload)
            val responseDate = body.getString("business_date")
            val financialYear = body.getString("financial_year")
            val financialYearStart = body.getString("fy_start")
            val series = body.getString("series")
            val nextNumber = body.getLong("next_number")
            val paymentInSeries = body.getString("payment_in_series")
            val paymentInNextNumber = body.getLong("payment_in_next_number")
            val creditNoteSeries = body.getString("credit_note_series")
            val creditNoteNextNumber = body.getLong("credit_note_next_number")
            val settings = body.getJSONObject("bill_settings")
            val billSettings = OfflineBillSettings(
                legalName = settings.getString("legal_name"),
                address = settings.getString("address"),
                phone = settings.getString("phone"),
                gstin = settings.getString("gstin"),
                registration = settings.getString("gst_registration"),
                format = settings.getString("bill_format"),
                printTimeOnInvoices = settings.getBoolean("print_time_on_invoices"),
                printPartyName = settings.getBoolean("print_party_name_on_invoices"),
                printPlaceOfSupply = settings.getBoolean("print_place_of_supply_enabled"),
                countLabel = settings.getString("count_label"),
                footer = settings.getString("bill_footer"),
                footerEnabled = settings.getBoolean("bill_footer_enabled"),
            )
            require(responseDate == businessDate)
            require(financialYear.matches(Regex("\\d{2}-\\d{2}")))
            require(financialYearStart.matches(Regex("(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])")))
            require(series.matches(Regex("[A-Za-z0-9/-]{1,5}")))
            require(nextNumber in 1..9_007_199_254_740_991L)
            require(paymentInSeries.matches(Regex("[A-Za-z0-9/-]{1,5}")))
            require(paymentInNextNumber in 1..9_007_199_254_740_991L)
            require(creditNoteSeries.matches(Regex("[A-Za-z0-9/-]{1,5}")))
            require(creditNoteSeries.length + 11 <= 16)
            require(creditNoteNextNumber in 1..9_007_199_254_740_991L)
            OfflineInvoiceCounter(scope, responseDate, financialYear, financialYearStart, series, nextNumber, billSettings, paymentInSeries, paymentInNextNumber, creditNoteSeries, creditNoteNextNumber)
        }.getOrNull()
    }

    /** Fetch the server's next journal number and FY-lock state for local bootstrap. */
    fun fetchOfflineJournalCounter(businessDate: String): OfflineJournalCounter? {
        if (!signedIn || !isAdmin || !businessDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return null
        val scope = currentCompanyId?.takeIf(String::isNotBlank) ?: return null
        val payload = fetchReport("/offline/journal-counter?business_date=$businessDate") ?: return null
        if (scope != currentCompanyId) return null
        return runCatching {
            val body = JSONObject(payload)
            val responseDate = body.getString("business_date")
            val financialYear = body.getString("financial_year")
            val financialYearStart = body.getString("fy_start")
            val nextNumber = body.getLong("next_number")
            require(responseDate == businessDate)
            require(financialYear.matches(Regex("\\d{2}-\\d{2}")))
            require(financialYearStart.matches(Regex("(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])")))
            require(nextNumber in 1..9_007_199_254_740_991L)
            OfflineJournalCounter(
                companyId = scope,
                businessDate = responseDate,
                financialYear = financialYear,
                financialYearStart = financialYearStart,
                nextNumber = nextNumber,
                isLocked = body.getBoolean("is_locked"),
            )
        }.getOrNull()
    }

    /** Fetch the saved company-scoped item fields for details and editing. */
    fun fetchItemDetails(itemId: String): JSONObject? {
        val encodedId = java.net.URLEncoder.encode(itemId, "UTF-8").replace("+", "%20")
        val req = Request.Builder().url("$BASE/items/$encodedId").auth().build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                JSONObject(res.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    /** Patch item master fields; no stock quantity or ledger balance is changed. */
    fun updateItem(itemId: String, fields: JSONObject): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val encodedId = java.net.URLEncoder.encode(itemId, "UTF-8").replace("+", "%20")
        return sessionPatch("/items/$encodedId", fields.toString())
    }

    /** Toggle item availability while preserving its stock lots and valuation. */
    fun setItemActive(itemId: String, active: Boolean): WriteResult {
        return updateItem(itemId, JSONObject().put("is_active", active))
    }

    /** Delete an item through the server's soft-delete guard; stock/history stay intact. */
    fun deleteItem(itemId: String): WriteResult {
        val encodedId = java.net.URLEncoder.encode(itemId, "UTF-8").replace("+", "%20")
        return sessionDelete("/items/$encodedId")
    }

    /**
     * optString() returns "" for JSON null, which would turn an absent barcode
     * into an empty string that then matches an empty search term.
     */
    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).ifEmpty { null }

    /**
     * URL for an item's tile image.
     *
     * The token rides in the query string because an ImageView load cannot set an
     * Authorization header. It leaks nothing new — this token is already
     * extractable from the APK, which is why it only opens catalog-read and
     * sale-insert.
     */
    fun imageUrl(imageKey: String): String = "$BASE/images/$imageKey?t=$TOKEN&v=$itemImageUrlRevision"

    /** Upload a downscaled JPEG to the existing company-scoped item-image route. */
    fun uploadItemImage(itemId: String, bytes: ByteArray): WriteResult {
        val token = sessionToken ?: return WriteResult.NotSignedIn
        if (bytes.isEmpty() || bytes.size > 1_900_000) {
            return WriteResult.Rejected(413, "Image must be smaller than 2 MB")
        }
        val encodedId = java.net.URLEncoder.encode(itemId, "UTF-8").replace("+", "%20")
        val request = Request.Builder()
            .url("$BASE/items/$encodedId/image")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "image/jpeg")
            .post(bytes.toRequestBody("image/jpeg".toMediaType()))
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    itemImageUrlRevision = maxOf(System.currentTimeMillis(), itemImageUrlRevision + 1)
                    WriteResult.Ok
                }
                else {
                    val message = runCatching {
                        JSONObject(response.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(response.code, message.ifBlank { "server error ${response.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    /**
     * Shop-wide display settings: pricing mode and whether to round.
     *
     * Needed to draw a correct cart. Guessing "inclusive" at an exclusive-pricing
     * shop understates every total on screen by the tax, so the counter would
     * quote one figure and the bill would print a higher one.
     *
     * Returns null on any failure, and the caller keeps whatever it had — a
     * network blip must not silently change how prices are read.
     */
    fun fetchShop(): Shop? {
        val requestedScope = currentCompanyId to currentSessionScopeId
        val req = Request.Builder().url("$BASE/shop").auth().build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val payload = res.body?.string().orEmpty()
            val shop = parseShopSnapshot(payload) ?: return@use null
            if (requestedScope.first != null && shop.companyId != requestedScope.first) return@use null
            if (requestedScope == (currentCompanyId to currentSessionScopeId)) {
                cachedShop = shop
                cachedShopScope = requestedScope
            }
            shop
        }
    }

    /** Decode a persisted safe shop response only when Room and payload scopes agree. */
    fun restoreShopSnapshot(scope: String, snapshot: LocalShopSnapshotEntity): Shop? {
        val valid = runCatching { LocalShopSnapshotPolicy.validate(scope, snapshot) }.getOrNull() ?: return null
        val shop = parseShopSnapshot(valid.settingsJson) ?: return null
        if (shop.companyId != scope) return null
        if (scope == currentCompanyId) {
            cachedShop = shop
            cachedShopScope = currentCompanyId to currentSessionScopeId
        }
        return shop
    }

    private fun parseShopSnapshot(payload: String): Shop? {
        val o = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        val companyId = o.optString("company_id").trim().takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val bill = o.optJSONObject("offline_bill_settings")
        return Shop(
            priceMode = o.optString("price_mode", "inclusive"),
            roundOff = o.optBoolean("round_off_enabled", true),
            registration = o.optString("gst_registration", "regular"),
            billFormat = o.optString("bill_format", "58mm"),
            legalName = o.optString("legal_name", ""),
            companyCode = o.optStringOrNull("company_code"),
            displayPurchasePrice = o.optBoolean("display_purchase_price", true),
            barcodeScanningEnabled = o.optBoolean("barcode_scanning_enabled", true),
            printTimeOnInvoices = o.optBoolean("print_time_on_invoices", true),
            billFooter = o.optString("bill_footer", ""),
            billFooterEnabled = o.optBoolean("bill_footer_enabled", true),
            cashSaleDefault = o.optBoolean("cash_sale_default", true),
            invoicePreviewEnabled = o.optBoolean("invoice_preview_enabled", false),
            printPartyNameOnInvoices = o.optBoolean("print_party_name_on_invoices", true),
            addTimeOnTransactions = o.optBoolean("add_time_on_transactions", false),
            showLastFiveSalePrices = o.optBoolean("show_last_five_sale_prices", false),
            shareTransactionAs = o.optString("share_transaction_as", "html"),
            paymentTermsEnabled = o.optBoolean("payment_terms_enabled", false),
            customerPoDetailsEnabled = o.optBoolean("customer_po_details_enabled", false),
            additionalDetailsEnabled = o.optBoolean("additional_details_enabled", false),
            transportationDetailsEnabled = o.optBoolean("transportation_details_enabled", false),
            ewayBillNumberEnabled = o.optBoolean("eway_bill_number_enabled", false),
            printPlaceOfSupplyEnabled = o.optBoolean("print_place_of_supply_enabled", true),
            countLabel = o.optString("count_label", com.example.pos.ui.CountDisplayPolicy.DEFAULT_LABEL),
            transactionDiscountEnabled = o.optBoolean("transaction_discount_enabled", false),
            discountDuringPaymentEnabled = o.optBoolean("discount_during_payment_enabled", false),
            linkPaymentsToInvoicesEnabled = o.optBoolean("link_payments_to_invoices_enabled", true),
            showProfitWhileSelling = o.optBoolean("show_profit_while_selling", false),
            companyId = companyId,
            stateCode = o.optString("state_code").trim().takeIf { it.isNotEmpty() && it != "null" },
            invoiceSeries = o.optString("offline_invoice_series").trim().takeIf { it.isNotEmpty() },
            paymentInSeries = o.optString("payment_in_series", "RCV").trim().takeIf { it.isNotEmpty() } ?: "RCV",
            financialYearStart = o.optString("financial_year_start").trim().takeIf { it.isNotEmpty() },
            sellerAddress = bill?.optString("address")?.takeIf(String::isNotBlank),
            sellerPhone = bill?.optString("phone")?.takeIf(String::isNotBlank),
            sellerGstin = bill?.optString("gstin")?.takeIf(String::isNotBlank),
            snapshotJson = payload,
        )
    }

    /** Save the company's default printed bill paper size; the Worker validates the allowed formats. */
    fun updateBillFormat(format: String): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        val body = JSONObject().put("bill_format", format).toString()
        val req = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .put(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) WriteResult.Ok
                else {
                    val message = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, message.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    /** Update the existing company price-mode and invoice round-off preferences. */
    fun updateTransactionCalculationSettings(
        priceMode: String? = null,
        roundOffEnabled: Boolean? = null,
        displayPurchasePrice: Boolean? = null,
        barcodeScanningEnabled: Boolean? = null,
        printTimeOnInvoices: Boolean? = null,
        billFooterEnabled: Boolean? = null,
        billFooter: String? = null,
        cashSaleDefault: Boolean? = null,
        invoicePreviewEnabled: Boolean? = null,
        printPartyNameOnInvoices: Boolean? = null,
        addTimeOnTransactions: Boolean? = null,
        showLastFiveSalePrices: Boolean? = null,
        shareTransactionAs: String? = null,
        paymentTermsEnabled: Boolean? = null,
        customerPoDetailsEnabled: Boolean? = null,
        additionalDetailsEnabled: Boolean? = null,
        transportationDetailsEnabled: Boolean? = null,
        printPlaceOfSupplyEnabled: Boolean? = null,
        ewayBillNumberEnabled: Boolean? = null,
        countLabel: String? = null,
        transactionDiscountEnabled: Boolean? = null,
        showProfitWhileSelling: Boolean? = null,
        discountDuringPaymentEnabled: Boolean? = null,
        linkPaymentsToInvoicesEnabled: Boolean? = null,
    ): WriteResult {
        val token = sessionToken ?: return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required")
        if (priceMode != null && priceMode !in setOf("inclusive", "exclusive")) {
            return WriteResult.Rejected(400, "Price mode is invalid")
        }
        val normalizedCountLabel = countLabel?.let { com.example.pos.ui.CountDisplayPolicy.normalizeLabel(it) }
        if (countLabel != null && normalizedCountLabel == null) {
            return WriteResult.Rejected(400, "Count label must contain 1 to 30 characters")
        }
        if (priceMode == null && roundOffEnabled == null && displayPurchasePrice == null &&
            barcodeScanningEnabled == null && printTimeOnInvoices == null &&
            billFooterEnabled == null && billFooter == null && cashSaleDefault == null &&
            invoicePreviewEnabled == null && printPartyNameOnInvoices == null &&
            addTimeOnTransactions == null && showLastFiveSalePrices == null && shareTransactionAs == null &&
            paymentTermsEnabled == null && customerPoDetailsEnabled == null && additionalDetailsEnabled == null &&
            transportationDetailsEnabled == null && printPlaceOfSupplyEnabled == null &&
            ewayBillNumberEnabled == null && countLabel == null && transactionDiscountEnabled == null &&
            showProfitWhileSelling == null && discountDuringPaymentEnabled == null &&
            linkPaymentsToInvoicesEnabled == null
        ) {
            return WriteResult.Rejected(400, "No transaction setting was provided")
        }
        val body = JSONObject().apply {
            priceMode?.let { put("price_mode", it) }
            roundOffEnabled?.let { put("round_off_enabled", it) }
            displayPurchasePrice?.let { put("display_purchase_price", it) }
            barcodeScanningEnabled?.let { put("barcode_scanning_enabled", it) }
            printTimeOnInvoices?.let { put("print_time_on_invoices", it) }
            billFooterEnabled?.let { put("bill_footer_enabled", it) }
            billFooter?.let { put("bill_footer", it) }
            cashSaleDefault?.let { put("cash_sale_default", it) }
            invoicePreviewEnabled?.let { put("invoice_preview_enabled", it) }
            printPartyNameOnInvoices?.let { put("print_party_name_on_invoices", it) }
            addTimeOnTransactions?.let { put("add_time_on_transactions", it) }
            showLastFiveSalePrices?.let { put("show_last_five_sale_prices", it) }
            shareTransactionAs?.let { put("share_transaction_as", it) }
            paymentTermsEnabled?.let { put("payment_terms_enabled", it) }
            customerPoDetailsEnabled?.let { put("customer_po_details_enabled", it) }
            additionalDetailsEnabled?.let { put("additional_details_enabled", it) }
            transportationDetailsEnabled?.let { put("transportation_details_enabled", it) }
            printPlaceOfSupplyEnabled?.let { put("print_place_of_supply_enabled", it) }
            ewayBillNumberEnabled?.let { put("eway_bill_number_enabled", it) }
            normalizedCountLabel?.let { put("count_label", it) }
            transactionDiscountEnabled?.let { put("transaction_discount_enabled", it) }
            showProfitWhileSelling?.let { put("show_profit_while_selling", it) }
            discountDuringPaymentEnabled?.let { put("discount_during_payment_enabled", it) }
            linkPaymentsToInvoicesEnabled?.let { put("link_payments_to_invoices_enabled", it) }
        }.toString()
        val req = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .put(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) {
                    val scope = currentCompanyId to currentSessionScopeId
                    cachedShop?.takeIf { cachedShopScope == scope }?.let { current ->
                        cachedShop = current.copy(
                            priceMode = priceMode ?: current.priceMode,
                            roundOff = roundOffEnabled ?: current.roundOff,
                            displayPurchasePrice = displayPurchasePrice ?: current.displayPurchasePrice,
                            barcodeScanningEnabled = barcodeScanningEnabled ?: current.barcodeScanningEnabled,
                            printTimeOnInvoices = printTimeOnInvoices ?: current.printTimeOnInvoices,
                            billFooterEnabled = billFooterEnabled ?: current.billFooterEnabled,
                            billFooter = billFooter ?: current.billFooter,
                            cashSaleDefault = cashSaleDefault ?: current.cashSaleDefault,
                            invoicePreviewEnabled = invoicePreviewEnabled ?: current.invoicePreviewEnabled,
                            printPartyNameOnInvoices = printPartyNameOnInvoices ?: current.printPartyNameOnInvoices,
                            addTimeOnTransactions = addTimeOnTransactions ?: current.addTimeOnTransactions,
                            showLastFiveSalePrices = showLastFiveSalePrices ?: current.showLastFiveSalePrices,
                            shareTransactionAs = shareTransactionAs ?: current.shareTransactionAs,
                            paymentTermsEnabled = paymentTermsEnabled ?: current.paymentTermsEnabled,
                            customerPoDetailsEnabled = customerPoDetailsEnabled ?: current.customerPoDetailsEnabled,
                            additionalDetailsEnabled = additionalDetailsEnabled ?: current.additionalDetailsEnabled,
                            transportationDetailsEnabled = transportationDetailsEnabled ?: current.transportationDetailsEnabled,
                            printPlaceOfSupplyEnabled = printPlaceOfSupplyEnabled ?: current.printPlaceOfSupplyEnabled,
                            ewayBillNumberEnabled = ewayBillNumberEnabled ?: current.ewayBillNumberEnabled,
                            countLabel = normalizedCountLabel ?: current.countLabel,
                            transactionDiscountEnabled = transactionDiscountEnabled ?: current.transactionDiscountEnabled,
                            showProfitWhileSelling = showProfitWhileSelling ?: current.showProfitWhileSelling,
                            discountDuringPaymentEnabled = discountDuringPaymentEnabled ?: current.discountDuringPaymentEnabled,
                            linkPaymentsToInvoicesEnabled = linkPaymentsToInvoicesEnabled ?: current.linkPaymentsToInvoicesEnabled,
                        )
                    }
                    WriteResult.Ok
                }
                else {
                    val message = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, message.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    /**
     * Reads private-distribution update metadata. The caller downloads only
     * checksum-bearing APKs and lets Android handle the user-confirmed install.
     */
    fun fetchClientUpdate(): ClientUpdate? = runCatching {
        if (!configured) return@runCatching null
        val req = Request.Builder().url("$BASE/client-update").auth().build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val o = JSONObject(res.body?.string().orEmpty())
            if (o.optInt("schema_version", 0) != 1) return@use null

            val latestCode = o.optInt("latest_version_code", 0)
            val minimumCode = o.optInt("minimum_version_code", 0)
            val versionName = o.optString("latest_version_name", "").trim()
            val downloadUrl = o.optString("download_url", "").trim()
            val sha256 = o.optString("sha256", "").trim().lowercase()
            val releaseNotes = o.optString("release_notes", "").trim().take(2_000)
            val announcementVersion = o.optInt("announcement_version", 0)
            val announcementTitle = o.optString("announcement_title", "").trim().take(80)
            val announcementMessage = o.optString("announcement_message", "").trim().take(500)
            val hasAnnouncement = announcementVersion > 0 &&
                announcementTitle.isNotBlank() && announcementMessage.isNotBlank()
            val hasUpdate = latestCode > 0 &&
                minimumCode >= 0 &&
                minimumCode <= latestCode &&
                versionName.isNotBlank() &&
                isSafeDownloadUrl(downloadUrl)
            if (
                !hasUpdate && !hasAnnouncement
            ) return@use null

            ClientUpdate(
                latestVersionCode = if (hasUpdate) latestCode else 0,
                latestVersionName = versionName.take(64),
                minimumVersionCode = if (hasUpdate) minimumCode else 0,
                downloadUrl = if (hasUpdate) downloadUrl else "",
                sha256 = if (sha256.matches(Regex("^[a-f0-9]{64}$"))) sha256 else "",
                releaseNotes = releaseNotes,
                announcementVersion = if (hasAnnouncement) announcementVersion else 0,
                announcementTitle = if (hasAnnouncement) announcementTitle else "",
                announcementMessage = if (hasAnnouncement) announcementMessage else "",
            )
        }
    }.getOrNull()

    private fun isSafeDownloadUrl(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null
    }.getOrDefault(false)

    /** Fetch the signed APK into private cache and verify its published digest before install. */
    fun downloadClientUpdate(context: Context, update: ClientUpdate): File? {
        if (!update.sha256.matches(Regex("^[a-f0-9]{64}$"))) return null
        val updateUri = runCatching { java.net.URI(update.downloadUrl) }.getOrNull() ?: return null
        val apiUri = runCatching { java.net.URI(BASE) }.getOrNull() ?: return null
        if (updateUri.scheme != "https" || updateUri.host != apiUri.host || updateUri.userInfo != null) return null
        val request = Request.Builder().url(update.downloadUrl)
            .auth().build()
        val directory = File(context.cacheDir, "updates")
        if (!directory.exists() && !directory.mkdirs()) return null
        val apk = File(directory, "hisab-update.apk")
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                if (body.contentLength() > 100L * 1024 * 1024) return@use null
                val digest = MessageDigest.getInstance("SHA-256")
                body.byteStream().use { input ->
                    FileOutputStream(apk).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 100L * 1024 * 1024) error("APK is too large")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (actual != update.sha256 || apk.length() == 0L) error("APK checksum mismatch")
                apk
            }
        }.getOrNull().also { result -> if (result == null) apk.delete() }
    }

    /**
     * `registration` decides whether the till charges tax at all. A composition
     * or unregistered dealer must show no tax, or the counter quotes a figure the
     * bill contradicts.
     */
    data class Shop(
        val priceMode: String,
        val roundOff: Boolean,
        val billFormat: String,
        val registration: String = "regular",
        val legalName: String = "",
        val companyCode: String? = null,
        val displayPurchasePrice: Boolean = true,
        val barcodeScanningEnabled: Boolean = true,
        val printTimeOnInvoices: Boolean = true,
        val billFooter: String = "",
        val billFooterEnabled: Boolean = true,
        val cashSaleDefault: Boolean = true,
        val invoicePreviewEnabled: Boolean = false,
        val printPartyNameOnInvoices: Boolean = true,
        val addTimeOnTransactions: Boolean = false,
        val showLastFiveSalePrices: Boolean = false,
        val shareTransactionAs: String = "html",
        val paymentTermsEnabled: Boolean = false,
        val customerPoDetailsEnabled: Boolean = false,
        val additionalDetailsEnabled: Boolean = false,
        val transportationDetailsEnabled: Boolean = false,
        val ewayBillNumberEnabled: Boolean = false,
        val printPlaceOfSupplyEnabled: Boolean = true,
        val countLabel: String = com.example.pos.ui.CountDisplayPolicy.DEFAULT_LABEL,
        val transactionDiscountEnabled: Boolean = false,
        val showProfitWhileSelling: Boolean = false,
        val discountDuringPaymentEnabled: Boolean = false,
        val linkPaymentsToInvoicesEnabled: Boolean = true,
        val companyId: String? = null,
        val stateCode: String? = null,
        val invoiceSeries: String? = null,
        val paymentInSeries: String = "RCV",
        val financialYearStart: String? = null,
        val sellerAddress: String? = null,
        val sellerPhone: String? = null,
        val sellerGstin: String? = null,
        val snapshotJson: String = "{}",
    )

    data class SaleProfitPreviewLine(val productId: String, val quantity: String, val taxablePaise: Long)
    data class SaleProfitPreview(
        val goodsRevenuePaise: Long,
        val fifoCostPaise: Long,
        val estimatedGoodsGrossProfitPaise: Long,
        val excludedServiceLines: Int,
    )

    /** Admin-only and read-only; the Worker plans FIFO cost without posting or consuming it. */
    fun previewSaleProfit(lines: List<SaleProfitPreviewLine>): SaleProfitPreview? {
        val token = sessionToken ?: return null
        if (!isAdmin || lines.isEmpty() || lines.size > 200) return null
        val rows = JSONArray().apply {
            lines.forEach { line ->
                put(JSONObject().put("product_id", line.productId).put("qty", line.quantity)
                    .put("taxable_paise", line.taxablePaise))
            }
        }
        val req = Request.Builder().url("$BASE/reports/sale-profit-preview")
            .header("Authorization", "Bearer $token")
            .post(JSONObject().put("lines", rows).toString().toRequestBody(JSON)).build()
        return runCatching {
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = JSONObject(response.body?.string().orEmpty())
                SaleProfitPreview(
                    goodsRevenuePaise = body.getLong("goods_revenue_paise"),
                    fifoCostPaise = body.getLong("fifo_cost_paise"),
                    estimatedGoodsGrossProfitPaise = body.getLong("estimated_goods_gross_profit_paise"),
                    excludedServiceLines = body.optInt("excluded_service_lines"),
                )
            }
        }.getOrNull()
    }

    data class RecentItemSalePrice(
        val soldAt: String,
        val invoiceNo: String?,
        val quantity: String,
        val pricePaise: Long,
    )

    fun fetchRecentItemSalePrices(itemId: String): List<RecentItemSalePrice>? {
        val request = Request.Builder()
            .url("$BASE/items/${java.net.URLEncoder.encode(itemId, "UTF-8")}/recent-sales")
            .auth().build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val rows = JSONObject(response.body?.string().orEmpty()).optJSONArray("recent_sales") ?: JSONArray()
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    RecentItemSalePrice(
                        soldAt = row.optString("sold_at", ""),
                        invoiceNo = row.optString("invoice_no").takeUnless { it.isBlank() || it == "null" },
                        quantity = row.optString("qty", "0"),
                        pricePaise = row.optLong("price_paise"),
                    )
                }
            }
        }.getOrNull()
    }

    data class CompanyProfile(val companyId: String, val legalName: String, val companyCode: String?)

    data class BusinessCardProfile(
        val legalName: String,
        val companyCode: String?,
        val phone: String?,
        val phone2: String?,
        val email: String?,
        val address: String?,
        val pincode: String?,
        val description: String?,
        val gstin: String?,
        val showGstin: Boolean,
        val stateCode: String?,
        val gstRegistration: String,
        val businessType: String?,
        val showBusinessType: Boolean,
        val businessCategory: String?,
        val showBusinessCategory: Boolean,
        val signaturePngDataUrl: String?,
    )

    data class StockLocation(val id: String, val name: String, val active: Boolean)
    data class ItemLocationStock(val itemId: String, val locationId: String, val quantityMilli: Long, val valuePaise: Long)
    data class ItemLocationStockSnapshot(val locations: List<StockLocation>, val items: List<ItemLocationStock>)

    /** List locations for the signed-in company. The Worker enforces tenant scope. */
    fun fetchStockLocations(): List<StockLocation>? {
        val token = sessionToken ?: return null
        val request = Request.Builder()
            .url("$BASE/locations")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val locations = JSONArray(response.body?.string().orEmpty())
                List(locations.length()) { index ->
                    val location = locations.getJSONObject(index)
                    StockLocation(
                        id = location.optString("id", ""),
                        name = location.optString("name", ""),
                        active = location.optInt("is_active", 1) == 1,
                    )
                }
            }
        }.getOrNull()
    }

    data class CompanyUser(
        val id: Int,
        val companyId: String,
        val username: String,
        val displayName: String,
        val role: String,
        val active: Boolean,
        val createdAt: String,
    )

    data class OfflineSyncDevice(
        val deviceId: String,
        val userId: Int,
        val displayName: String,
        val role: String,
        val status: String,
        val primaryWriter: Boolean,
        val createdAt: String,
        val lastSeenAt: String?,
    )

    data class OtherIncomeTransaction(
        val id: Long,
        val amountPaise: Long,
        val mode: String,
        val date: String,
        val narration: String,
        val clientRef: String,
        val itemName: String? = null,
        val categoryName: String? = null,
    )

    data class ExpenseCategory(
        val id: Long,
        val name: String,
        val accountCode: String,
        val active: Boolean,
    )

    data class ExpenseTransaction(
        val id: Long,
        val amountPaise: Long,
        val mode: String,
        val date: String,
        val narration: String,
        val clientRef: String,
        val itemName: String? = null,
    )

    data class FixedAssetRecord(
        val id: Long,
        val assetName: String,
        val category: String,
        val costPaise: Long,
        val accumulatedDepreciationPaise: Long,
        val usefulLifeYears: Int,
        val purchasedOn: String,
        val active: Boolean,
    )

    data class FixedAssetDisposalDraft(
        val mode: String,
        val proceedsPaise: Long,
        val disposalDate: String,
        val clientRef: String,
        val partyId: Int? = null,
        val saleCgstPaise: Long = 0,
        val saleSgstPaise: Long = 0,
        val saleIgstPaise: Long = 0,
        val itcClaimed: Boolean = false,
        val itcInvoiceDate: String? = null,
        val itcOriginalPaise: Long = 0,
        val itcReducedPaise: Long = 0,
        val additionalCgstPaise: Long = 0,
        val additionalSgstPaise: Long = 0,
        val additionalIgstPaise: Long = 0,
        val narration: String = "",
    )

    data class LoanAccountRecord(
        val id: Long,
        val lenderName: String,
        val principalPaise: Long,
        val outstandingPrincipalPaise: Long,
        val emiPaise: Long,
        val annualRateBps: Int,
        val tenureMonths: Int,
        val startedOn: String,
        val active: Boolean,
    )

    data class LoanPaymentRecord(
        val id: Long,
        val amountPaise: Long,
        val principalPaise: Long,
        val interestPaise: Long,
        val mode: String,
        val date: String,
        val narration: String,
        val clientRef: String,
    )

    data class BusinessOrderRecord(
        val id: String,
        val orderType: String,
        val documentKind: String,
        val documentNumber: String?,
        val orderDate: String,
        val deliveryDate: String?,
        val status: String,
        val partyId: Int,
        val partyName: String,
        val clientRef: String,
        val subtotalPaise: Long,
    )

    data class PurchaseOrderSourceLine(
        val orderId: String,
        val lineNumber: Int,
        val productId: String,
        val productName: String,
        val unit: String,
        val quantityMilli: Long,
        val unitPricePaise: Long,
    )

    data class RemoteGrnLot(
        val lineNumber: Int,
        val productId: String,
        val unitCostPaise: Long,
        val totalCostPaise: Long,
        val costSource: String,
        val costPending: Boolean,
        val sourceDocumentRef: String?,
        val estimated: Boolean,
        val ownerApproved: Boolean,
        val allowPendingSale: Boolean,
        val remoteLotId: Long,
        val remainingQuantityMilli: Long,
        val remainingCostPaise: Long,
    )

    data class RecordedGoodsReceipt(
        val remoteGrnId: Long,
        val totalCostPaise: Long,
        val lots: List<RemoteGrnLot>,
    )

    data class BusinessOrderItemRecord(
        val orderId: String,
        val orderType: String,
        val orderDate: String,
        val status: String,
        val partyName: String,
        val productName: String,
        val quantity: String,
        val unit: String,
        val unitPricePaise: Long,
        val subtotalPaise: Long,
    )

    data class SaleForReturnSummary(
        val clientRef: String,
        val invoiceNo: String?,
        val soldAt: String,
        val totalPaise: Long,
    )

    data class ReturnableSaleLine(
        val saleLineId: Int,
        val productId: String,
        val name: String,
        val unit: String,
        val quantity: String,
        val quantityReturnable: String,
        val unitPricePaise: Long,
    )

    data class SaleForReturn(
        val clientRef: String,
        val invoiceNo: String?,
        val soldAt: String,
        val totalPaise: Long,
        val customerGstin: String?,
        val lines: List<ReturnableSaleLine>,
    )

    data class SaleReturnTaxEvidence(
        val adjustTax: Boolean = false,
        val taxIncidenceNotPassed: Boolean = false,
        val recipientItcStatus: String = "unknown",
        val annualReturnNotFiled: Boolean = false,
        val annualReturnFiledOn: String? = null,
    )

    data class JournalAccount(
        val code: String,
        val name: String,
        val type: String,
        val parentCode: String? = null,
        val isGroup: Boolean = false,
    )

    data class JournalLineInput(val accountCode: String, val debitPaise: Long, val creditPaise: Long)

    data class DeliveryChallanLineDraft(val productId: String, val quantity: String, val fromLocationId: String)

    data class DeliveryChallanSummary(
        val id: String,
        val clientRef: String,
        val challanNumber: String,
        val issueDate: String,
        val purpose: String,
        val partyId: Int,
        val partyName: String,
        val lineCount: Int,
        val quantityMilli: Long,
        val fifoCostPaise: Long,
    )

    data class PurchaseLineInput(
        val productId: String,
        val quantity: Int,
        val taxablePaise: Long,
        val grnLineId: Long,
        val grnClientRef: String,
        val grnLineNumber: Int,
        val invoicePriceApproved: Boolean = false,
        val invoicePriceApprovalReason: String? = null,
    )

    data class PurchaseGrnMatch(
        val remotePurchaseLineId: Long,
        val remoteGrnLineId: Long,
        val matchedStartQuantityMilli: Long,
        val grnClientRef: String,
        val grnLineNumber: Int,
        val productId: String,
        val invoiceTaxablePaise: Long,
        val invoiceCgstPaise: Long,
        val invoiceSgstPaise: Long,
        val invoiceIgstPaise: Long,
        val quantityMilli: Long,
        val matchedOnHandQuantityMilli: Long,
        val provisionalCostPaise: Long,
        val invoiceCostPaise: Long,
        val inventoryVariancePaise: Long,
        val cogsVariancePaise: Long,
    )

    data class PurchaseJournalLine(
        val accountCode: String,
        val debitPaise: Long,
        val creditPaise: Long,
    )

    data class PurchasePostedReceipt(
        val purchaseId: Long,
        val supplierId: Int,
        val supplierName: String,
        val businessDate: String,
        val supplierInvoiceNo: String?,
        val taxablePaise: Long,
        val totalPaise: Long,
        val grnMatches: List<PurchaseGrnMatch>,
        val voucherLines: List<PurchaseJournalLine>,
    )

    sealed class PurchaseWriteResult {
        data class Posted(val receipt: PurchasePostedReceipt) : PurchaseWriteResult()
        object NotSignedIn : PurchaseWriteResult()
        data class Rejected(val code: Int, val message: String) : PurchaseWriteResult()
        object NetworkError : PurchaseWriteResult()
    }

    data class GrnInvoiceSourceLine(
        val grnLineId: Long,
        val productId: String,
        val productName: String,
        val unit: String,
        val receivedQuantityMilli: Long,
        val matchedQuantityMilli: Long,
        val availableQuantityMilli: Long,
        val businessDate: String,
        val grnClientRef: String,
        val grnLineNumber: Int,
        val provisionalUnitCostPaise: Long,
        val grnReceiverUserId: Int?,
    )

    data class PurchaseReturnLineInput(val purchaseLineId: Int, val quantity: Int)

    data class PurchaseReturnAllocation(
        val remoteLotId: Long,
        val quantity: Int,
        val costPaise: Long,
    )

    data class PurchaseDebitNoteLine(
        val remoteLineId: Long,
        val purchaseLineId: Int,
        val productId: String,
        val quantity: Int,
        val taxablePaise: Long,
        val cgstPaise: Long,
        val sgstPaise: Long,
        val igstPaise: Long,
        val stockCostPaise: Long,
        val allocations: List<PurchaseReturnAllocation>,
    )

    data class PurchaseDebitNoteReceipt(
        val clientRef: String,
        val debitNoteNumber: String,
        val purchaseId: Int,
        val purchaseClientRef: String?,
        val businessDate: String,
        val reason: String,
        val taxablePaise: Long,
        val cgstPaise: Long,
        val sgstPaise: Long,
        val igstPaise: Long,
        val stockCostPaise: Long,
        val totalPaise: Long,
        val lines: List<PurchaseDebitNoteLine>,
        val voucherLines: List<PurchaseJournalLine>,
    )

    sealed class PurchaseReturnWriteResult {
        data class Posted(val receipt: PurchaseDebitNoteReceipt) : PurchaseReturnWriteResult()
        object NotSignedIn : PurchaseReturnWriteResult()
        data class Rejected(val code: Int, val message: String, val retryable: Boolean = false) : PurchaseReturnWriteResult()
        object NetworkError : PurchaseReturnWriteResult()
    }

    fun fetchBusinessOrders(limit: Int = 100): List<BusinessOrderRecord>? {
        val body = fetchReport("/reports/order-transactions?limit=${limit.coerceIn(1, 500)}&offset=0") ?: return null
        return runCatching {
            val page = JSONObject(body)
            val rows = page.getJSONArray("orders")
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                BusinessOrderRecord(
                    id = row.getString("id"),
                    orderType = row.getString("order_type"),
                    documentKind = row.optString("document_kind", "order"),
                    documentNumber = row.optString("document_no").takeIf { it.isNotBlank() && it != "null" },
                    orderDate = row.getString("order_date"),
                    deliveryDate = if (row.isNull("delivery_date")) null else row.optString("delivery_date"),
                    status = row.getString("status"),
                    partyId = row.getInt("party_id"),
                    partyName = row.getString("party_name"),
                    clientRef = row.getString("client_ref"),
                    subtotalPaise = row.getLong("subtotal_paise"),
                )
            }
        }.getOrNull()
    }

    /** Admin-only source invoices and returnable quantities for a credit note. */
    fun fetchSalesForReturn(limit: Int = 100): List<SaleForReturnSummary>? {
        if (!signedIn || !isAdmin) return null
        val body = fetchReport("/sales?limit=${limit.coerceIn(1, 500)}") ?: return null
        return runCatching {
            val rows = JSONObject(body).getJSONArray("sales")
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                SaleForReturnSummary(
                    clientRef = row.getString("client_ref"),
                    invoiceNo = row.optString("invoice_no").takeIf { it.isNotBlank() && it != "null" },
                    soldAt = row.getString("sold_at"),
                    totalPaise = row.optLong("total_paise", row.optLong("total", 0L)),
                )
            }
        }.getOrNull()
    }

    fun fetchSaleForReturn(clientRef: String): SaleForReturn? {
        if (!signedIn || !isAdmin || clientRef.isBlank() || clientRef.length > 128) return null
        val ref = java.net.URLEncoder.encode(clientRef, "UTF-8").replace("+", "%20")
        val body = fetchReport("/admin/sales/$ref") ?: return null
        return runCatching {
            val sale = JSONObject(body).getJSONObject("sale")
            val rows = sale.getJSONArray("lines")
            val lines = List(rows.length()) { index ->
                val line = rows.getJSONObject(index)
                ReturnableSaleLine(
                    saleLineId = line.getInt("sale_line_id"),
                    productId = line.getString("product_id"),
                    name = line.getString("name"),
                    unit = line.optString("unit", "PCS"),
                    quantity = line.optString("qty"),
                    quantityReturnable = line.optString("qty_returnable", "0"),
                    unitPricePaise = line.optLong("price_paise", 0L),
                )
            }
            SaleForReturn(
                clientRef = sale.getString("client_ref"),
                invoiceNo = sale.optString("invoice_no").takeIf { it.isNotBlank() && it != "null" },
                soldAt = sale.getString("sold_at"),
                totalPaise = sale.optLong("total_paise", sale.optLong("total", 0L)),
                customerGstin = sale.optString("customer_gstin").takeIf { it.isNotBlank() && it != "null" },
                lines = lines,
            )
        }.getOrNull()
    }

    fun recordSaleReturn(
        sourceSaleRef: String,
        clientRef: String,
        lines: List<Pair<Int, String>>,
        refundMode: String,
        taxEvidence: SaleReturnTaxEvidence = SaleReturnTaxEvidence(),
    ): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required")
        if (sourceSaleRef.isBlank() || sourceSaleRef.length > 128 || clientRef.isBlank() || clientRef.length > 128) {
            return WriteResult.Rejected(400, "Sale return reference is invalid")
        }
        if (lines.isEmpty() || lines.size > 100 || lines.any { it.first <= 0 || it.second.isBlank() }) {
            return WriteResult.Rejected(400, "Choose a valid return quantity")
        }
        if (refundMode !in setOf("cash", "bank", "upi", "card", "credit", "cheque")) {
            return WriteResult.Rejected(400, "Refund mode is invalid")
        }
        val body = JSONObject()
            .put("client_ref", clientRef)
            .put("original_sale_ref", sourceSaleRef)
            .put("reason", "return")
            .put("source", "android")
            .put("refund_mode", refundMode)
            .put("stock_return_mode", "original_lot")
            .put("tax_adjusted", if (taxEvidence.adjustTax) 1 else 0)
            .put("tax_incidence_not_passed", taxEvidence.taxIncidenceNotPassed)
            .put("recipient_itc_status", taxEvidence.recipientItcStatus)
            .put("annual_return_not_filed", taxEvidence.annualReturnNotFiled)
            .put("lines", JSONArray().apply {
                lines.forEach { (saleLineId, quantity) ->
                    val canonicalQuantity = runCatching {
                        java.math.BigDecimal(quantity.trim()).stripTrailingZeros().toPlainString()
                    }.getOrNull() ?: return WriteResult.Rejected(400, "Return quantity is invalid")
                    put(JSONObject().put("sale_line_id", saleLineId).put("qty", canonicalQuantity))
                }
            })
        taxEvidence.annualReturnFiledOn?.let { body.put("annual_return_filed_on", it) }
        return sessionPost("/credit-notes", body.toString())
    }

    fun fetchJournalAccounts(): List<JournalAccount>? {
        if (!signedIn || !isAdmin) return null
        val body = fetchReport("/journal-accounts") ?: return null
        return runCatching {
            val rows = JSONArray(body)
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                JournalAccount(
                    row.getString("code"), row.getString("name"), row.getString("type"),
                    row.optString("parent_code").takeUnless { it.isBlank() || it == "null" },
                    row.optInt("is_group", 0) == 1,
                )
            }
        }.getOrNull()
    }

    data class JournalAccountCreateResult(val result: WriteResult, val account: JournalAccount? = null)

    fun createJournalAccount(name: String, parentCode: String): JournalAccountCreateResult {
        if (!signedIn) return JournalAccountCreateResult(WriteResult.NotSignedIn)
        if (!isAdmin) return JournalAccountCreateResult(WriteResult.Rejected(403, "Admin access is required"))
        val cleanName = name.trim()
        if (cleanName.isBlank() || cleanName.length > 120 || !parentCode.matches(Regex("\\d{4}"))) {
            return JournalAccountCreateResult(WriteResult.Rejected(400, "Account name or head is invalid"))
        }
        val token = sessionToken ?: return JournalAccountCreateResult(WriteResult.NotSignedIn)
        val req = Request.Builder()
            .url("$BASE/journal-accounts")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .post(JSONObject().put("name", cleanName).put("parent_code", parentCode).toString().toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    val message = runCatching {
                        JSONObject(response.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("").ifBlank { "server error ${response.code}" }
                    return@use JournalAccountCreateResult(WriteResult.Rejected(response.code, message))
                }
                val body = JSONObject(response.body?.string().orEmpty())
                val created = JournalAccount(
                    code = body.getString("code"),
                    name = body.getString("name"),
                    type = body.getString("type"),
                    parentCode = body.optString("parent_code").takeUnless { it.isBlank() || it == "null" },
                    isGroup = body.optInt("is_group", 0) == 1,
                )
                JournalAccountCreateResult(WriteResult.Ok, created)
            }
        }.getOrElse { JournalAccountCreateResult(WriteResult.NetworkError) }
    }

    fun recordJournalEntry(
        clientRef: String,
        entryDate: String,
        narration: String,
        lines: List<JournalLineInput>,
    ): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required")
        if (clientRef.isBlank() || clientRef.length > 128 || narration.isBlank() || narration.length > 500 ||
            lines.size !in 2..100
        ) return WriteResult.Rejected(400, "Journal details are invalid")
        val body = JSONObject()
            .put("client_ref", clientRef)
            .put("entry_date", entryDate)
            .put("narration", narration)
            .put("lines", JSONArray().apply {
                lines.forEach { line ->
                    put(JSONObject()
                        .put("account_code", line.accountCode)
                        .put("debit_paise", line.debitPaise)
                        .put("credit_paise", line.creditPaise))
                }
            })
        return sessionPost("/journal-entries", body.toString())
    }

    fun fetchDeliveryChallans(limit: Int = 100): List<DeliveryChallanSummary>? {
        if (!signedIn || !isAdmin) return null
        val body = fetchReport("/delivery-challans?limit=${limit.coerceIn(1, 500)}") ?: return null
        return runCatching {
            val rows = JSONArray(body)
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                DeliveryChallanSummary(
                    id = row.getString("id"),
                    clientRef = row.getString("client_ref"),
                    challanNumber = row.getString("challan_number"),
                    issueDate = row.getString("issue_date"),
                    purpose = row.getString("purpose"),
                    partyId = row.getInt("party_id"),
                    partyName = row.optString("party_name"),
                    lineCount = row.optInt("line_count"),
                    quantityMilli = row.optLong("quantity_milli"),
                    fifoCostPaise = row.optLong("fifo_cost_paise"),
                )
            }
        }.getOrNull()
    }

    fun recordDeliveryChallan(
        clientRef: String,
        partyId: Int,
        issueDate: String,
        purpose: String,
        narration: String,
        lines: List<DeliveryChallanLineDraft>,
    ): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required")
        if (clientRef.isBlank() || clientRef.length > 128 || partyId <= 0 || issueDate.isBlank() ||
            purpose.isBlank() || purpose.length > 120 || narration.length > 500 || lines.isEmpty() || lines.size > 100 ||
            lines.any { it.productId.isBlank() || it.quantity.isBlank() || it.fromLocationId.isBlank() }
        ) return WriteResult.Rejected(400, "Delivery challan details are invalid")
        val body = JSONObject()
            .put("client_ref", clientRef)
            .put("party_id", partyId)
            .put("issue_date", issueDate)
            .put("purpose", purpose)
            .put("narration", narration)
            .put("lines", JSONArray().apply {
                lines.forEach { line ->
                    put(JSONObject()
                        .put("product_id", line.productId)
                        .put("qty", line.quantity)
                        .put("from_location_id", line.fromLocationId))
                }
            })
        return sessionPost("/delivery-challans", body.toString())
    }

    fun cancelBusinessOrder(orderId: String): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required")
        if (orderId.isBlank() || orderId.length > 128) return WriteResult.Rejected(400, "Order ID is invalid")
        val id = java.net.URLEncoder.encode(orderId, "UTF-8").replace("+", "%20")
        return sessionPost("/orders/$id/cancel", "{}")
    }

    /** Read the company-scoped non-posting sales/purchase order report. */
    fun fetchBusinessOrderReport(
        orderType: String? = null,
        status: String? = null,
        from: String? = null,
        to: String? = null,
        offset: Int = 0,
    ): String? = fetchReport(orderReportPath("/reports/order-transactions", orderType, status, from, to, offset))

    /** Read order lines; returned subtotals are pre-tax values from the Worker. */
    fun fetchBusinessOrderItemReport(
        orderType: String? = null,
        status: String? = null,
        from: String? = null,
        to: String? = null,
        offset: Int = 0,
    ): String? = fetchReport(orderReportPath("/reports/order-items", orderType, status, from, to, offset))

    /** Returns all purchase-order source headers and lines, or null for an incomplete refresh. */
    fun fetchPurchaseOrderSources(): Pair<List<BusinessOrderRecord>, List<PurchaseOrderSourceLine>>? {
        val orders = mutableListOf<BusinessOrderRecord>()
        var offset = 0
        while (true) {
            val body = fetchBusinessOrderReport(orderType = "purchase", offset = offset) ?: return null
            val page = runCatching {
                val json = JSONObject(body)
                val rows = json.getJSONArray("orders")
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    BusinessOrderRecord(
                        id = row.get("id").toString(),
                        orderType = row.getString("order_type"),
                        documentKind = row.getString("document_kind"),
                        documentNumber = row.optString("document_no").takeIf { it.isNotBlank() && it != "null" },
                        orderDate = row.getString("order_date"),
                        deliveryDate = if (row.isNull("delivery_date")) null else row.optString("delivery_date"),
                        status = row.getString("status"),
                        partyId = row.getInt("party_id"),
                        partyName = row.getString("party_name"),
                        clientRef = row.getString("client_ref"),
                        subtotalPaise = row.getLong("subtotal_paise"),
                    )
                } to json.optBoolean("has_more")
            }.getOrNull() ?: return null
            orders += page.first
            if (!page.second) break
            if (orders.size > 100_000) return null
            offset = orders.size
        }

        val lines = mutableListOf<PurchaseOrderSourceLine>()
        offset = 0
        while (true) {
            val body = fetchBusinessOrderItemReport(orderType = "purchase", offset = offset) ?: return null
            val page = runCatching {
                val json = JSONObject(body)
                val rows = json.getJSONArray("items")
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    PurchaseOrderSourceLine(
                        orderId = row.get("order_id").toString(),
                        lineNumber = row.getInt("line_no"),
                        productId = row.getString("product_id"),
                        productName = row.getString("product_name"),
                        unit = row.getString("unit"),
                        quantityMilli = row.getLong("quantity_milli"),
                        unitPricePaise = row.getLong("unit_price_paise"),
                    )
                } to json.optBoolean("has_more")
            }.getOrNull() ?: return null
            lines += page.first
            if (!page.second) break
            if (lines.size > 500_000) return null
            offset = lines.size
        }
        return orders to lines
    }

    private fun orderReportPath(
        path: String,
        orderType: String?,
        status: String?,
        from: String?,
        to: String?,
        offset: Int,
    ): String {
        val query = buildList {
            orderType?.let { add("type=${java.net.URLEncoder.encode(it, "UTF-8")}") }
            status?.let { add("status=${java.net.URLEncoder.encode(it, "UTF-8")}") }
            from?.let { add("from=${java.net.URLEncoder.encode(it, "UTF-8")}") }
            to?.let { add("to=${java.net.URLEncoder.encode(it, "UTF-8")}") }
            add("limit=500")
            add("offset=${offset.coerceAtLeast(0)}")
        }.joinToString("&")
        return "$path?$query"
    }

    /** Create a non-posting order through the audited, idempotent Worker route. */
    fun createBusinessOrder(draft: com.example.pos.ui.shell.OrderDraft, clientRef: String): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required")
        if (clientRef.isBlank() || clientRef.length > 128) return WriteResult.Rejected(400, "Order reference is invalid")
        val body = JSONObject()
            .put("order_type", draft.orderType)
            .put("document_kind", draft.documentKind)
            .put("order_date", draft.orderDate)
            .put("party_id", draft.partyId)
            .put("client_ref", clientRef)
            .put("lines", JSONArray().apply {
                draft.lines.forEach { line ->
                    val quantity = java.math.BigDecimal.valueOf(line.quantityMilli, 3)
                        .stripTrailingZeros().toPlainString()
                    put(JSONObject()
                        .put("product_id", line.productId)
                        .put("quantity", quantity)
                        .put("unit_price_paise", line.unitPricePaise))
                }
            })
            .apply { draft.deliveryDate?.let { put("delivery_date", it) } }
        return sessionPost("/orders", body.toString())
    }

    /** Post an idempotent supplier purchase through the Worker inventory and ledger transaction. */
    fun recordPurchase(
        partyId: Int,
        supplierName: String,
        supplierGstin: String?,
        supplierInvoiceNo: String?,
        supplierState: String,
        businessDate: String,
        paymentMode: String,
        lines: List<PurchaseLineInput>,
        clientRef: String,
    ): PurchaseWriteResult {
        if (!signedIn) return PurchaseWriteResult.NotSignedIn
        if (!isAdmin) return PurchaseWriteResult.Rejected(403, "Admin access is required")
        if (partyId <= 0 || lines.isEmpty() || lines.size > 200 || clientRef.isBlank() || clientRef.length > 255) {
            return PurchaseWriteResult.Rejected(400, "Purchase details are invalid")
        }
        if (paymentMode !in setOf("cash", "bank", "upi", "card", "credit")) {
            return PurchaseWriteResult.Rejected(400, "Purchase payment mode is invalid")
        }
        if (lines.any {
                it.productId.isBlank() || it.quantity <= 0 || it.taxablePaise <= 0L || it.grnLineId <= 0L ||
                    it.grnClientRef.isBlank() || it.grnLineNumber <= 0 ||
                    (it.invoicePriceApproved && it.invoicePriceApprovalReason.isNullOrBlank()) ||
                    (!it.invoicePriceApproved && it.invoicePriceApprovalReason != null)
            }
        ) {
            return PurchaseWriteResult.Rejected(400, "Purchase item details are invalid")
        }
        if (lines.map { it.grnLineId }.toSet().size != lines.size) {
            return PurchaseWriteResult.Rejected(400, "A received goods line may appear only once per purchase invoice")
        }
        val body = JSONObject()
            .put("client_ref", clientRef)
            .put("party_id", partyId)
            .put("supplier_name", supplierName)
            .put("supplier_gstin", supplierGstin)
            .put("supplier_inv_no", supplierInvoiceNo)
            .put("supplier_state", supplierState)
            .put("business_date", businessDate)
            .put("payment_mode", paymentMode)
            .put("lines", JSONArray().apply {
                lines.forEach { line ->
                    put(JSONObject()
                        .put("product_id", line.productId)
                        .put("qty", line.quantity)
                        .put("taxable_paise", line.taxablePaise)
                        .put("grn_line_id", line.grnLineId)
                        .apply {
                            if (line.invoicePriceApproved) {
                                put("invoice_price_approved", true)
                                put("invoice_price_approval_reason", line.invoicePriceApprovalReason)
                            }
                        })
                }
            })
        return when (val response = sessionPostWithBody("/purchases", body.toString())) {
            SessionPostBody.NotSignedIn -> PurchaseWriteResult.NotSignedIn
            is SessionPostBody.Rejected -> PurchaseWriteResult.Rejected(response.code, response.message)
            SessionPostBody.NetworkError -> PurchaseWriteResult.NetworkError
            is SessionPostBody.Success -> parsePurchasePostedReceipt(
                response.body,
                partyId,
                businessDate,
                supplierInvoiceNo,
                lines,
            )
        }
    }

    fun fetchAvailablePurchaseGrnLines(partyId: Int): List<GrnInvoiceSourceLine>? {
        if (partyId <= 0) return null
        val body = fetchReport("/purchases/received-lines?party_id=$partyId") ?: return null
        return runCatching {
            val rows = JSONObject(body).getJSONArray("lines")
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val line = GrnInvoiceSourceLine(
                    grnLineId = row.getLong("grn_line_id"),
                    productId = row.getString("product_id"),
                    productName = row.getString("product_name"),
                    unit = row.getString("unit"),
                    receivedQuantityMilli = row.getLong("quantity_milli"),
                    matchedQuantityMilli = row.getLong("matched_quantity_milli"),
                    availableQuantityMilli = row.getLong("available_quantity_milli"),
                    businessDate = row.getString("business_date"),
                    grnClientRef = row.getString("grn_client_ref"),
                    grnLineNumber = row.getInt("grn_line_number"),
                    provisionalUnitCostPaise = row.getLong("unit_cost_paise"),
                    grnReceiverUserId = if (row.isNull("grn_receiver_user_id")) null else row.getInt("grn_receiver_user_id"),
                )
                require(line.grnLineId in 1..9_007_199_254_740_991L)
                require(line.productId.isNotBlank() && line.productName.isNotBlank() && line.unit.isNotBlank())
                require(line.receivedQuantityMilli > 0L && line.matchedQuantityMilli in 0..line.receivedQuantityMilli)
                require(line.availableQuantityMilli == line.receivedQuantityMilli - line.matchedQuantityMilli)
                require(line.availableQuantityMilli > 0L && line.provisionalUnitCostPaise >= 0L)
                require(line.grnClientRef.isNotBlank() && line.grnLineNumber > 0 && line.businessDate.isNotBlank())
                line
            }
        }.getOrNull()
    }

    private fun parsePurchasePostedReceipt(
        body: String,
        expectedPartyId: Int,
        expectedBusinessDate: String,
        expectedInvoiceNo: String?,
        requestLines: List<PurchaseLineInput>,
    ): PurchaseWriteResult = runCatching {
        val json = JSONObject(body)
        require(json.optBoolean("ok"))
        val purchaseId = json.getLong("purchase_id")
        val partyId = json.getInt("party_id")
        val supplierName = json.getString("supplier_name")
        val businessDate = json.getString("business_date")
        val invoiceNo = if (json.isNull("supplier_inv_no")) null else json.getString("supplier_inv_no")
        val taxablePaise = json.getLong("taxable_paise")
        val totalPaise = json.getLong("total_paise")
        require(purchaseId in 1..9_007_199_254_740_991L && partyId == expectedPartyId && supplierName.isNotBlank())
        require(businessDate == expectedBusinessDate && invoiceNo == expectedInvoiceNo)
        require(taxablePaise == requestLines.fold(0L) { sum, line -> Math.addExact(sum, line.taxablePaise) })
        require(taxablePaise > 0L && totalPaise >= taxablePaise)

        val localLines = requestLines.associateBy { it.grnLineId }
        val matchRows = json.getJSONArray("grn_matches")
        require(matchRows.length() == requestLines.size)
        val grnMatches = List(matchRows.length()) { index ->
            val row = matchRows.getJSONObject(index)
            val remoteLineId = row.getLong("grn_line_id")
            val match = PurchaseGrnMatch(
                remotePurchaseLineId = row.getLong("purchase_line_id"),
                remoteGrnLineId = remoteLineId,
                matchedStartQuantityMilli = row.getLong("matched_start_quantity_milli"),
                grnClientRef = row.getString("grn_client_ref"),
                grnLineNumber = row.getInt("grn_line_number"),
                productId = row.getString("product_id"),
                invoiceTaxablePaise = row.getLong("invoice_taxable_paise"),
                invoiceCgstPaise = row.getLong("invoice_cgst_paise"),
                invoiceSgstPaise = row.getLong("invoice_sgst_paise"),
                invoiceIgstPaise = row.getLong("invoice_igst_paise"),
                quantityMilli = row.getLong("matched_quantity_milli"),
                matchedOnHandQuantityMilli = row.getLong("matched_on_hand_qty_milli"),
                provisionalCostPaise = row.getLong("provisional_cost_paise"),
                invoiceCostPaise = row.getLong("invoice_cost_paise"),
                inventoryVariancePaise = row.getLong("inventory_variance_paise"),
                cogsVariancePaise = row.getLong("cogs_variance_paise"),
            )
            require(remoteLineId in 1..9_007_199_254_740_991L && match.remotePurchaseLineId in 1..9_007_199_254_740_991L)
            val request = localLines[remoteLineId] ?: error("Worker returned an unknown matched GRN line")
            require(match.grnClientRef == request.grnClientRef && match.grnLineNumber == request.grnLineNumber && match.productId == request.productId)
            require(match.quantityMilli == Math.multiplyExact(request.quantity.toLong(), 1_000L))
            require(match.matchedStartQuantityMilli >= 0L)
            require(match.matchedOnHandQuantityMilli in 0..match.quantityMilli)
            require(match.provisionalCostPaise >= 0L && match.invoiceCostPaise >= 0L)
            require(listOf(
                match.invoiceTaxablePaise, match.invoiceCgstPaise,
                match.invoiceSgstPaise, match.invoiceIgstPaise,
            ).all { it >= 0L })
            match
        }
        require(matchRows.length() == grnMatches.map { it.grnClientRef to it.grnLineNumber }.toSet().size)
        require(matchRows.length() == grnMatches.map { it.remotePurchaseLineId }.toSet().size)

        val voucherRows = json.getJSONArray("voucher_lines")
        require(voucherRows.length() in 2..50)
        val voucherLines = List(voucherRows.length()) { index ->
            val row = voucherRows.getJSONObject(index)
            PurchaseJournalLine(
                accountCode = row.getString("account_code"),
                debitPaise = row.getLong("debit_paise"),
                creditPaise = row.getLong("credit_paise"),
            ).also { require(it.debitPaise >= 0L && it.creditPaise >= 0L && (it.debitPaise == 0L || it.creditPaise == 0L)) }
        }
        val debits = voucherLines.fold(0L) { sum, line -> Math.addExact(sum, line.debitPaise) }
        val credits = voucherLines.fold(0L) { sum, line -> Math.addExact(sum, line.creditPaise) }
        require(debits > 0L && debits == credits)
        PurchaseWriteResult.Posted(
            PurchasePostedReceipt(
                purchaseId = purchaseId,
                supplierId = partyId,
                supplierName = supplierName,
                businessDate = businessDate,
                supplierInvoiceNo = invoiceNo,
                taxablePaise = taxablePaise,
                totalPaise = totalPaise,
                grnMatches = grnMatches,
                voucherLines = voucherLines,
            ),
        )
    }.getOrElse {
        PurchaseWriteResult.Rejected(502, "Worker purchase response did not match the submitted GRN lines")
    }

    fun fetchReturnablePurchases(): String? = fetchReport("/purchases/returnable")

    /** Post a linked supplier debit note; the Worker restores tax and removes FIFO stock. */
    fun recordPurchaseReturn(
        purchaseId: Int,
        lines: List<PurchaseReturnLineInput>,
        reason: String,
        noteDate: String,
        clientRef: String,
    ): PurchaseReturnWriteResult {
        if (!signedIn) return PurchaseReturnWriteResult.NotSignedIn
        if (!isAdmin) return PurchaseReturnWriteResult.Rejected(403, "Admin access is required")
        if (purchaseId <= 0 || lines.isEmpty() || lines.size > 200 ||
            lines.any { it.purchaseLineId <= 0 || it.quantity <= 0 } ||
            reason !in setOf("wrong_item", "quality_issue", "excess_supply", "damaged_in_transit") ||
            clientRef.isBlank() || clientRef.length > 255
        ) return PurchaseReturnWriteResult.Rejected(400, "Purchase return details are invalid")
        if (lines.map { it.purchaseLineId }.toSet().size != lines.size) {
            return PurchaseReturnWriteResult.Rejected(400, "A purchase line may appear only once per debit note")
        }
        val body = JSONObject()
            .put("client_ref", clientRef)
            .put("original_purchase_id", purchaseId)
            .put("lines", JSONArray().apply {
                lines.forEach { line ->
                    put(JSONObject().put("purchase_line_id", line.purchaseLineId).put("qty", line.quantity))
                }
            })
            .put("reason", reason)
            .put("note_date", noteDate)
            .put("business_date", noteDate)
            .put("source", "android")
        return when (val response = sessionPostWithBody("/debit-notes", body.toString())) {
            SessionPostBody.NotSignedIn -> PurchaseReturnWriteResult.NotSignedIn
            is SessionPostBody.Rejected -> PurchaseReturnWriteResult.Rejected(response.code, response.message, response.retryable)
            SessionPostBody.NetworkError -> PurchaseReturnWriteResult.NetworkError
            is SessionPostBody.Success -> parsePurchaseDebitNoteReceipt(
                response.body, clientRef, purchaseId, reason, noteDate, lines,
            )
        }
    }

    private fun parsePurchaseDebitNoteReceipt(
        body: String,
        expectedClientRef: String,
        expectedPurchaseId: Int,
        expectedReason: String,
        expectedDate: String,
        requestedLines: List<PurchaseReturnLineInput>,
    ): PurchaseReturnWriteResult = runCatching {
        val json = JSONObject(body)
        require(json.optBoolean("ok"))
        val resultClientRef = json.getString("client_ref")
        val purchaseId = json.getInt("purchase_id")
        val purchaseClientRef = if (json.isNull("purchase_client_ref")) null else json.getString("purchase_client_ref")
        val date = json.getString("business_date")
        val reason = json.getString("reason")
        val taxablePaise = json.getLong("taxable_paise")
        val cgstPaise = json.getLong("cgst_paise")
        val sgstPaise = json.getLong("sgst_paise")
        val igstPaise = json.getLong("igst_paise")
        val stockCostPaise = json.getLong("stock_cost_paise")
        val totalPaise = json.getLong("total_paise")
        require(resultClientRef == expectedClientRef && purchaseId == expectedPurchaseId && reason == expectedReason && date == expectedDate)
        val requestByLine = requestedLines.associateBy { it.purchaseLineId }
        val lineRows = json.getJSONArray("lines")
        require(lineRows.length() == requestedLines.size)
        val receiptLines = List(lineRows.length()) { lineIndex ->
            val row = lineRows.getJSONObject(lineIndex)
            val purchaseLineId = row.getInt("purchase_line_id")
            val request = requestByLine[purchaseLineId] ?: error("Worker returned an unknown purchase return line")
            val allocationRows = row.getJSONArray("allocations")
            val allocations = List(allocationRows.length()) { allocationIndex ->
                val allocation = allocationRows.getJSONObject(allocationIndex)
                PurchaseReturnAllocation(
                    remoteLotId = allocation.getLong("remote_lot_id").also { require(it in 1..9_007_199_254_740_991L) },
                    quantity = allocation.getInt("quantity").also { require(it > 0) },
                    costPaise = allocation.getLong("cost_paise").also { require(it >= 0L) },
                )
            }
            require(allocations.isNotEmpty() && allocations.sumOf { it.quantity } == request.quantity)
            require(allocations.map { it.remoteLotId }.toSet().size == allocations.size)
            PurchaseDebitNoteLine(
                remoteLineId = row.getLong("debit_note_line_id").also { require(it in 1..9_007_199_254_740_991L) },
                purchaseLineId = purchaseLineId,
                productId = row.getString("product_id"),
                quantity = row.getInt("quantity").also { require(it == request.quantity) },
                taxablePaise = row.getLong("taxable_paise"),
                cgstPaise = row.getLong("cgst_paise"),
                sgstPaise = row.getLong("sgst_paise"),
                igstPaise = row.getLong("igst_paise"),
                stockCostPaise = row.getLong("stock_cost_paise"),
                allocations = allocations,
            ).also { line ->
                require(line.productId.isNotBlank() && listOf(
                    line.taxablePaise, line.cgstPaise, line.sgstPaise,
                    line.igstPaise, line.stockCostPaise,
                ).all { it >= 0L })
                require(allocations.sumOf { it.costPaise } == line.stockCostPaise)
            }
        }
        require(receiptLines.map { it.purchaseLineId }.toSet().size == requestedLines.size)
        require(taxablePaise == receiptLines.sumOf { it.taxablePaise })
        require(cgstPaise == receiptLines.sumOf { it.cgstPaise })
        require(sgstPaise == receiptLines.sumOf { it.sgstPaise })
        require(igstPaise == receiptLines.sumOf { it.igstPaise })
        require(stockCostPaise == receiptLines.sumOf { it.stockCostPaise })
        require(totalPaise == taxablePaise + cgstPaise + sgstPaise + igstPaise)
        val voucherRows = json.getJSONArray("voucher_lines")
        val voucherLines = List(voucherRows.length()) { index ->
            val row = voucherRows.getJSONObject(index)
            PurchaseJournalLine(row.getString("account_code"), row.getLong("debit_paise"), row.getLong("credit_paise"))
        }
        require(voucherLines.isNotEmpty() && voucherLines.sumOf { it.debitPaise } == voucherLines.sumOf { it.creditPaise })
        PurchaseReturnWriteResult.Posted(
            PurchaseDebitNoteReceipt(
                clientRef = resultClientRef,
                debitNoteNumber = json.getString("debit_note_no"),
                purchaseId = purchaseId,
                purchaseClientRef = purchaseClientRef,
                businessDate = date,
                reason = reason,
                taxablePaise = taxablePaise,
                cgstPaise = cgstPaise,
                sgstPaise = sgstPaise,
                igstPaise = igstPaise,
                stockCostPaise = stockCostPaise,
                totalPaise = totalPaise,
                lines = receiptLines,
                voucherLines = voucherLines,
            ),
        )
    }.getOrElse {
        PurchaseReturnWriteResult.Rejected(502, "Worker debit-note response did not match the submitted purchase lines")
    }

    /** Read the company-scoped Other Income register; posting remains server-side. */
    fun fetchOtherIncomeTransactions(
        limit: Int = 100,
        offset: Int = 0,
        from: String? = null,
        to: String? = null,
    ): List<OtherIncomeTransaction>? {
        val token = sessionToken ?: return null
        val query = buildList {
            add("limit=$limit")
            add("offset=$offset")
            from?.let { add("from=${java.net.URLEncoder.encode(it, "UTF-8")}") }
            to?.let { add("to=${java.net.URLEncoder.encode(it, "UTF-8")}") }
        }.joinToString("&")
        val request = Request.Builder()
            .url("$BASE/other-income?$query")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val rows = JSONArray(response.body?.string().orEmpty())
                val transactions = mutableListOf<OtherIncomeTransaction>()
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    if (!row.has("id") || !row.has("amount_paise") || row.isNull("amount_paise")) {
                        return@use null
                    }
                    val amountPaise = row.optLong("amount_paise", -1)
                    if (amountPaise <= 0) return@use null
                    transactions += OtherIncomeTransaction(
                        id = row.optLong("id"),
                        amountPaise = amountPaise,
                        mode = row.optString("mode", ""),
                        date = row.optString("txn_date", ""),
                        narration = row.optString("narration", ""),
                        clientRef = row.optString("client_ref", ""),
                        itemName = row.optString("item_name").takeIf { it.isNotBlank() },
                        categoryName = row.optString("category_name").takeIf { it.isNotBlank() },
                    )
                }
                transactions
            }
        }.getOrNull()
    }

    fun recordOtherIncome(
        amountPaise: Long,
        date: String,
        mode: String,
        narration: String,
        clientRef: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
        itemId: String? = null,
        categoryName: String? = null,
    ): WriteResult {
        if (amountPaise <= 0) return WriteResult.Rejected(400, "Amount must be positive")
        if (itemId != null && (itemId.isBlank() || itemId.trim() != itemId || itemId.length > 128)) {
            return WriteResult.Rejected(400, "Item selection is invalid")
        }
        if (categoryName != null && (categoryName.isBlank() || categoryName.trim() != categoryName || categoryName.length > 100)) {
            return WriteResult.Rejected(400, "Category must be 1 to 100 characters")
        }
        if (mode == "cheque" && cheque == null) return WriteResult.Rejected(400, "Cheque details are required")
        if (mode != "cheque" && cheque != null) return WriteResult.Rejected(400, "Cheque details require cheque mode")
        val body = JSONObject()
            .put("amount_paise", amountPaise)
            .put("txn_date", date)
            .put("mode", mode)
            .put("narration", narration)
            .put("client_ref", clientRef)
        if (itemId != null) body.put("item_id", itemId)
        if (categoryName != null) body.put("category_name", categoryName)
        if (cheque != null) body.put("cheque", JSONObject()
            .put("instrument_number", cheque.instrumentNumber)
            .put("instrument_date", cheque.instrumentDate)
            .put("bank_name", cheque.bankName))
        return sessionPost("/other-income", body.toString())
    }

    /** Read company-scoped expense categories and transaction history. */
    fun fetchExpenseCategories(): List<ExpenseCategory>? = fetchAdminRows("/expense-categories") { row ->
        val id = row.optLong("id", -1)
        val name = row.optString("name", "").trim()
        val accountCode = row.optString("account_code", "").trim()
        val activeValue = row.optInt("is_active", -1)
        if (id <= 0 || name.isEmpty() || accountCode.isEmpty() || activeValue !in 0..1) {
            return@fetchAdminRows null
        }
        ExpenseCategory(id, name, accountCode, activeValue == 1)
    }

    fun fetchExpenseTransactions(categoryId: Long): List<ExpenseTransaction>? {
        if (categoryId <= 0) return null
        return fetchAdminRows("/expense-categories/$categoryId/transactions?limit=100") { row ->
            val id = row.optLong("id", -1)
            val amount = row.optLong("amount_paise", -1)
            if (id <= 0 || amount <= 0 || !row.has("amount_paise") || row.isNull("amount_paise")) {
                return@fetchAdminRows null
            }
            ExpenseTransaction(
                id = id,
                amountPaise = amount,
                mode = row.optString("mode", ""),
                date = row.optString("txn_date", ""),
                narration = row.optString("narration", ""),
                clientRef = row.optString("client_ref", ""),
                itemName = row.optStringOrNull("item_name"),
            )
        }
    }

    fun recordExpenseTransaction(
        categoryId: Long,
        amountPaise: Long,
        date: String,
        mode: String,
        narration: String,
        clientRef: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
        itemId: String? = null,
    ): WriteResult {
        if (categoryId <= 0) return WriteResult.Rejected(400, "Expense category is required")
        if (amountPaise <= 0) return WriteResult.Rejected(400, "Amount must be positive")
        if (itemId != null && (itemId.isBlank() || itemId.length > 128 || itemId != itemId.trim())) {
            return WriteResult.Rejected(400, "Expense item is invalid")
        }
        if (mode == "cheque" && cheque == null) return WriteResult.Rejected(400, "Cheque details are required")
        if (mode != "cheque" && cheque != null) return WriteResult.Rejected(400, "Cheque details require cheque mode")
        val body = JSONObject()
            .put("amount_paise", amountPaise)
            .put("txn_date", date)
            .put("mode", mode)
            .put("narration", narration)
            .put("client_ref", clientRef)
        if (itemId != null) body.put("item_id", itemId)
        if (cheque != null) body.put("cheque", JSONObject()
            .put("instrument_number", cheque.instrumentNumber)
            .put("instrument_date", cheque.instrumentDate)
            .put("bank_name", cheque.bankName))
        return sessionPost("/expense-categories/$categoryId/transactions", body.toString())
    }

    /** Read company-scoped fixed assets; no client depreciation is calculated. */
    fun fetchFixedAssets(): List<FixedAssetRecord>? = fetchAdminRows("/fixed-assets") { row ->
        val id = row.optLong("id", -1)
        val cost = row.optLong("cost_paise", -1)
        val accumulated = row.optLong("accumulated_depreciation_paise", -1)
        val usefulLife = row.optInt("useful_life_years", -1)
        val activeValue = row.optInt("is_active", -1)
        val name = row.optString("asset_name", "").trim()
        val category = row.optString("category", "").trim()
        if (id < 0 || cost <= 0 || accumulated < 0 || usefulLife <= 0 || activeValue !in 0..1 ||
            name.isEmpty() || category.isEmpty()
        ) return@fetchAdminRows null
        FixedAssetRecord(
            id = id,
            assetName = name,
            category = category,
            costPaise = cost,
            accumulatedDepreciationPaise = accumulated,
            usefulLifeYears = usefulLife,
            purchasedOn = if (row.isNull("purchased_on")) "" else row.optString("purchased_on", ""),
            active = activeValue == 1,
        )
    }

    /** Read server-calculated EMI and principal values for company loan accounts. */
    fun fetchLoanAccounts(): List<LoanAccountRecord>? = fetchAdminRows("/loan-accounts") { row ->
        val id = row.optLong("id", -1)
        val principal = row.optLong("principal_paise", -1)
        val outstanding = row.optLong("outstanding_principal_paise", -1)
        val emi = row.optLong("emi_paise", -1)
        val rate = row.optInt("annual_rate_bps", -1)
        val tenure = row.optInt("tenure_months", -1)
        val activeValue = row.optInt("is_active", -1)
        val lender = row.optString("lender_name", "").trim()
        if (id < 0 || principal <= 0 || outstanding < 0 || emi <= 0 || rate < 0 || tenure <= 0 ||
            activeValue !in 0..1 || lender.isEmpty()
        ) return@fetchAdminRows null
        LoanAccountRecord(
            id = id,
            lenderName = lender,
            principalPaise = principal,
            outstandingPrincipalPaise = outstanding,
            emiPaise = emi,
            annualRateBps = rate,
            tenureMonths = tenure,
            startedOn = if (row.isNull("started_on")) "" else row.optString("started_on", ""),
            active = activeValue == 1,
        )
    }

    /** Read the server-recorded payment split for one company loan account. */
    fun fetchLoanPayments(
        loanAccountId: Long,
        offset: Int = 0,
        limit: Int = 500,
        probeMore: Boolean = false,
    ): List<LoanPaymentRecord>? {
        if (loanAccountId <= 0 || offset < 0 || offset > 1_000_000 || limit !in 1..500) return null
        val probeQuery = if (probeMore) "&probe_more=1" else ""
        return fetchAdminRows("/loan-accounts/$loanAccountId/payments?limit=$limit&offset=$offset$probeQuery") { row ->
            val id = row.optLong("id", -1)
            val amount = row.optLong("amount_paise", -1)
            val principal = row.optLong("principal_paise", -1)
            val interest = row.optLong("interest_paise", -1)
            if (id <= 0 || amount <= 0 || principal < 0 || interest < 0 ||
                !row.has("amount_paise") || row.isNull("amount_paise") ||
                !row.has("principal_paise") || row.isNull("principal_paise") ||
                !row.has("interest_paise") || row.isNull("interest_paise")
            ) return@fetchAdminRows null
            LoanPaymentRecord(
                id = id,
                amountPaise = amount,
                principalPaise = principal,
                interestPaise = interest,
                mode = row.optString("mode", ""),
                date = row.optString("txn_date", ""),
                narration = row.optString("narration", ""),
                clientRef = row.optString("client_ref", ""),
            )
        }
    }

    private fun <T> fetchAdminRows(path: String, map: (JSONObject) -> T?): List<T>? {
        val token = sessionToken ?: return null
        if (!isAdmin) return null
        val request = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val rows = JSONArray(response.body?.string().orEmpty())
                val values = mutableListOf<T>()
                for (index in 0 until rows.length()) {
                    val value = map(rows.getJSONObject(index)) ?: return@use null
                    values += value
                }
                values
            }
        }.getOrNull()
    }

    /** User identities are returned only to a session with company-admin permission. */
    fun fetchCompanyUsers(): List<CompanyUser>? {
        val token = sessionToken ?: return null
        val request = Request.Builder()
            .url("$BASE/company/users")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val users = JSONObject(response.body?.string().orEmpty()).optJSONArray("users")
                    ?: return@use null
                List(users.length()) { index ->
                    val user = users.getJSONObject(index)
                    CompanyUser(
                        id = user.optInt("id"),
                        companyId = user.optString("company_id", ""),
                        username = user.optString("username", ""),
                        displayName = user.optString("display_name", ""),
                        role = user.optString("role", "sales"),
                        active = user.optInt("is_active", 0) == 1,
                        createdAt = user.optString("created_at", ""),
                    )
                }
            }
        }.getOrNull()
    }

    /** Read enrolled devices for the active company; the Worker enforces admin permission. */
    fun fetchOfflineSyncDevices(): List<OfflineSyncDevice>? {
        val body = fetchReport("/offline/devices") ?: return null
        return runCatching {
            val rows = JSONObject(body).optJSONArray("devices") ?: return null
            val devices = List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                OfflineSyncDevice(
                    deviceId = row.optString("device_id", ""),
                    userId = row.optInt("user_id"),
                    displayName = row.optString("display_name", ""),
                    role = row.optString("role", ""),
                    status = row.optString("status", ""),
                    primaryWriter = row.optBoolean("is_primary_writer", false),
                    createdAt = row.optString("created_at", ""),
                    lastSeenAt = row.optString("last_seen_at").takeIf(String::isNotBlank),
                )
            }
            val scope = currentCompanyId
            val context = persistenceContext
            if (scope != null && context != null) {
                val keyStore = OfflineDeviceKeyStore(context)
                keyStore.identity()?.let { identity ->
                    val current = devices.firstOrNull { it.deviceId == identity.deviceId }
                    keyStore.rememberWriterAssignment(
                        companyId = scope,
                        deviceId = identity.deviceId,
                        userId = current?.userId ?: -1,
                        role = current?.role.orEmpty(),
                        status = current?.status.orEmpty(),
                        primaryWriter = current?.primaryWriter == true,
                    )
                }
            }
            devices
        }.getOrNull()
    }

    /** Explicit owner/admin action; registration is idempotently recovered after uncertain responses. */
    fun enrollCurrentDeviceAsPrimaryWriter(context: Context): WriteResult {
        val active = session ?: return WriteResult.NotSignedIn
        if (!configured) return WriteResult.Rejected(503, "The server connection is not configured.")
        if (!isAdmin || active.role !in setOf("owner", "admin")) return WriteResult.Rejected(403, "Only an owner or admin can enroll the posting device.")
        val keyStore = OfflineDeviceKeyStore(context)
        val identity = keyStore.createIdentity() ?: return WriteResult.NetworkError
        val devices = fetchOfflineSyncDevices() ?: return WriteResult.NetworkError
        val existing = devices.firstOrNull { it.deviceId == identity.deviceId }
        val body = JSONObject()
            .put("device_id", identity.deviceId)
            .put("public_key_spki", identity.publicKeySpkiBase64)
            .put("user_id", active.userId)
            .put("display_name", deviceDisplayName())
            .put("role", active.role)
            .put("is_primary_writer", true)
            .toString()
        if (existing != null) {
            if (existing.userId != active.userId) return WriteResult.Rejected(409, "This device key is already assigned to another user.")
        }
        val result = if (existing != null) {
            sessionPatch("/offline/devices/${identity.deviceId}", body)
        } else {
            sessionPost("/offline/devices", body)
        }
        if (result == WriteResult.Ok) {
            keyStore.rememberWriterAssignment(active.companyId, identity.deviceId, active.userId, active.role, "active", true)
        }
        return result
    }

    fun updateOfflineSyncDevice(
        context: Context,
        deviceId: String,
        userId: Int,
        role: String,
        status: String,
        primaryWriter: Boolean,
    ): WriteResult {
        if (!deviceId.matches(Regex("^[0-9a-f]{64}$"))) return WriteResult.Rejected(400, "Device identifier is invalid.")
        val body = JSONObject()
            .put("user_id", userId)
            .put("role", role)
            .put("status", status)
            .put("is_primary_writer", primaryWriter)
            .toString()
        val result = sessionPatch("/offline/devices/$deviceId", body)
        if (result == WriteResult.Ok) {
            val scope = currentCompanyId
            if (scope != null) {
                val keyStore = OfflineDeviceKeyStore(context)
                if (keyStore.identity()?.deviceId == deviceId) {
                    keyStore.rememberWriterAssignment(scope, deviceId, userId, role, status, primaryWriter)
                }
            }
        }
        return result
    }

    private fun deviceDisplayName(): String {
        val maker = android.os.Build.MANUFACTURER.trim()
        val model = android.os.Build.MODEL.trim()
        return listOf(maker, model).filter(String::isNotBlank).joinToString(" ").take(80).ifBlank { "Android device" }
    }

    /** Add a staff login through the company-scoped, server-authorized user route. */
    fun createCompanyUser(username: String, password: String, role: String, displayName: String): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        if (role == "owner") return WriteResult.Rejected(400, "owner accounts must be transferred")
        val body = JSONObject()
            .put("username", username)
            .put("password", password)
            .put("role", role)
            .put("display_name", displayName)
            .toString()
        return sessionPost("/company/users", body)
    }

    data class DeleteCompanyResult(
        val deleted: Boolean,
        val message: String? = null,
        val imageCleanupPending: Boolean = false,
    )

    /** Permanently delete the active company after server-side owner reauthentication. */
    fun deleteCompany(companyCode: String, currentPassword: String): DeleteCompanyResult {
        if (!configured || sessionToken == null) {
            return DeleteCompanyResult(false, "Sign in to the company owner account first.")
        }
        val body = JSONObject()
            .put("company_code", companyCode)
            .put("current_password", currentPassword)
            .toString()
        val req = Request.Builder().url("$BASE/company")
            .header("Content-Type", "application/json")
            .auth()
            .delete(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { response ->
                val payload = JSONObject(response.body?.string().orEmpty().ifBlank { "{}" })
                if (!response.isSuccessful) {
                    DeleteCompanyResult(false, payload.optString("error").ifBlank { "Company deletion failed." })
                } else {
                    DeleteCompanyResult(
                        deleted = payload.optBoolean("ok"),
                        message = payload.optString("error").takeIf(String::isNotBlank),
                        imageCleanupPending = payload.optBoolean("image_cleanup_pending"),
                    )
                }
            }
        }.getOrElse {
            DeleteCompanyResult(false, "Could not reach the server. The company was not reported as deleted.")
        }
    }

    /** Invoice/document numbering prefixes (admin-only to read/write, same gate as settings). */
    data class InvoiceNumbering(
        val invoiceSeries: String,
        val serviceInvoiceSeries: String,
        val creditNoteSeries: String,
        val saleOrderSeries: String,
        val purchaseOrderSeries: String,
        val estimateSeries: String,
        val proformaInvoiceSeries: String,
        val deliveryChallanSeries: String,
        val saleAssetSeries: String,
        val paymentInSeries: String,
    )

    fun fetchInvoiceNumbering(): InvoiceNumbering? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/settings")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val o = JSONObject(res.body?.string().orEmpty())
                InvoiceNumbering(
                    invoiceSeries = o.optString("invoice_series", ""),
                    serviceInvoiceSeries = o.optString("service_invoice_series", ""),
                    creditNoteSeries = o.optString("credit_note_series", "CN"),
                    saleOrderSeries = o.optString("sale_order_series", "SO"),
                    purchaseOrderSeries = o.optString("purchase_order_series", "PO"),
                    estimateSeries = o.optString("estimate_series", "EST"),
                    proformaInvoiceSeries = o.optString("proforma_invoice_series", "PI"),
                    deliveryChallanSeries = o.optString("delivery_challan_series", "DC"),
                    saleAssetSeries = o.optString("sale_asset_series", "FAD"),
                    paymentInSeries = o.optString("payment_in_series", "RCV"),
                )
            }
        }.getOrNull()
    }

    /** Server validates each prefix and preserves its separate financial-year counter. */
    fun updateInvoiceNumbering(
        invoiceSeries: String,
        serviceInvoiceSeries: String,
        creditNoteSeries: String,
        saleOrderSeries: String,
        purchaseOrderSeries: String,
        estimateSeries: String,
        proformaInvoiceSeries: String,
        deliveryChallanSeries: String,
        saleAssetSeries: String,
        paymentInSeries: String,
    ): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        val body = JSONObject()
            .put("invoice_series", invoiceSeries)
            .put("service_invoice_series", serviceInvoiceSeries)
            .put("credit_note_series", creditNoteSeries)
            .put("sale_order_series", saleOrderSeries)
            .put("purchase_order_series", purchaseOrderSeries)
            .put("estimate_series", estimateSeries)
            .put("proforma_invoice_series", proformaInvoiceSeries)
            .put("delivery_challan_series", deliveryChallanSeries)
            .put("sale_asset_series", saleAssetSeries)
            .put("payment_in_series", paymentInSeries)
            .toString()
        val req = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .put(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) WriteResult.Ok
                else {
                    val msg = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, msg.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    // --- recycle bin (inactive parties) --------------------------------------

    /** Deactivated parties, admin-only. Mirrors fetchParties but with active=0. */
    fun fetchInactiveParties(): List<Party>? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/parties?active=0")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val arr = JSONArray(res.body?.string().orEmpty())
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    val openingBalancePaise = o.optLong("opening_balance_paise", 0L)
                    val openingBalanceDir = o.optString("opening_balance_dir", "none")
                        .takeUnless { it == "null" || it.isBlank() } ?: "none"
                    val openingBalanceAsOn = o.optString("opening_balance_as_on")
                        .takeUnless { it == "null" || it.isBlank() }
                    require(PartyOpeningBalancePolicy.isValid(openingBalancePaise, openingBalanceDir, openingBalanceAsOn)) {
                        "party opening balance is invalid"
                    }
                    Party(
                        id = o.optInt("id"),
                        code = o.optString("code", ""),
                        name = o.optString("name", ""),
                        partyType = o.optString("party_type", ""),
                        gstin = if (o.isNull("gstin")) null else o.optString("gstin").ifEmpty { null },
                        phone = if (o.isNull("phone")) null else o.optString("phone").ifEmpty { null },
                        groupId = if (o.isNull("group_id")) null else o.optInt("group_id").takeIf { it > 0 },
                        openingBalancePaise = openingBalancePaise,
                        openingBalanceDir = openingBalanceDir,
                        openingBalanceAsOn = openingBalanceAsOn,
                        stateCode = o.optString("state_code").trim().takeUnless { it.isEmpty() || it == "null" },
                    )
                }
            }
        }.getOrNull()
    }

    /** Restore a deactivated party. Reuses PATCH /parties/:id is_active, same gate as everything else there. */
    fun restoreParty(id: Int): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        return sessionPatch("/parties/$id", JSONObject().put("is_active", true).toString())
    }

    /** Hide a party from active lists without deleting its ledger history. */
    fun deactivateParty(id: Int): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        return sessionPatch("/parties/$id", JSONObject().put("is_active", false).toString())
    }

    /** The current server-selected company; this deployment does not allow client-side switching. */
    fun fetchCompanyProfile(): CompanyProfile? =
        currentCompanyId?.let { companyId ->
            fetchShop()?.let { CompanyProfile(companyId, it.legalName, it.companyCode) }
        }

    /** The company contact endpoint deliberately returns only the company-scoped business phone. */
    fun fetchCompanyContactPhone(): String? {
        val token = sessionToken ?: return null
        val request = Request.Builder()
            .url("$BASE/company/contact")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                JSONObject(response.body?.string().orEmpty())
                    .optString("phone").trim().takeIf(String::isNotBlank)
            }
        }.getOrNull()
    }

    /** Admin-only company card fields from the existing tenant-scoped settings endpoint. */
    fun fetchBusinessCardProfile(): BusinessCardProfile? {
        val token = sessionToken ?: return null
        if (!isAdmin) return null
        val profile = runCatching { fetchCompanyProfile() }.getOrNull() ?: return null
        val request = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val settings = JSONObject(response.body?.string().orEmpty())
                BusinessCardProfile(
                    legalName = settings.optString("legal_name").ifBlank { profile.legalName },
                    companyCode = profile.companyCode,
                    phone = settings.optString("phone").trim().takeIf(String::isNotBlank),
                    phone2 = settings.optString("phone_2").trim().takeIf(String::isNotBlank),
                    email = settings.optString("business_email").trim().takeIf(String::isNotBlank),
                    address = settings.optString("address").trim().takeIf(String::isNotBlank),
                    pincode = settings.optString("pincode").trim().takeIf(String::isNotBlank),
                    description = settings.optString("business_description").trim().takeIf(String::isNotBlank),
                    gstin = settings.optString("gstin").trim().takeIf(String::isNotBlank),
                    showGstin = settings.optString("business_card_show_gstin") == "1",
                    stateCode = settings.optString("state_code").trim().takeIf(String::isNotBlank),
                    gstRegistration = settings.optString("gst_registration").trim().ifBlank { "regular" },
                    businessType = settings.optString("business_type").trim().takeIf(String::isNotBlank),
                    showBusinessType = settings.optString("business_type_show_on_card") == "1",
                    businessCategory = settings.optString("business_category").trim().takeIf(String::isNotBlank),
                    showBusinessCategory = settings.optString("business_category_show_on_card") == "1",
                    signaturePngDataUrl = settings.optString("business_signature_png").trim().takeIf(String::isNotBlank),
                )
            }
        }.getOrNull()
    }

    /** Save admin-editable company card/contact fields through tenant-scoped settings. */
    fun updateBusinessCardProfile(
        legalName: String,
        phone: String,
        phone2: String,
        email: String,
        address: String,
        pincode: String,
        description: String,
        gstin: String,
        showGstin: Boolean,
        businessType: String,
        showBusinessType: Boolean,
        businessCategory: String,
        showBusinessCategory: Boolean,
    ): WriteResult {
        val token = sessionToken ?: return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required.")
        val body = JSONObject()
            .put("legal_name", legalName.trim())
            .put("phone", phone.trim())
            .put("phone_2", phone2.trim())
            .put("business_email", email.trim())
            .put("address", address.trim())
            .put("pincode", pincode.trim())
            .put("business_description", description.trim())
            .put("gstin", gstin.trim().uppercase(java.util.Locale.ROOT))
            .put("business_card_show_gstin", showGstin)
            .put("business_type", businessType)
            .put("business_type_show_on_card", showBusinessType)
            .put("business_category", businessCategory)
            .put("business_category_show_on_card", showBusinessCategory)
            .toString()
        val request = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .put(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) WriteResult.Ok
                else {
                    val error = runCatching {
                        JSONObject(response.body?.string().orEmpty()).optString("error")
                    }.getOrDefault("")
                    WriteResult.Rejected(response.code, error.ifBlank { "server error ${response.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    /** Save or clear the profile signature through the encrypted settings value. */
    fun updateBusinessSignature(signaturePngDataUrl: String): WriteResult {
        val token = sessionToken ?: return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required.")
        val request = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .put(JSONObject().put("business_signature_png", signaturePngDataUrl).toString().toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) WriteResult.Ok
                else {
                    val error = runCatching {
                        JSONObject(response.body?.string().orEmpty()).optString("error")
                    }.getOrDefault("")
                    WriteResult.Rejected(response.code, error.ifBlank { "server error ${response.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    /** Update existing seller tax identity fields; Worker validates both values. */
    fun updateCompanyTaxProfile(stateCode: String, gstRegistration: String): WriteResult {
        val token = sessionToken ?: return WriteResult.NotSignedIn
        if (!isAdmin) return WriteResult.Rejected(403, "Admin access is required.")
        val body = JSONObject()
            .put("state_code", stateCode.trim())
            .put("gst_registration", gstRegistration.trim())
            .toString()
        val request = Request.Builder()
            .url("$BASE/settings")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .put(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) WriteResult.Ok
                else {
                    val error = runCatching {
                        JSONObject(response.body?.string().orEmpty()).optString("error")
                    }.getOrDefault("")
                    WriteResult.Rejected(response.code, error.ifBlank { "server error ${response.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    // --- multi-firm (F44) ----------------------------------------------------

    data class LinkedCompany(
        val companyId: String,
        val companyCode: String?,
        val companyName: String?,
        val username: String,
        val role: String?,
        val current: Boolean,
    )

    /** Companies this signed-in identity can switch into without re-entering a password. */
    fun fetchLinkedCompanies(): List<LinkedCompany>? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/auth/linked-companies")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val payload = res.body?.string().orEmpty()
                // The Worker returns {"companies": [...]}. Accept the old bare
                // array shape too so older deployments remain compatible.
                val arr = if (payload.trimStart().startsWith("[")) {
                    JSONArray(payload)
                } else {
                    JSONObject(payload).optJSONArray("companies") ?: return@use null
                }
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    LinkedCompany(
                        companyId = o.optString("company_id", ""),
                        companyCode = o.optStringOrNull("company_code"),
                        companyName = o.optStringOrNull("company_name"),
                        username = o.optString("username", ""),
                        role = o.optStringOrNull("role"),
                        current = o.optBoolean("current", false),
                    )
                }
            }
        }.getOrNull()
    }

    /**
     * Link another company's account to this signed-in identity. Requires THAT
     * company's own password — the server never trusts the current session as
     * proof of a second company's credential.
     */
    fun linkCompany(companyCode: String, username: String, password: String): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        val body = JSONObject().apply {
            put("company_code", companyCode)
            put("username", username)
            put("password", password)
        }.toString()
        return sessionPostAuthed("/auth/link-company", body, t)
    }

    /** Switch the active session to a linked company. Replaces the stored session on success. */
    fun switchCompany(companyId: String): com.example.pos.auth.SessionAuthPolicy.Session? {
        val t = sessionToken ?: return null
        val body = JSONObject().put("company_id", companyId).toString()
        val req = Request.Builder()
            .url("$BASE/auth/switch-company")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val switched = com.example.pos.auth.SessionAuthPolicy.parseLogin(res.body?.string().orEmpty())
                if (switched != null) {
                    setActiveSession(switched)
                }
                switched
            }
        }.getOrNull()
    }

    /** Shared with linkCompany/other same-shape posts: same WriteResult mapping as sessionPost, explicit token. */
    private fun sessionPostAuthed(path: String, body: String, token: String): WriteResult {
        val req = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) WriteResult.Ok
                else {
                    val msg = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, msg.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    /** A rendered bill, plus the invoice number to name the file after. */
    data class Bill(val html: String, val invoiceNo: String?)

    /**
     * The rendered bill for a sale. Null if it cannot be fetched — which for an
     * unsynced sale is the normal case, since the invoice number is assigned
     * server-side.
     *
     * The invoice number is read out of the document's own <title>, which the
     * Worker sets to "<DOC TYPE> <invoice no>" precisely so a client can name a
     * saved or shared file without a second request.
     */
    suspend fun fetchBill(clientRef: String, format: String): Bill? {
        val req = Request.Builder()
            .url("$BASE/sales/$clientRef?format=$format").auth().build()

        return CancellableRequestAwaiter.await { callbacks ->
            val call = http.newCall(req)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    callbacks.onFailure(error)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val bill = response.use { res ->
                            if (!res.isSuccessful) return@use null
                            val html = res.body?.string() ?: return@use null
                            val title = Regex("<title>([^<]*)</title>").find(html)?.groupValues?.get(1)
                            Bill(html, title?.trim()?.substringAfterLast(' ')?.ifBlank { null })
                        }
                        callbacks.onSuccess(bill)
                    } catch (error: Exception) {
                        callbacks.onFailure(error)
                    }
                }
            })
            RequestCancellation { call.cancel() }
        }
    }

    /**
     * Push one queued sale.
     *
     * @return true if the sale is stored server-side. That includes the
     *   duplicate case: the API returns 200 with `duplicate: true` when this
     *   client_ref already exists, which means an earlier attempt succeeded
     *   and only its response was lost. Either way the local row is done.
     *   Returns false for anything worth retrying (network down, 5xx).
     * @throws PermanentRejection for 4xx, which retrying will never fix.
     */
    fun pushSale(sale: SaleEntity): Boolean {
        val documentDetails = runCatching { JSONObject(sale.documentDetailsJson) }
            .getOrDefault(JSONObject())
        val invoiceDiscountPaise = documentDetails.optInt("_invoice_discount_paise", 0).coerceAtLeast(0)
        documentDetails.remove("_invoice_discount_paise")
        val payload = JSONObject()
            .put("client_ref", sale.clientRef)
            .put("source", "android")
            .put("total", sale.totalPaise)
            .put("items", JSONArray(sale.itemsJson))
            .put("invoice_discount_paise", invoiceDiscountPaise)
            .put("document_details", documentDetails)
            // A legacy sale uses one payment_mode. Split sales carry their exact
            // settlement allocations so the server can debit each account.
            .apply {
                 if (sale.paymentsJson == null) put("payment_mode", sale.paymentMode)
                 else put("payments", JSONArray(sale.paymentsJson))
                if (sale.partyId != null && sale.paymentMode == "credit") put("party_id", sale.partyId)
             }
            .toString()

        val req = Request.Builder()
            .url("$BASE/sales")
            .auth()
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON))
            .build()

        return http.newCall(req).execute().use { res ->
            when {
                res.isSuccessful -> true                 // 201 new, or 200 duplicate
                res.code in 400..499 ->
                    // Rejected payload or bad token. Retrying forever won't
                    // fix it and would block every sale behind it.
                    throw PermanentRejection(res.code, res.body?.string().orEmpty())
                else -> false                            // 5xx -> retry later
            }
        }
    }

    /** Verifies a durable local GRN and returns the Worker-assigned FIFO lot identities. */
    fun pushGoodsReceipt(
        grn: LocalGrnEntity,
        lines: List<LocalGrnLineEntity>,
        cachedSupplierName: String?,
    ): RecordedGoodsReceipt? {
        if (!configured) return null
        val source = runCatching { JSONObject(grn.sourceJson) }.getOrElse {
            throw PermanentRejection(400, "Saved GRN supplier source is invalid")
        }
        val supplierName = source.optString("supplier_name").trim().ifBlank { cachedSupplierName?.trim().orEmpty() }
        if (supplierName.isBlank() || source.optInt("supplier_id", -1) != grn.supplierId ||
            source.optString("source_type") != "approved_purchase_order"
        ) throw PermanentRejection(400, "Saved GRN supplier source is invalid")
        if (lines.isEmpty() || lines.size > 200) throw PermanentRejection(400, "Saved GRN line count is invalid")
        val payloadLines = JSONArray()
        lines.forEach { line ->
            if (line.scope != grn.scope || line.grnClientRef != grn.clientRef ||
                line.costSource !in setOf("approved_po", "delivery_document", "last_approved_invoice", "cost_pending") ||
                line.costPending != (line.costSource == "cost_pending") ||
                (line.purchaseOrderId == null) != (line.purchaseOrderLineNumber == null) ||
                (line.costSource == "approved_po" && line.purchaseOrderId.isNullOrBlank()) ||
                (line.costSource == "delivery_document" && (line.unitCostPaise < 0L || line.sourceDocumentRef.isNullOrBlank())) ||
                (line.costSource == "last_approved_invoice" && (!line.ownerApproved || line.sourceDocumentRef.isNullOrBlank())) ||
                (line.costSource == "cost_pending" && line.ownerApproved.not())
            ) throw PermanentRejection(400, "Saved GRN has an unsupported cost source")
            payloadLines.put(
                JSONObject()
                    .put("product_id", line.productId)
                    .put("qty_milli", line.quantityMilli)
                    .put("purchase_order_id", line.purchaseOrderId ?: JSONObject.NULL)
                    .put("purchase_order_line_no", line.purchaseOrderLineNumber ?: JSONObject.NULL)
                    .put("delivery_unit_cost_paise", if (line.costSource == "delivery_document") line.unitCostPaise else JSONObject.NULL)
                    .put("delivery_document_ref", if (line.costSource == "delivery_document") line.sourceDocumentRef else JSONObject.NULL)
                    .put("delivery_price_approved", line.costSource == "delivery_document" && line.ownerApproved)
                    .put("last_invoice_price_approved", line.costSource == "last_approved_invoice" && line.ownerApproved)
                    .put("cost_pending_approved", line.costSource == "cost_pending" && line.ownerApproved)
                    .put("allow_pending_cost_sale", line.allowPendingSale)
                    .put("allow_over_receipt", line.overReceiptApproved)
                    .put("owner_approval_reason", line.ownerApprovalReason ?: JSONObject.NULL),
            )
        }
        val payload = JSONObject()
            .put("client_ref", grn.clientRef)
            .put("business_date", grn.businessDate)
            .put("supplier_name", supplierName)
            .put("party_id", grn.supplierId)
            .put("lines", payloadLines)
            .toString()
        val request = Request.Builder()
            .url("$BASE/grns")
            .auth()
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON))
            .build()
        return http.newCall(request).execute().use { response ->
            if (response.code in 400..499) throw PermanentRejection(response.code, response.body?.string().orEmpty())
            if (!response.isSuccessful) return@use null
            runCatching {
                val body = JSONObject(response.body?.string().orEmpty())
                require(body.optBoolean("ok"))
                val remoteGrnId = body.getLong("grn_id")
                val totalCostPaise = body.getLong("total_cost_paise")
                val rows = body.getJSONArray("lots")
                require(remoteGrnId > 0L && totalCostPaise >= 0L && rows.length() == lines.size)
                val localByLine = lines.associateBy { it.lineNumber }
                val lots = List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    val lineNumber = row.getInt("line_no")
                    val productId = row.getString("product_id")
                    val local = localByLine[lineNumber] ?: error("Worker returned an unknown GRN line")
                    val unitCostPaise = row.getLong("unit_cost_paise")
                    val lineCostPaise = row.getLong("cost_paise")
                    val costSource = row.getString("cost_source")
                    val costPending = row.getBoolean("cost_pending")
                    val sourceDocumentRef = if (row.isNull("source_document_ref")) null else row.getString("source_document_ref")
                    val estimated = row.getBoolean("estimated")
                    val ownerApproved = row.getBoolean("owner_approved")
                    val allowPendingSale = row.getBoolean("allow_pending_sale")
                    val remainingQuantityMilli = row.getLong("remaining_quantity_milli")
                    val remainingCostPaise = row.getLong("remaining_cost_paise")
                    val allowWorkerCostAuthority = local.costSource == "last_approved_invoice"
                    require(
                        unitCostPaise in 0..9_007_199_254_740_991L && lineCostPaise in 0..9_007_199_254_740_991L &&
                            local.productId == productId && local.costSource == costSource &&
                            (allowWorkerCostAuthority || (local.unitCostPaise == unitCostPaise && local.totalCostPaise == lineCostPaise)) &&
                            local.costPending == costPending && (allowWorkerCostAuthority || local.sourceDocumentRef == sourceDocumentRef) &&
                            estimated == (local.costSource == "last_approved_invoice") && local.ownerApproved == ownerApproved &&
                            local.allowPendingSale == allowPendingSale &&
                            remainingQuantityMilli in 0..local.quantityMilli && remainingCostPaise in 0..lineCostPaise &&
                            (!allowWorkerCostAuthority || (!sourceDocumentRef.isNullOrBlank() && !costPending && ownerApproved && estimated)),
                    )
                    require(remainingCostPaise <= totalCostPaise)
                    RemoteGrnLot(
                        lineNumber,
                        productId,
                        unitCostPaise,
                        lineCostPaise,
                        costSource,
                        costPending,
                        sourceDocumentRef,
                        estimated,
                        ownerApproved,
                        allowPendingSale,
                        row.getLong("stock_lot_id").also { require(it in 1..9_007_199_254_740_991L) },
                        remainingQuantityMilli,
                        remainingCostPaise,
                    )
                }
                require(lots.map { it.lineNumber }.toSet().size == lines.size)
                require(totalCostPaise in 0..9_007_199_254_740_991L &&
                    lots.fold(0L) { sum, lot -> Math.addExact(sum, lot.totalCostPaise) } == totalCostPaise)
                RecordedGoodsReceipt(remoteGrnId, totalCostPaise, lots)
            }.getOrElse { throw PermanentRejection(response.code, "Worker GRN response did not match the saved receipt") }
        }
    }

    class PermanentRejection(val code: Int, rawBody: String) : Exception(
        runCatching { JSONObject(rawBody).optString("error", "") }
            .getOrDefault("")
            .ifBlank { "server error $code" },
    )

    /** The merchant's UPI payment link for an amount, plus the payee shown. */
    data class UpiPayment(val uri: String, val amountPaise: Int, val vpa: String, val payeeName: String)

    /**
     * Ask the Worker for the canonical UPI payment URI for an amount, so the
     * counter can render a scannable QR. The till token carries sales.create,
     * which the endpoint requires. Returns null if no merchant VPA is configured
     * (409) or on any failure — generating a QR is a convenience, never a
     * payment confirmation, so a failure must simply hide the QR.
     */
    fun fetchUpiPaymentUri(amountPaise: Int, note: String? = null, ref: String? = null): UpiPayment? {
        if (!configured) return null
        val built = com.example.pos.payment.UpiQrPolicy.build(amountPaise, note, ref)
        if (built !is com.example.pos.payment.UpiQrPolicy.Result.Ok) return null
        val req = Request.Builder().url("$BASE${built.path}").auth().build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val o = JSONObject(res.body?.string().orEmpty())
            val uri = o.optString("uri", "")
            if (uri.isBlank()) return@use null
            UpiPayment(
                uri = uri,
                amountPaise = o.optInt("amount_paise", amountPaise),
                vpa = o.optString("vpa", ""),
                payeeName = o.optString("payee_name", ""),
            )
        }
    }

    // --- session-authed feature calls (Phase 5/6) ---------------------------
    // These use the in-memory session token, so the user must be signed in with
    // a role the server permits (inventory.write / admin.all). They return a
    // typed outcome so the UI can message precisely; they never silently
    // succeed on a rejected write.

    /** Outcome of a session-authed write, so the UI can tell apart the cases. */
    sealed class WriteResult {
        object Ok : WriteResult()
        object NotSignedIn : WriteResult()
        /** Server refused (e.g. 409 duplicate/compliance, 400 bad input, 403). */
        data class Rejected(val code: Int, val message: String) : WriteResult()
        object NetworkError : WriteResult()
    }

    private sealed class SessionPostBody {
        data class Success(val body: String) : SessionPostBody()
        object NotSignedIn : SessionPostBody()
        data class Rejected(val code: Int, val message: String, val retryable: Boolean) : SessionPostBody()
        object NetworkError : SessionPostBody()
    }

    private fun sessionPostWithBody(path: String, body: String): SessionPostBody {
        val t = sessionToken ?: return SessionPostBody.NotSignedIn
        val req = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                val responseBody = res.body?.string().orEmpty()
                if (res.isSuccessful) SessionPostBody.Success(responseBody)
                else {
                    val payload = runCatching { JSONObject(responseBody) }.getOrNull()
                    val message = payload?.optString("error", "").orEmpty()
                    SessionPostBody.Rejected(
                        res.code,
                        message.ifBlank { "server error ${res.code}" },
                        payload?.optBoolean("retryable", false) == true,
                    )
                }
            }
        }.getOrDefault(SessionPostBody.NetworkError)
    }

    private fun sessionPost(path: String, body: String): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        val req = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) WriteResult.Ok
                else {
                    val msg = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, msg.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    private fun sessionPut(path: String, body: String): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        val req = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .put(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) WriteResult.Ok
                else {
                    val msg = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, msg.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    private fun sessionPatch(path: String, body: String): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        val req = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .patch(body.toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) WriteResult.Ok
                else {
                    val msg = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, msg.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    private fun sessionDelete(path: String): WriteResult {
        val t = sessionToken ?: return WriteResult.NotSignedIn
        val req = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $t")
            .delete()
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) WriteResult.Ok
                else {
                    val msg = runCatching {
                        JSONObject(res.body?.string().orEmpty()).optString("error", "")
                    }.getOrDefault("")
                    WriteResult.Rejected(res.code, msg.ifBlank { "server error ${res.code}" })
                }
            }
        }.getOrDefault(WriteResult.NetworkError)
    }

    /**
     * Post a stock-in/out adjustment. The server posts the ledger entry and
     * updates FIFO lots; this client only builds a valid request. Requires a
     * signed-in session with inventory.write (owner/admin have it).
     */
    fun addStockAdjustment(
        productId: String,
        direction: com.example.pos.stock.StockAdjustPolicy.Direction,
        quantityMilli: Long,
        reason: String,
        costPaise: Long?,
        clientRef: String,
        narration: String = "",
    ): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = com.example.pos.stock.StockAdjustPolicy.requestBodyMilli(
            productId, direction, quantityMilli, reason, costPaise, clientRef, narration,
        )
        return sessionPost("/stock-adjustments", body)
    }

    /** Create an item through the admin-gated server route. */
    fun createItem(
        id: String,
        name: String,
        kind: String,
        pricePaise: Int,
        gstRateBps: Int,
        unit: String,
        taxCode: String,
        code: String,
        barcode: String,
        purchasePricePaise: Int? = null,
        openingStockQty: Int = 0,
        minimumStockQty: Int? = null,
        itemLocation: String = "",
        discountType: String = "",
        saleDiscount: String = "",
        priceMode: String = "",
        category: String = "general",
        primaryUnitLabel: String = unit,
        secondaryUnitLabel: String = "",
        secondaryUnitUqc: String = "",
        secondaryToPrimaryMilli: Long? = null,
    ): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = JSONObject()
            .put("id", id.trim())
            .put("name", name.trim())
            .put("kind", kind)
            .put("price", pricePaise)
            .put("gst_rate_bps", gstRateBps)
            .put("unit", unit)
            .put("primary_unit_label", primaryUnitLabel.trim())
            .put("tax_code", taxCode.trim())
            .put("category", com.example.pos.item.ItemCategoryPolicy.normalize(category))
            .apply {
                if (code.trim().isNotEmpty()) put("code", code.trim())
                if (barcode.trim().isNotEmpty()) put("barcode", barcode.trim())
                if (purchasePricePaise != null) put("purchase_price_paise", purchasePricePaise)
                if (openingStockQty > 0) put("opening_stock_qty", openingStockQty)
                if (minimumStockQty != null) put("minimum_stock_qty", minimumStockQty)
                if (itemLocation.trim().isNotEmpty()) put("item_location", itemLocation.trim())
                if (discountType.trim().isNotEmpty()) put("discount_type", discountType.trim())
                if (saleDiscount.trim().isNotEmpty()) put("sale_discount", saleDiscount.trim())
                if (priceMode.isNotEmpty()) put("price_mode", priceMode)
                if (secondaryUnitLabel.trim().isNotEmpty()) {
                    put("secondary_unit_label", secondaryUnitLabel.trim())
                    put("secondary_unit_uqc", secondaryUnitUqc)
                    put("secondary_to_primary_milli", secondaryToPrimaryMilli)
                }
            }
            .toString()
        return sessionPost("/items", body)
    }

    data class CompanyUnit(val id: String, val name: String, val uqc: String)

    fun fetchCompanyUnits(): List<CompanyUnit>? {
        if (!signedIn || !canWriteInventory) return null
        val body = fetchReport("/unit-library") ?: return null
        return runCatching {
            val root = JSONObject(body)
            val rows = root.optJSONArray("custom") ?: JSONArray()
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                CompanyUnit(row.getString("id"), row.getString("name"), row.getString("uqc"))
            }
        }.getOrNull()
    }

    fun createCompanyUnit(name: String, uqc: String): WriteResult {
        if (!signedIn || !canWriteInventory) return WriteResult.Rejected(403, "Inventory access is required")
        val cleanName = name.trim()
        if (cleanName.isBlank() || cleanName.length > 40 || uqc.isBlank()) {
            return WriteResult.Rejected(400, "Enter a unit name and a valid GST unit code")
        }
        return sessionPost("/unit-library", JSONObject().put("name", cleanName).put("uqc", uqc).toString())
    }

    sealed class ItemImportResult {
        data class Preview(
            val totalRows: Int,
            val newRows: Int,
            val updatedRows: Int,
            val issues: List<ImportRowIssue>,
            val rowSummary: List<String>,
        ) : ItemImportResult()
        data class Ok(
            val totalRows: Int,
            val created: Int,
            val updated: Int,
            val reconciled: Int,
            val unchanged: Int,
            val skipped: Int,
            val valueMismatches: Int,
            val errors: Int,
            val issues: List<ImportRowIssue> = emptyList(),
            val warnings: List<ImportRowIssue> = emptyList(),
        ) : ItemImportResult()
        object NotSignedIn : ItemImportResult()
        data class NetworkError(val message: String) : ItemImportResult()
        data class Rejected(
            val code: Int,
            val message: String,
            val issues: List<ImportRowIssue> = emptyList(),
        ) : ItemImportResult()
    }

    /** Import validated catalogue rows; the Worker returns a per-row report. */
    fun importItems(csv: String): ItemImportResult = importItems(csv.toByteArray(Charsets.UTF_8), "text/csv")

    /** Upload CSV or an XLS/XLSX workbook for server-side conversion and row validation. */
    fun importItems(bytes: ByteArray, contentType: String, reconcileExistingStock: Boolean = false, preview: Boolean = false): ItemImportResult {
        val t = sessionToken ?: return ItemImportResult.NotSignedIn
        val req = Request.Builder()
            .url("$BASE/items/import?reconcile_stock=${if (reconcileExistingStock) 1 else 0}&preview=${if (preview) 1 else 0}")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", contentType)
            .post(bytes.toRequestBody(contentType.toMediaType()))
            .build()
        return runCatching {
            // Workbook validation may involve many sequential D1 reads. Give
            // item imports a longer budget without slowing ordinary POS calls.
            http.newBuilder()
                .callTimeout(2, TimeUnit.MINUTES)
                .readTimeout(2, TimeUnit.MINUTES)
                .writeTimeout(1, TimeUnit.MINUTES)
                .build()
                .newCall(req)
                .execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val body = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val message = body?.optString("error", "")?.ifBlank { null }
                        ?: body?.optJSONArray("errors")?.optJSONObject(0)?.optString("error", "")?.ifBlank { null }
                        ?: "server error ${res.code}"
                    return@use ItemImportResult.Rejected(res.code, message, importRowIssues(body))
                }
                if (preview) {
                    val actions = body?.optJSONArray("actions") ?: JSONArray()
                    val creates = mutableListOf<String>()
                    val updates = mutableListOf<String>()
                    for (index in 0 until actions.length()) {
                        val action = actions.optJSONObject(index) ?: continue
                        val line = action.optInt("line", index + 1)
                        val name = action.optString("name", "").ifBlank { "(unnamed row)" }
                        when (action.optString("action")) {
                            "new" -> creates += "Row $line · New · $name"
                            "update" -> updates += "Row $line · Update · $name"
                        }
                    }
                    return@use ItemImportResult.Preview(
                        totalRows = body?.optInt("total_rows", 0) ?: 0,
                        newRows = creates.size,
                        updatedRows = updates.size,
                        issues = importRowIssues(body),
                        rowSummary = creates + updates,
                    )
                }
                ItemImportResult.Ok(
                    totalRows = body?.optInt("total_rows", 0) ?: 0,
                    created = body?.optInt("created", 0) ?: 0,
                    updated = body?.optInt("updated", 0) ?: 0,
                    reconciled = body?.optInt("reconciled", 0) ?: 0,
                    unchanged = body?.optInt("unchanged", 0) ?: 0,
                    skipped = body?.optInt("skipped", 0) ?: 0,
                    valueMismatches = body?.optJSONArray("value_mismatches")?.length() ?: 0,
                    errors = body?.optJSONArray("errors")?.length() ?: 0,
                    issues = importRowIssues(body),
                    warnings = importRowIssues(body, "warnings") + importRowIssues(body, "value_mismatches"),
                )
            }
        }.getOrElse { error ->
            ItemImportResult.NetworkError(error.message ?: error::class.java.simpleName)
        }
    }

    sealed class PartyImportResult {
        data class Preview(
            val totalRows: Int,
            val newRows: Int,
            val updatedRows: Int,
            val issues: List<ImportRowIssue>,
            val rowSummary: List<String>,
        ) : PartyImportResult()
        data class Ok(
            val totalRows: Int,
            val created: Int,
            val updated: Int,
            val errors: Int,
            val issues: List<ImportRowIssue> = emptyList(),
            val warnings: List<ImportRowIssue> = emptyList(),
        ) : PartyImportResult()
        object NotSignedIn : PartyImportResult()
        data class NetworkError(val message: String) : PartyImportResult()
        data class Rejected(
            val code: Int,
            val message: String,
            val issues: List<ImportRowIssue> = emptyList(),
        ) : PartyImportResult()
    }

    /** Import validated party rows; opening balances are posted by the Worker ledger route. */
    fun importParties(csv: String): PartyImportResult = importParties(csv.toByteArray(Charsets.UTF_8), "text/csv")

    fun previewParties(bytes: ByteArray, contentType: String, partyType: String = "customer", openingBalanceDir: String = "dr"):
        PartyImportResult = importParties(bytes, contentType, partyType, openingBalanceDir, preview = true)

    /** Upload CSV or XLS/XLSX for server-side conversion and party row validation. */
    fun importParties(
        bytes: ByteArray,
        contentType: String,
        partyType: String = "customer",
        openingBalanceDir: String = "dr",
        preview: Boolean = false,
    ): PartyImportResult {
        val t = sessionToken ?: return PartyImportResult.NotSignedIn
        val req = Request.Builder()
            .url("$BASE/parties/import?party_type=$partyType&opening_balance_dir=$openingBalanceDir&preview=${if (preview) 1 else 0}")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", contentType)
            .post(bytes.toRequestBody(contentType.toMediaType()))
            .build()
        return runCatching {
            // Spreadsheet validation may perform many server-side row checks.
            // Match the item-import budget so larger party files do not appear
            // to stop after the opening-balance prompt.
            http.newBuilder()
                .callTimeout(2, TimeUnit.MINUTES)
                .readTimeout(2, TimeUnit.MINUTES)
                .writeTimeout(1, TimeUnit.MINUTES)
                .build()
                .newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val body = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val message = body?.optString("error", "")?.ifBlank { null }
                        ?: body?.optJSONArray("errors")?.optJSONObject(0)?.optString("error", "")?.ifBlank { null }
                        ?: "server error ${res.code}"
                    return@use PartyImportResult.Rejected(res.code, message, importRowIssues(body))
                }
                if (preview) {
                    val actions = body?.optJSONArray("actions") ?: JSONArray()
                    val newRows = mutableListOf<String>()
                    val updatedRows = mutableListOf<String>()
                    for (index in 0 until actions.length()) {
                        val action = actions.optJSONObject(index) ?: continue
                        val line = action.optInt("line", index + 1)
                        val name = action.optString("name", "").ifBlank { "(unnamed row)" }
                        when (action.optString("action")) {
                            "new" -> newRows += "Row $line · New · $name"
                            "update" -> updatedRows += "Row $line · Update · $name"
                            "error" -> Unit
                        }
                    }
                    return@use PartyImportResult.Preview(
                        totalRows = body?.optInt("total_rows", 0) ?: 0,
                        newRows = newRows.size,
                        updatedRows = updatedRows.size,
                        issues = importRowIssues(body),
                        rowSummary = newRows + updatedRows,
                    )
                }
                PartyImportResult.Ok(
                    totalRows = body?.optInt("total_rows", 0) ?: 0,
                    created = body?.optInt("created", 0) ?: 0,
                    updated = body?.optInt("updated", 0) ?: 0,
                    errors = body?.optJSONArray("errors")?.length() ?: 0,
                    issues = importRowIssues(body),
                    warnings = importRowIssues(body, "warnings"),
                )
            }
        }.getOrElse { error ->
            PartyImportResult.NetworkError(error.message ?: error::class.java.simpleName)
        }
    }

    sealed class StockImportResult {
        data class Ok(val totalRows: Int, val added: Int, val errors: Int) : StockImportResult()
        object NotSignedIn : StockImportResult()
        object NetworkError : StockImportResult()
        data class Rejected(val code: Int, val message: String) : StockImportResult()
    }

    /** Import opening stock; the Worker posts the FIFO lot and ledger entry. */
    fun importStock(csv: String): StockImportResult =
        importStock(csv.toByteArray(Charsets.UTF_8), "text/csv")

    /** Upload a CSV/XLS/XLSX stock-addition sheet through the Worker importer. */
    fun importStock(bytes: ByteArray, contentType: String): StockImportResult {
        val t = sessionToken ?: return StockImportResult.NotSignedIn
        val req = Request.Builder()
            .url("$BASE/stock/import")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", contentType)
            .post(bytes.toRequestBody(contentType.toMediaType()))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val body = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val message = body?.optString("error", "")?.ifBlank { null }
                        ?: body?.optJSONArray("errors")?.optJSONObject(0)?.optString("error", "")?.ifBlank { null }
                        ?: "server error ${res.code}"
                    return@use StockImportResult.Rejected(res.code, message)
                }
                StockImportResult.Ok(
                    totalRows = body?.optInt("total_rows", 0) ?: 0,
                    added = body?.optInt("added", 0) ?: 0,
                    errors = body?.optJSONArray("errors")?.length() ?: 0,
                )
            }
        }.getOrDefault(StockImportResult.NetworkError)
    }

    data class StockReconcileResult(
        val totalRows: Int,
        val adjusted: Int,
        val unchanged: Int,
        val preview: Boolean,
        val messages: List<String>,
    )

    sealed class StockReconcileCall {
        data class Ok(val result: StockReconcileResult) : StockReconcileCall()
        object NotSignedIn : StockReconcileCall()
        object NetworkError : StockReconcileCall()
        data class Rejected(val code: Int, val message: String) : StockReconcileCall()
    }

    /** Preview or apply a physical count through ledger-backed stock adjustments. */
    fun reconcileStock(
        bytes: ByteArray,
        contentType: String,
        batchRef: String,
        preview: Boolean,
    ): StockReconcileCall {
        val token = sessionToken ?: return StockReconcileCall.NotSignedIn
        val query = if (preview) "?preview=1" else ""
        val request = Request.Builder()
            .url("$BASE/stock-adjustments/reconcile$query")
            .header("Authorization", "Bearer $token")
            .header("X-Batch-Ref", batchRef)
            .header("Content-Type", contentType)
            .post(bytes.toRequestBody(contentType.toMediaType()))
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                val body = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull()
                if (!response.isSuccessful) {
                    return@use StockReconcileCall.Rejected(
                        response.code,
                        body?.optString("error")?.ifBlank { null } ?: "server error ${response.code}",
                    )
                }
                val messages = mutableListOf<String>()
                val proposed = body?.optJSONArray("proposed_items")
                if (proposed != null) for (i in 0 until proposed.length()) {
                    val row = proposed.getJSONObject(i)
                    val direction = if (row.optString("direction") == "in") "Add" else "Remove"
                    val cost = IndianNumberPolicy.currencyFromPaise(row.optLong("cost_paise"))
                    messages += "${row.optString("product_id")}: $direction ${row.optInt("qty")} units; value $cost"
                }
                val unchangedRows = body?.optJSONArray("unchanged_items")
                if (unchangedRows != null) for (i in 0 until unchangedRows.length()) {
                    val row = unchangedRows.getJSONObject(i)
                    messages += "${row.optString("product_id")}: already at ${row.optInt("qty")} units"
                }
                val adjustedRows = body?.optJSONArray("adjusted_items")
                if (adjustedRows != null) for (i in 0 until adjustedRows.length()) {
                    val row = adjustedRows.getJSONObject(i)
                    val direction = if (row.optString("direction") == "in") "Added" else "Removed"
                    messages += "${row.optString("product_id")}: $direction ${row.optInt("qty")} units"
                }
                val errors = body?.optJSONArray("errors")
                if (errors != null) for (i in 0 until errors.length()) {
                    val row = errors.getJSONObject(i)
                    messages += "Row ${row.optInt("line")}, ${row.optString("product_id")}: ${row.optString("error")}"
                }
                StockReconcileCall.Ok(
                    StockReconcileResult(
                        totalRows = body?.optInt("total_rows") ?: 0,
                        adjusted = body?.optInt("adjusted") ?: 0,
                        unchanged = body?.optInt("unchanged") ?: 0,
                        preview = body?.optBoolean("preview") ?: preview,
                        messages = messages,
                    ),
                )
            }
        }.getOrDefault(StockReconcileCall.NetworkError)
    }

    /** Minimal cashier projection. No contact, tax, supplier or financial fields. */
    data class Customer(val id: Int, val code: String, val name: String)

    sealed class CustomerLookupResult {
        data class Loaded(val customers: List<Customer>, val sessionId: String) : CustomerLookupResult()
        data class Failed(val reason: CustomerLookupPolicy.Failure) : CustomerLookupResult()
    }

    /** Session-only lookup. Never falls back to /parties or the compiled till token. */
    fun fetchCustomers(): CustomerLookupResult {
        val current = session
            ?: return CustomerLookupResult.Failed(CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED)
        if (!SessionAuthPolicy.canReadCustomers(current.role)) {
            return CustomerLookupResult.Failed(CustomerLookupPolicy.Failure.FORBIDDEN)
        }
        return runCatching {
            val req = Request.Builder().url("$BASE/customers")
                .header("Authorization", "Bearer ${current.token}").build()
            http.newCall(req).execute().use { res ->
                if (!CustomerLookupPolicy.isCurrentSession(current.lookupId, customerLookupSessionId)) {
                    return@use CustomerLookupResult.Failed(CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED)
                }
                val failure = CustomerLookupPolicy.failureForStatus(res.code)
                if (failure != null) {
                    return@use CustomerLookupResult.Failed(failure)
                }
                val arr = JSONArray(res.body?.string().orEmpty())
                val customers = List(arr.length()) { i ->
                    val row = arr.getJSONObject(i)
                    Customer(row.getInt("id"), row.getString("code"), row.getString("name")).also {
                        require(it.id > 0 && it.code.isNotBlank() && it.name.isNotBlank())
                    }
                }
                synchronized(customerCache) { customerCache[current.lookupId] = customers }
                CustomerLookupResult.Loaded(customers, current.lookupId)
            }
        }.getOrElse { CustomerLookupResult.Failed(CustomerLookupPolicy.Failure.CONNECTION) }
    }

    /** Return the last successful customer lookup for this live login, if any. */
    fun cachedCustomers(): CustomerLookupResult {
        val current = session
            ?: return CustomerLookupResult.Failed(CustomerLookupPolicy.Failure.SIGN_IN_REQUIRED)
        if (!SessionAuthPolicy.canReadCustomers(current.role)) {
            return CustomerLookupResult.Failed(CustomerLookupPolicy.Failure.FORBIDDEN)
        }
        val customers = synchronized(customerCache) { customerCache[current.lookupId] }
            ?: return CustomerLookupResult.Failed(CustomerLookupPolicy.Failure.CONNECTION)
        return CustomerLookupResult.Loaded(customers, current.lookupId)
    }

    /** A party row as listed by GET /parties. */
    data class Party(
        val id: Int,
        val code: String,
        val name: String,
        val partyType: String,
        val gstin: String?,
        val phone: String?,
        val groupId: Int? = null,
        val lastTransactionDate: String? = null,
        val networkLinked: Boolean = false,
        val openingBalancePaise: Long = 0L,
        val openingBalanceDir: String = "none",
        val openingBalanceAsOn: String? = null,
        val stateCode: String? = null,
    )

    /** Company-scoped customer and saved-location projection for opt-in geofencing. */
    data class PartyGeofenceEntry(
        val id: Int,
        val code: String,
        val name: String,
        val latitudeE7: Long?,
        val longitudeE7: Long?,
        val radiusM: Int?,
        val captureAccuracyM: Int?,
        val capturedAt: String?,
    )

    data class PartyGeofenceState(
        val policyVersion: String?,
        val consentedAt: String?,
        val revokedAt: String?,
        val shiftStartedAt: String?,
        val shiftExpiresAt: String?,
    )

    data class PartyReminderSettings(
        val enabled: Boolean,
        val firstAfterDays: Int?,
        val repeatEveryDays: Int?,
    )

    data class PartyNetworkEntry(
        val invitationId: String,
        val status: String,
        val expiresAt: String,
        val partyId: Int,
        val direction: String,
        val code: String,
        val name: String,
        val partyType: String,
    )

    data class PartyNetworkInvite(val invitationId: String, val code: String, val expiresAt: String)

    data class PartyBalance(val party: Party, val outstandingPaise: Long)

    data class PartyGroup(
        val id: Int,
        val name: String,
        val label: String?,
        val description: String?,
    )

    data class BankAccount(
        val id: String,
        val accountName: String,
        val bankName: String?,
        val accountNumber: String?,
        val active: Boolean,
    )

    data class BankPaymentLinks(val upiAccountId: String?, val cardAccountId: String?)

    data class ChequeInstrument(
        val id: String,
        val direction: String,
        val sourceType: String,
        val sourceRef: String,
        val amountPaise: Long,
        val instrumentLast4: String,
        val bankName: String,
        val instrumentDate: String,
        val status: String,
        val clearedOn: String?,
        val bankAccountId: String?,
    )

    /** Admin-only, active-company cheque list; the API never returns full instrument numbers. */
    fun fetchCheques(status: String? = null, direction: String? = null): List<ChequeInstrument>? {
        if (!signedIn || !isAdmin) return null
        val token = sessionToken ?: return null
        val query = listOfNotNull(
            status?.let { "status=$it" },
            direction?.let { "direction=$it" },
        ).joinToString("&").takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
        val request = Request.Builder().url("$BASE/cheques$query")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val rows = JSONArray(response.body?.string().orEmpty())
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    ChequeInstrument(
                        id = row.optString("id"),
                        direction = row.optString("direction"),
                        sourceType = row.optString("source_type"),
                        sourceRef = row.optString("source_ref"),
                        amountPaise = row.optLong("amount_paise"),
                        instrumentLast4 = row.optString("instrument_last4"),
                        bankName = row.optString("bank_name"),
                        instrumentDate = row.optString("instrument_date"),
                        status = row.optString("status"),
                        clearedOn = row.optString("cleared_on").takeUnless { it == "null" || it.isBlank() },
                        bankAccountId = row.optString("bank_account_id").takeUnless { it == "null" || it.isBlank() },
                    )
                }
            }
        }.getOrNull()
    }

    fun clearCheque(id: String, bankAccountId: String, clearedOn: String): WriteResult {
        if (!signedIn || !isAdmin) return WriteResult.Rejected(403, "Administrator access required")
        if (id.isBlank() || bankAccountId.isBlank() || clearedOn.isBlank()) {
            return WriteResult.Rejected(400, "Cheque, bank account, and clearance date are required")
        }
        val body = JSONObject()
            .put("bank_account_id", bankAccountId)
            .put("cleared_on", clearedOn)
            .toString()
        return sessionPost("/cheques/" + android.net.Uri.encode(id) + "/clear", body)
    }

    data class BankAccountTransaction(
        val id: String,
        val kind: String,
        val amountPaise: Long,
        val date: String,
        val narration: String,
        val paymentMode: String?,
        val source: String,
    )

    /** Company-scoped bank account list; account numbers are masked by the UI. */
    fun fetchBankAccounts(): List<BankAccount>? {
        if (!signedIn || !isAdmin) return null
        val token = sessionToken ?: return null
        val request = Request.Builder().url("$BASE/bank-accounts")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val rows = JSONArray(response.body?.string().orEmpty())
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    BankAccount(
                        id = row.optString("id"),
                        accountName = row.optString("account_name"),
                        bankName = row.optString("bank_name").takeUnless { it == "null" || it.isBlank() },
                        accountNumber = row.optString("account_number").takeUnless { it == "null" || it.isBlank() },
                        active = row.optInt("is_active", 1) == 1,
                    )
                }
            }
        }.getOrNull()
    }

    fun createBankAccount(name: String, bankName: String, accountNumber: String, ifsc: String): WriteResult {
        val body = JSONObject()
            .put("account_name", name.trim())
            .put("bank_name", bankName.trim())
            .put("account_number", accountNumber.trim())
            .put("ifsc", ifsc.trim().uppercase())
            .toString()
        return sessionPost("/bank-accounts", body)
    }

    fun fetchBankPaymentLinks(): BankPaymentLinks? {
        if (!signedIn || !isAdmin) return null
        val token = sessionToken ?: return null
        val request = Request.Builder().url("$BASE/settings")
            .header("Authorization", "Bearer $token").build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val settings = JSONObject(response.body?.string().orEmpty())
                BankPaymentLinks(
                    settings.optString("upi_bank_account_id").takeUnless { it.isBlank() || it == "null" },
                    settings.optString("card_bank_account_id").takeUnless { it.isBlank() || it == "null" },
                )
            }
        }.getOrNull()
    }

    fun updateBankPaymentLinks(upiAccountId: String?, cardAccountId: String?): WriteResult = sessionPut(
        "/settings",
        JSONObject()
            .put("upi_bank_account_id", upiAccountId.orEmpty())
            .put("card_bank_account_id", cardAccountId.orEmpty())
            .toString(),
    )

    fun fetchBankAccountTransactions(accountId: String): List<BankAccountTransaction>? {
        if (!signedIn || !isAdmin || accountId.isBlank()) return null
        val token = sessionToken ?: return null
        val request = Request.Builder().url("$BASE/bank-accounts/${java.net.URLEncoder.encode(accountId, "UTF-8")}/transactions")
            .header("Authorization", "Bearer $token").build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val rows = JSONArray(response.body?.string().orEmpty())
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    BankAccountTransaction(
                        id = row.optString("id"),
                        kind = row.optString("kind"),
                        amountPaise = row.optLong("amount_paise", -1),
                        date = row.optString("txn_date"),
                        narration = row.optString("narration"),
                        paymentMode = row.optString("payment_mode").takeUnless { it.isBlank() || it == "null" },
                        source = row.optString("source", "bank_transaction"),
                    )
                }.takeIf { list -> list.all { it.amountPaise > 0 && it.id.isNotBlank() } }
            }
        }.getOrNull()
    }

    /** Post a cash-to-bank deposit or bank-to-cash withdrawal through the existing contra voucher route. */
    fun recordBankCashTransfer(
        bankAccountId: String,
        kind: String,
        amountPaise: Long,
        date: String,
        narration: String,
        clientRef: String,
    ): WriteResult {
        if (!signedIn || !isAdmin) return WriteResult.Rejected(403, "Administrator access required")
        if (bankAccountId.isBlank() || kind !in setOf("deposit", "withdrawal") ||
            amountPaise <= 0L || amountPaise > 9_007_199_254_740_991L ||
            !runCatching { java.time.LocalDate.parse(date) }.isSuccess || clientRef.isBlank() || clientRef.length > 128
        ) return WriteResult.Rejected(400, "Choose an account and enter a valid date and positive amount")
        val body = JSONObject()
            .put("kind", kind)
            .put("counterparty", "cash")
            .put("amount_paise", amountPaise)
            .put("txn_date", date)
            .put("narration", narration.trim())
            .put("client_ref", clientRef)
            .toString()
        return sessionPost(
            "/bank-accounts/${android.net.Uri.encode(bankAccountId)}/transactions",
            body,
        )
    }

    /** Post a confirmed bank reconciliation item against its selected ledger. */
    fun recordBankReconciliationAdjustment(
        bankAccountId: String,
        kind: String,
        amountPaise: Long,
        date: String,
        contraAccountCode: String,
        reason: String,
        clientRef: String,
    ): WriteResult {
        if (!signedIn || !isAdmin) return WriteResult.Rejected(403, "Administrator access required")
        if (bankAccountId.isBlank() || kind !in setOf("bank_charge", "interest_received", "unidentified_receipt", "unidentified_debit") ||
            amountPaise <= 0L || amountPaise > 9_007_199_254_740_991L ||
            !runCatching { java.time.LocalDate.parse(date) }.isSuccess ||
            !contraAccountCode.matches(Regex("\\d{4}")) || reason.trim().isBlank() ||
            reason.length > 500 || clientRef.isBlank() || clientRef.length > 128
        ) return WriteResult.Rejected(400, "Adjustment details are invalid")
        val body = JSONObject()
            .put("kind", kind)
            .put("amount_paise", amountPaise)
            .put("txn_date", date)
            .put("contra_account_code", contraAccountCode)
            .put("reason", reason.trim())
            .put("client_ref", clientRef)
            .toString()
        return sessionPost(
            "/bank-accounts/${android.net.Uri.encode(bankAccountId)}/reconciliation-adjustments",
            body,
        )
    }

    fun recordCashCountAdjustment(
        kind: String, amountPaise: Long, date: String, reason: String, clientRef: String,
    ): WriteResult {
        if (!signedIn || !isAdmin) return WriteResult.Rejected(403, "Administrator access required")
        if (kind !in setOf("shortage", "excess") || amountPaise <= 0L ||
            amountPaise > 9_007_199_254_740_991L || !runCatching { java.time.LocalDate.parse(date) }.isSuccess ||
            reason.trim().isBlank() || reason.length > 500 || clientRef.isBlank() || clientRef.length > 128
        ) return WriteResult.Rejected(400, "Count details are invalid")
        return sessionPost(
            "/cash-count-adjustments",
            JSONObject().put("kind", kind).put("amount_paise", amountPaise)
                .put("txn_date", date).put("reason", reason.trim()).put("client_ref", clientRef).toString(),
        )
    }

    fun createLoanAccount(
        lenderName: String, principalPaise: Long, annualRateBps: Int, tenureMonths: Int,
        date: String, mode: String, clientRef: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
    ): WriteResult {
        if (mode == "cheque" && cheque == null) return WriteResult.Rejected(400, "Cheque details are required")
        if (mode != "cheque" && cheque != null) return WriteResult.Rejected(400, "Cheque details require cheque mode")
        val body = JSONObject()
            .put("lender_name", lenderName.trim())
            .put("principal_paise", principalPaise)
            .put("annual_rate_bps", annualRateBps)
            .put("tenure_months", tenureMonths)
            .put("started_on", date)
            .put("mode", mode)
            .put("client_ref", clientRef)
        if (cheque != null) body.put("cheque", JSONObject()
            .put("instrument_number", cheque.instrumentNumber)
            .put("instrument_date", cheque.instrumentDate)
            .put("bank_name", cheque.bankName))
        return sessionPost("/loan-accounts", body.toString())
    }

    /** Post one loan repayment through the Worker, which alone calculates interest and principal. */
    fun recordLoanPayment(
        loanAccountId: Long,
        amountPaise: Long,
        txnDate: String,
        mode: String,
        clientRef: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
    ): WriteResult {
        if (!signedIn || !isAdmin) return WriteResult.Rejected(403, "Admin access is required")
        if (loanAccountId <= 0 || amountPaise <= 0 || clientRef.isBlank()) {
            return WriteResult.Rejected(400, "Loan, amount, and payment reference are required")
        }
        if (mode !in setOf("cash", "bank", "cheque")) {
            return WriteResult.Rejected(400, "Payment mode is invalid")
        }
        if (mode == "cheque" && cheque == null) return WriteResult.Rejected(400, "Cheque details are required")
        if (mode != "cheque" && cheque != null) return WriteResult.Rejected(400, "Cheque details require cheque mode")
        val body = JSONObject()
            .put("amount_paise", amountPaise)
            .put("txn_date", txnDate)
            .put("mode", mode)
            .put("client_ref", clientRef)
        if (cheque != null) body.put("cheque", JSONObject()
            .put("instrument_number", cheque.instrumentNumber)
            .put("instrument_date", cheque.instrumentDate)
            .put("bank_name", cheque.bankName))
        return sessionPost("/loan-accounts/$loanAccountId/payments", body.toString())
    }

    fun createFixedAsset(
        name: String, category: String, costPaise: Long, usefulLifeYears: Int,
        date: String, mode: String, clientRef: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
    ): WriteResult {
        if (mode == "cheque" && cheque == null) return WriteResult.Rejected(400, "Cheque details are required")
        if (mode != "cheque" && cheque != null) return WriteResult.Rejected(400, "Cheque details require cheque mode")
        val body = JSONObject()
            .put("asset_name", name.trim())
            .put("category", category.trim())
            .put("cost_paise", costPaise)
            .put("useful_life_years", usefulLifeYears)
            .put("purchased_on", date)
            .put("mode", mode)
            .put("client_ref", clientRef)
        if (cheque != null) body.put("cheque", JSONObject()
            .put("instrument_number", cheque.instrumentNumber)
            .put("instrument_date", cheque.instrumentDate)
            .put("bank_name", cheque.bankName))
        return sessionPost("/fixed-assets", body.toString())
    }

    /** Dispose one fixed asset through the server ledger and sale-tax controls. */
    fun disposeFixedAsset(
        assetId: String,
        draft: FixedAssetDisposalDraft,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
    ): WriteResult {
        if (draft.mode == "cheque" && cheque == null) return WriteResult.Rejected(400, "Cheque details are required")
        if (draft.mode != "cheque" && cheque != null) return WriteResult.Rejected(400, "Cheque details require cheque mode")
        val body = JSONObject()
            .put("mode", draft.mode)
            .put("proceeds_paise", draft.proceedsPaise)
            .put("disposal_date", draft.disposalDate)
            .put("client_ref", draft.clientRef)
            .put("sale_cgst_paise", draft.saleCgstPaise)
            .put("sale_sgst_paise", draft.saleSgstPaise)
            .put("sale_igst_paise", draft.saleIgstPaise)
            .put("itc_claimed", draft.itcClaimed)
            .put("itc_original_paise", draft.itcOriginalPaise)
            .put("itc_reduced_paise", draft.itcReducedPaise)
            .put("additional_cgst_paise", draft.additionalCgstPaise)
            .put("additional_sgst_paise", draft.additionalSgstPaise)
            .put("additional_igst_paise", draft.additionalIgstPaise)
            .put("narration", draft.narration)
        draft.partyId?.let { body.put("party_id", it) }
        draft.itcInvoiceDate?.let { body.put("itc_invoice_date", it) }
        if (cheque != null) body.put("cheque", JSONObject()
            .put("instrument_number", cheque.instrumentNumber)
            .put("instrument_date", cheque.instrumentDate)
            .put("bank_name", cheque.bankName))
        return sessionPost("/fixed-assets/${android.net.Uri.encode(assetId)}/dispose", body.toString())
    }

    /** List parties (admin.all). Returns null on failure/not-signed-in. */
    fun fetchParties(activeOnly: Boolean = false): List<Party>? {
        val t = sessionToken ?: return null
        val path = if (activeOnly) "/parties?active=1" else "/parties"
        val req = Request.Builder().url("$BASE$path")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val arr = JSONArray(res.body?.string().orEmpty())
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    val openingBalancePaise = o.optLong("opening_balance_paise", 0L)
                    val openingBalanceDir = o.optString("opening_balance_dir", "none")
                        .takeUnless { it == "null" || it.isBlank() } ?: "none"
                    val openingBalanceAsOn = o.optString("opening_balance_as_on")
                        .takeUnless { it == "null" || it.isBlank() }
                    require(PartyOpeningBalancePolicy.isValid(openingBalancePaise, openingBalanceDir, openingBalanceAsOn)) {
                        "party opening balance is invalid"
                    }
                    Party(
                        id = o.optInt("id"),
                        code = o.optString("code", ""),
                        name = o.optString("name", ""),
                        partyType = o.optString("party_type", ""),
                        gstin = if (o.isNull("gstin")) null else o.optString("gstin").ifEmpty { null },
                        phone = if (o.isNull("phone")) null else o.optString("phone").ifEmpty { null },
                        groupId = if (o.isNull("group_id")) null else o.optInt("group_id").takeIf { it > 0 },
                        lastTransactionDate = o.optString("last_transaction_date")
                            .takeUnless { it == "null" || it.isBlank() },
                        networkLinked = o.optInt("network_linked", 0) == 1,
                        openingBalancePaise = openingBalancePaise,
                        openingBalanceDir = openingBalanceDir,
                        openingBalanceAsOn = openingBalanceAsOn,
                        stateCode = o.optString("state_code").trim().takeUnless { it.isEmpty() || it == "null" },
                    )
                }
            }
        }.getOrNull()
    }

    fun fetchPartyGeofences(): List<PartyGeofenceEntry>? {
        if (!signedIn || !isSalesUser) return null
        val token = sessionToken ?: return null
        val request = Request.Builder().url("$BASE/party-geofences")
            .header("Authorization", "Bearer $token").build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val rows = JSONArray(response.body?.string().orEmpty())
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    PartyGeofenceEntry(
                        id = row.getInt("id"),
                        code = row.optString("code", ""),
                        name = row.optString("name", ""),
                        latitudeE7 = if (row.isNull("latitude_e7")) null else row.optLong("latitude_e7"),
                        longitudeE7 = if (row.isNull("longitude_e7")) null else row.optLong("longitude_e7"),
                        radiusM = if (row.isNull("radius_m")) null else row.optInt("radius_m"),
                        captureAccuracyM = if (row.isNull("capture_accuracy_m")) null else row.optInt("capture_accuracy_m"),
                        capturedAt = row.optString("captured_at").takeUnless { it == "null" || it.isBlank() },
                    )
                }
            }
        }.getOrNull()
    }

    fun savePartyGeofence(
        partyId: Int,
        latitude: Double,
        longitude: Double,
        radiusM: Int,
        accuracyM: Int,
    ): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isSalesUser || partyId <= 0) return WriteResult.Rejected(403, "Sales role is required")
        val body = JSONObject()
            .put("latitude", latitude)
            .put("longitude", longitude)
            .put("radius_m", radiusM)
            .put("accuracy_m", accuracyM)
        return sessionPut("/party-geofences/$partyId", body.toString())
    }

    fun deletePartyGeofence(partyId: Int): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isSalesUser || partyId <= 0) return WriteResult.Rejected(403, "Sales role is required")
        return sessionDelete("/party-geofences/$partyId")
    }

    fun fetchPartyGeofenceState(): PartyGeofenceState? {
        if (!signedIn || !isSalesUser) return null
        val token = sessionToken ?: return null
        val request = Request.Builder().url("$BASE/party-geofence-state")
            .header("Authorization", "Bearer $token").build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val row = JSONObject(response.body?.string().orEmpty())
                PartyGeofenceState(
                    policyVersion = row.optNullableString("policy_version"),
                    consentedAt = row.optNullableString("consented_at"),
                    revokedAt = row.optNullableString("revoked_at"),
                    shiftStartedAt = row.optNullableString("shift_started_at"),
                    shiftExpiresAt = row.optNullableString("shift_expires_at"),
                )
            }
        }.getOrNull()
    }

    fun updatePartyGeofenceState(
        action: String,
        granted: Boolean? = null,
        policyVersion: String? = null,
    ): WriteResult {
        if (!signedIn) return WriteResult.NotSignedIn
        if (!isSalesUser) return WriteResult.Rejected(403, "Sales role is required")
        val body = JSONObject().put("action", action)
        granted?.let { body.put("granted", it) }
        policyVersion?.let { body.put("policy_version", it) }
        return sessionPost("/party-geofence-state", body.toString())
    }

    /** Read company-scoped reminder preferences; no reminder messages are sent by this API. */
    fun fetchPartyReminderSettings(): PartyReminderSettings? {
        val token = sessionToken ?: return null
        val request = Request.Builder().url("$BASE/party-reminder-settings")
            .header("Authorization", "Bearer $token").build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = JSONObject(response.body?.string().orEmpty())
                PartyReminderSettings(
                    enabled = body.optBoolean("enabled", false),
                    firstAfterDays = if (body.isNull("first_after_days")) null else body.optInt("first_after_days"),
                    repeatEveryDays = if (body.isNull("repeat_every_days")) null else body.optInt("repeat_every_days"),
                )
            }
        }.getOrNull()
    }

    fun savePartyReminderSettings(settings: PartyReminderSettings): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = JSONObject()
            .put("enabled", settings.enabled)
            .put("first_after_days", settings.firstAfterDays ?: JSONObject.NULL)
            .put("repeat_every_days", settings.repeatEveryDays ?: JSONObject.NULL)
            .toString()
        return sessionPost("/party-reminder-settings", body)
    }

    /** List only this company's local party rows in the invite-only network. */
    fun fetchPartyNetwork(): List<PartyNetworkEntry>? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/party-network")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val rows = JSONArray(res.body?.string().orEmpty())
                List(rows.length()) { i ->
                    val row = rows.getJSONObject(i)
                    PartyNetworkEntry(
                        invitationId = row.getString("invitation_id"),
                        status = row.getString("status"),
                        expiresAt = row.getString("expires_at"),
                        partyId = row.getInt("party_id"),
                        direction = row.getString("direction"),
                        code = row.getString("code"),
                        name = row.getString("name"),
                        partyType = row.getString("party_type"),
                    )
                }
            }
        }.getOrNull()
    }

    fun createPartyNetworkInvitation(partyId: Int): PartyNetworkInvite? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/party-network/invitations")
            .header("Authorization", "Bearer $t")
            .header("Content-Type", "application/json")
            .post(JSONObject().put("party_id", partyId).toString().toRequestBody(JSON))
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val body = JSONObject(res.body?.string().orEmpty())
                PartyNetworkInvite(
                    invitationId = body.getString("invitation_id"),
                    code = body.getString("invite_code"),
                    expiresAt = body.getString("expires_at"),
                )
            }
        }.getOrNull()
    }

    fun acceptPartyNetworkInvitation(code: String, partyId: Int): WriteResult =
        sessionPost(
            "/party-network/accept",
            JSONObject().put("invite_code", code.trim()).put("party_id", partyId).toString(),
        )

    fun revokePartyNetworkInvitation(invitationId: String): WriteResult =
        sessionPost("/party-network/invitations/$invitationId/revoke", "{}")

    /** Read server-calculated current debtor/creditor balances for dashboard drill-down. */
    fun fetchPartyBalances(partyType: String): List<PartyBalance>? {
        if (partyType != "customer" && partyType != "supplier") return null
        val t = sessionToken ?: run {
            android.util.Log.w("PosApi", "GET /reports/party-balances skipped: no active session token")
            return null
        }
        return runCatching {
            val req = Request.Builder().url("$BASE/reports/party-balances?party_type=$partyType")
                .header("Authorization", "Bearer $t").build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    android.util.Log.w("PosApi", "GET /reports/party-balances returned HTTP ${res.code}")
                    return@use null
                }
                val rows = JSONObject(res.body?.string().orEmpty()).optJSONArray("parties") ?: JSONArray()
                List(rows.length()) { i ->
                    val row = rows.getJSONObject(i)
                    PartyBalance(
                        party = Party(
                            id = row.optInt("id"),
                            code = row.optString("code", ""),
                            name = row.optString("name", ""),
                            partyType = row.optString("party_type", partyType),
                            gstin = null,
                            phone = null,
                        ),
                        outstandingPaise = row.optLong("outstanding_paise"),
                    )
                }
            }
        }.onFailure { error ->
            android.util.Log.w("PosApi", "GET /reports/party-balances failed (${error.javaClass.simpleName})")
        }.getOrNull()
    }

    /** List party groups for the signed-in owner/admin. */
    fun fetchPartyGroups(): List<PartyGroup>? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/party-groups")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val arr = JSONArray(res.body?.string().orEmpty())
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    PartyGroup(
                        id = o.optInt("id"),
                        name = o.optString("name", ""),
                        label = if (o.isNull("label")) null else o.optString("label").ifEmpty { null },
                        description = if (o.isNull("description")) null else o.optString("description").ifEmpty { null },
                    )
                }
            }
        }.getOrNull()
    }

    /** Create a party (admin.all). */
    fun createParty(
        code: String,
        name: String,
        type: com.example.pos.party.PartyPolicy.PartyType,
        gstin: String = "",
        phone: String = "",
        email: String = "",
    ): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = com.example.pos.party.PartyPolicy.requestBody(code, name, type, gstin, phone, email)
        return sessionPost("/parties", body)
    }

    /** Update editable party master fields; opening balances are never sent. */
    fun updateParty(
        partyId: Int,
        code: String,
        name: String,
        type: com.example.pos.party.PartyPolicy.PartyType,
        gstin: String,
        phone: String,
        groupId: Int? = null,
    ): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = com.example.pos.party.PartyPolicy.patchRequestBody(code, name, type, gstin, phone, groupId)
        return sessionPatch("/parties/$partyId", body)
    }

    /** Create a party group without posting any financial entry. */
    fun createPartyGroup(name: String, label: String, description: String): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = com.example.pos.party.PartyGroupPolicy.requestBody(name, label, description)
        return sessionPost("/party-groups", body)
    }

    /** Add a godown/store without changing stock or posting a financial entry. */
    fun createStockLocation(name: String): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = JSONObject().put("name", name.trim()).toString()
        return sessionPost("/locations", body)
    }

    data class PartyLedgerEntry(
        val type: String,
        val date: String,
        val amountPaise: Long,
        val balancePaise: Long,
        val narration: String,
        val mode: String?,
        val paymentInNo: String?,
        val cashAmountPaise: Long?,
        val discountPaise: Long,
    )

    data class PartyLedger(
        val party: Party,
        val outstandingPaise: Long,
        val aging: Map<String, Long>,
        val entries: List<PartyLedgerEntry>,
        val asOf: String,
    )

    internal fun parsePartyLedgerResponse(root: JSONObject): PartyLedger {
        val party = root.getJSONObject("party")
        val entries = root.optJSONArray("entries") ?: JSONArray()
        val aging = root.optJSONObject("aging") ?: JSONObject()
        return PartyLedger(
            party = Party(
                id = party.optInt("id"),
                code = party.optString("code", ""),
                name = party.optString("name", ""),
                partyType = party.optString("party_type", ""),
                gstin = null,
                phone = null,
                groupId = null,
            ),
            outstandingPaise = root.optLong("outstanding_paise", 0L),
            aging = mapOf(
                "0_30" to aging.optLong("0_30", 0L),
                "31_60" to aging.optLong("31_60", 0L),
                "61_90" to aging.optLong("61_90", 0L),
                "90_plus" to aging.optLong("90_plus", 0L),
            ),
            entries = List(entries.length()) { index ->
                val entry = entries.getJSONObject(index)
                PartyLedgerEntry(
                    type = entry.optString("type", ""),
                    date = entry.optString("date", ""),
                    amountPaise = entry.optLong("amount_paise", 0L),
                    balancePaise = entry.optLong("balance_paise", 0L),
                    narration = entry.optString("narration", ""),
                    mode = if (entry.isNull("mode")) null else entry.optString("mode").ifEmpty { null },
                    paymentInNo = entry.optString("payment_in_no").takeIf { it.isNotBlank() },
                    cashAmountPaise = if (entry.has("cash_amount_paise")) entry.optLong("cash_amount_paise") else null,
                    discountPaise = entry.optLong("discount_paise", 0L),
                )
            },
            asOf = root.optString("as_of", ""),
        )
    }

    /** Read the server-computed party statement and aging buckets. */
    fun fetchPartyLedger(partyId: Int, asOf: String? = null): PartyLedger? {
        val t = sessionToken ?: return null
        val suffix = asOf?.takeIf { it.isNotBlank() }?.let { "?as_of=${java.net.URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
        val req = Request.Builder().url("$BASE/parties/$partyId/ledger$suffix")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                parsePartyLedgerResponse(JSONObject(res.body?.string().orEmpty()))
            }
        }.getOrNull()
    }

    data class PartyTransferDraft(
        val fromPartyId: Int,
        val toPartyId: Int,
        val amountPaise: Long,
        val txnDate: String,
        val narration: String,
        val clientRef: String,
    )

    fun recordPartyTransfer(draft: PartyTransferDraft): WriteResult {
        if (sessionToken == null) return WriteResult.NotSignedIn
        val body = JSONObject()
            .put("from_party_id", draft.fromPartyId)
            .put("to_party_id", draft.toPartyId)
            .put("amount_paise", draft.amountPaise)
            .put("txn_date", draft.txnDate)
            .put("narration", draft.narration)
            .put("client_ref", draft.clientRef)
            .toString()
        return sessionPost("/party-transfers", body)
    }

    fun recordPartyReceipt(
        partyId: Int,
        mode: com.example.pos.party.PartyTransactionPolicy.Mode,
        amountPaise: Long,
        date: String,
        clientRef: String,
        narration: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
        allocations: List<com.example.pos.party.PartyTransactionPolicy.InvoiceAllocation>? = null,
        discountPaise: Long = 0L,
    ): WriteResult = recordPartyTransaction(
        "/parties/$partyId/receipts", mode, amountPaise, date, clientRef, narration, cheque, allocations, discountPaise,
    )

    fun recordPartyPayment(
        partyId: Int,
        mode: com.example.pos.party.PartyTransactionPolicy.Mode,
        amountPaise: Long,
        date: String,
        clientRef: String,
        narration: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails? = null,
        allocations: List<com.example.pos.party.PartyTransactionPolicy.InvoiceAllocation>? = null,
        discountPaise: Long = 0L,
    ): WriteResult = recordPartyTransaction(
        "/parties/$partyId/payments", mode, amountPaise, date, clientRef, narration, cheque, allocations, discountPaise,
    )

    private fun recordPartyTransaction(
        path: String,
        mode: com.example.pos.party.PartyTransactionPolicy.Mode,
        amountPaise: Long,
        date: String,
        clientRef: String,
        narration: String,
        cheque: com.example.pos.party.PartyTransactionPolicy.ChequeDetails?,
        allocations: List<com.example.pos.party.PartyTransactionPolicy.InvoiceAllocation>?,
        discountPaise: Long,
    ): WriteResult = sessionPost(
        path,
        com.example.pos.party.PartyTransactionPolicy.requestBody(
            if (path.endsWith("/receipts")) com.example.pos.party.PartyTransactionPolicy.Kind.RECEIPT
            else com.example.pos.party.PartyTransactionPolicy.Kind.PAYMENT,
            mode, amountPaise, date, clientRef, narration, cheque,
            allocations, discountPaise,
        ),
    )

    /**
     * Fetch a report as raw JSON (reports.view, which owner/admin carry via
     * admin.all). Returns the response body string on success, or null. The
     * caller renders it; shapes differ per report so the screen formats what it
     * needs. `path` is e.g. "/reports/trial-balance".
     */
    fun fetchReport(path: String): String? {
        val t = sessionToken ?: run {
            android.util.Log.w("PosApi", "GET ${path.substringBefore('?')} skipped: no active session token")
            return null
        }
        return runCatching {
            val req = Request.Builder().url("$BASE$path")
                .header("Authorization", "Bearer $t").build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    android.util.Log.w("PosApi", "GET ${path.substringBefore('?')} returned HTTP ${res.code}")
                    return@use null
                }
                res.body?.string()
            }
        }.onFailure { error ->
            android.util.Log.w("PosApi", "GET ${path.substringBefore('?')} failed (${error.javaClass.simpleName})")
        }.getOrNull()
    }

    /** Send a bounded calculation-only daily batch through the admin session. */
    fun verifyOfflineSalesBatch(payloadJson: String): String? {
        if (!signedIn || !isAdmin || payloadJson.toByteArray(Charsets.UTF_8).size > 4 * 1024 * 1024) return null
        val t = sessionToken ?: return null
        val context = persistenceContext ?: return null
        val scope = currentCompanyId?.takeIf(String::isNotBlank) ?: return null
        val userId = currentSessionUserId ?: return null
        val keyStore = OfflineDeviceKeyStore(context)
        if (!keyStore.isApprovedPrimaryWriter(scope, userId)) return null
        val signedPayload = keyStore.signRequest(payloadJson) ?: return null
        if (signedPayload.toByteArray(Charsets.UTF_8).size > 4 * 1024 * 1024) return null
        val req = Request.Builder().url("$BASE/offline/verify-sales")
            .header("Authorization", "Bearer $t")
            .post(signedPayload.toRequestBody(JSON)).build()
        return runCatching {
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        }.getOrNull()
    }

    /** Download the admin-only company backup as raw JSON for the Android save picker. */
    fun fetchCompanyExport(): String? = fetchReport("/company/export")

    /** Restore an admin-selected same-company JSON backup through the append-only Worker path. */
    fun restoreCompanyBackup(backupJson: String): Int? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/company/restore")
            .header("Authorization", "Bearer $t")
            .post(backupJson.toRequestBody(JSON)).build()
        return runCatching {
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) null
                else response.body?.string()?.let { JSONObject(it).optInt("restored_rows", -1) }
                    ?.takeIf { it >= 0 }
            }
        }.getOrNull()
    }

    /** Download the same admin-only snapshot as an Excel workbook. */
    fun fetchCompanyExportXls(): ByteArray? {
        val t = sessionToken ?: return null
        val req = Request.Builder().url("$BASE/company/export?format=xls")
            .header("Authorization", "Bearer $t").build()
        return runCatching {
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.bytes()
            }
        }.getOrNull()
    }

    // --- Phase 3 service workspace reads ------------------------------------
    // These are inventory.read calls. They expose captured master/time data to
    // the service workspace and deliberately do not create or change ledger
    // records. Each list is fetched independently so one unavailable endpoint
    // does not hide the other service sections.

    private fun serviceGet(path: String): String? {
        if (!configured) return null
        val req = Request.Builder()
            .url("$BASE$path")
            .auth()
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.string()
            }
        }.getOrNull()
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).trim().ifEmpty { null }

    private fun <T> fetchServiceList(path: String, parse: (JSONObject) -> T): List<T>? {
        val body = serviceGet(path) ?: return null
        return runCatching {
            val array = JSONArray(body)
            List(array.length()) { index -> parse(array.getJSONObject(index)) }
        }.getOrNull()
    }

    fun fetchServiceItems(): List<ServiceItem>? = fetchServiceList("/services") { o ->
        ServiceItem(
            id = o.getString("id"),
            name = o.getString("name"),
            pricePaise = o.getInt("price_paise"),
            taxCode = o.optString("tax_code", ""),
            gstRateBps = o.optInt("gst_rate_bps", 0),
            unit = o.optString("unit", "NA"),
            billingBasis = o.optNullableString("billing_basis"),
            category = o.optNullableString("category"),
            isActive = o.optInt("is_active", 1) == 1,
        )
    }

    fun fetchServiceRateCards(): List<ServiceRateCard>? = fetchServiceList("/service-rate-cards") { o ->
        ServiceRateCard(
            id = o.getInt("id"),
            productId = o.getString("product_id"),
            clientTier = o.optNullableString("client_tier"),
            ratePaise = o.getInt("rate_paise"),
            rateUnit = o.getString("rate_unit"),
            effectiveFrom = o.getString("effective_from"),
            effectiveTo = o.optNullableString("effective_to"),
            isActive = o.optInt("is_active", 1) == 1,
        )
    }

    fun fetchServiceProjects(): List<ServiceProject>? = fetchServiceList("/projects") { o ->
        ServiceProject(
            id = o.getInt("id"),
            code = o.getString("code"),
            name = o.getString("name"),
            clientRef = o.optNullableString("client_ref"),
            engagementTypeCode = o.optNullableString("engagement_type_code"),
            budgetPaise = if (o.isNull("budget_paise")) null else o.getInt("budget_paise"),
            startDate = o.optNullableString("start_date"),
            endDate = o.optNullableString("end_date"),
            status = o.getString("status"),
            costCenter = o.optNullableString("cost_center"),
        )
    }

    fun fetchServiceTimesheets(): List<ServiceTimesheet>? = fetchServiceList("/timesheets") { o ->
        ServiceTimesheet(
            id = o.getInt("id"),
            projectId = o.getInt("project_id"),
            serviceItemId = o.optNullableString("service_item_id"),
            actorId = o.optNullableString("actor_id"),
            workDate = o.getString("work_date"),
            minutes = o.getInt("minutes"),
            billable = o.optInt("billable", 0) == 1,
            ratePaise = if (o.isNull("rate_paise")) null else o.getInt("rate_paise"),
            narration = o.optNullableString("narration"),
            billed = o.optInt("billed", 0) == 1,
        )
    }
}
