package com.example.pos.net

import android.content.Context
import com.example.pos.BuildConfig
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.auth.SessionStore
import com.example.pos.customer.Customer
import com.example.pos.customer.CustomerLookupAccess
import com.example.pos.customer.CustomerLookupFailure
import com.example.pos.customer.CustomerLookupRequest
import com.example.pos.customer.CustomerLookupResult
import com.example.pos.customer.customerLookupFailureForHttpStatus
import com.example.pos.data.ProductEntity
import com.example.pos.data.SaleEntity
import com.example.pos.update.ClientUpdate
import com.example.pos.sync.SyncOutcome
import com.example.pos.sync.syncOutcomeForHttpStatus
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Client for the POS Worker API (Cloudflare Workers + D1).
 *
 * No SDK or extra JSON library: org.json ships with Android.
 *
 * The compiled bearer token remains the restricted till credential. A named
 * user can sign in and then the same request wrapper uses that user's revocable
 * server session, so the Worker—not the client—decides which features are open.
 */
object PosApi {

    const val LEGACY_CACHE_COMPANY = "legacy"

    private val BASE = BuildConfig.API_BASE.trimEnd('/')
    private val TOKEN = BuildConfig.API_TOKEN

    val configured: Boolean get() = BASE.isNotBlank() && (TOKEN.isNotBlank() || signedIn)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val JSON = "application/json".toMediaType()

    @Volatile private var sessionToken: String? = null
    @Volatile private var session: SessionAuthPolicy.Session? = null
    @Volatile private var appContext: Context? = null
    private val customerAccess = CustomerLookupAccess { session }

    fun initialize(context: Context) {
        if (appContext != null) return
        synchronized(this) {
            if (appContext == null) {
                appContext = context.applicationContext
                SessionStore.load(appContext!!)?.let {
                    sessionToken = it.token
                    session = it
                }
            }
        }
    }

    val signedIn: Boolean get() = sessionToken != null
    val currentUsername: String? get() = session?.username
    val currentRole: String? get() = session?.role
    val selectedCompanyId: String? get() = session?.selectedCompanyId
    val selectedEntityId: Int? get() = session?.selectedEntityId
    val currentCompanyId: String? get() = selectedCompanyId
    val currentEntityId: Int? get() = selectedEntityId
    val cacheCompanyId: String get() = selectedCompanyId ?: LEGACY_CACHE_COMPANY
    val entities: List<SessionAuthPolicy.EntityMembership>
        get() = session?.entities.orEmpty()
    val selectedEntityName: String? get() = session?.selectedEntity?.legalName

    data class SyncContext(val companyId: String, val bearer: String)

    /** Snapshot both values so an entity switch cannot send old rows with a new bearer. */
    fun syncContext(): SyncContext? {
        if (signedIn && selectedCompanyId == null) return null
        return currentBearer()?.let { SyncContext(cacheCompanyId, it) }
    }

    private fun activeToken(): String = sessionToken ?: TOKEN
    /** Authorization value for sibling API wrappers in this app. */
    fun currentBearer(): String? = sessionToken ?: TOKEN.ifBlank { null }
    private fun Request.Builder.auth() = header("Authorization", "Bearer ${activeToken()}")

    /** Login sends the password only to the HTTPS login endpoint. */
    fun login(username: String, password: String): SessionAuthPolicy.Session? = customerAccess.withSessionChange {
        if (BASE.isBlank() || SessionAuthPolicy.validate(username, password) != null) return@withSessionChange null
        val request = Request.Builder()
            .url("$BASE/auth/login")
            .header("Content-Type", "application/json")
            .post(SessionAuthPolicy.credentialsBody(username, password).toRequestBody(JSON))
            .build()
        runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                SessionAuthPolicy.parseLogin(response.body?.string().orEmpty())
            }
        }.getOrNull()?.also {
            sessionToken = it.token
            session = it
            appContext?.let { context -> SessionStore.save(context, it) }
        }
    }

    /** Select an entity for the active named session and retain its server context. */
    fun selectEntity(entityId: Int): SessionAuthPolicy.Session? = customerAccess.withSessionChange {
        if (BASE.isBlank() || entityId <= 0) return@withSessionChange null
        val original = session ?: return@withSessionChange null
        // A lost response may mean the server DID switch entities. Persist an
        // unselected context first, so failure/restart cannot reuse the old one.
        val pending = original.copy(selectedEntity = null)
        session = pending
        appContext?.let {
            // save() may fail (for example an unavailable Keystore). Do not
            // leave a previously selected entity resumable in that case.
            SessionStore.clear(it)
            SessionStore.save(it, pending)
        }
        val request = Request.Builder()
            .url("$BASE/entities/$entityId/select")
            .header("Authorization", "Bearer ${original.token}")
            .post("".toRequestBody(JSON))
            .build()
        val selected = runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                SessionAuthPolicy.parseSelectionContext(response.body?.string().orEmpty())
            }
        }.getOrNull() ?: return@withSessionChange null
        if (session !== pending || selected.id != entityId || selected.companyId.isBlank()) return@withSessionChange null
        pending.withSelectedEntity(selected).also {
            session = it
            appContext?.let { context -> SessionStore.save(context, it) }
        }
    }

    /** Clear local access even if the server cannot be reached to revoke it. */
    fun logout(): Boolean = customerAccess.withSessionChange {
        val token = sessionToken
        sessionToken = null
        session = null
        appContext?.let { SessionStore.clear(it) }
        if (token == null) return@withSessionChange true
        val request = Request.Builder()
            .url("$BASE/auth/logout")
            .header("Authorization", "Bearer $token")
            .post("".toRequestBody(JSON))
            .build()
        runCatching { http.newCall(request).execute().use { it.isSuccessful } }
            .getOrDefault(false)
    }

    fun customerLookupRequest(): CustomerLookupRequest = customerAccess.capture()

    fun isCustomerLookupCurrent(request: CustomerLookupRequest): Boolean = customerAccess.isCurrent(request)

    /** Online only. Never falls back to /parties, a default company, or the till token. */
    fun fetchCustomers(request: CustomerLookupRequest): CustomerLookupResult = customerAccess.load(request) { bearer ->
        if (BASE.isBlank()) return@load CustomerLookupResult.Failed(CustomerLookupFailure.UNAVAILABLE)
        val httpRequest = Request.Builder()
            .url("$BASE/customers")
            .header("Authorization", "Bearer $bearer")
            .header("Cache-Control", "no-store")
            .build()
        http.newCall(httpRequest).execute().use { response ->
            val failure = customerLookupFailureForHttpStatus(response.code)
            if (failure != null) return@use CustomerLookupResult.Failed(failure)
            try {
                val rows = JSONArray(response.body?.string().orEmpty())
                CustomerLookupResult.Loaded(List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    Customer.fromFields(row.get("id"), row.get("code"), row.get("name"))
                })
            } catch (_: JSONException) {
                CustomerLookupResult.Failed(CustomerLookupFailure.INVALID_RESPONSE)
            } catch (_: IllegalArgumentException) {
                CustomerLookupResult.Failed(CustomerLookupFailure.INVALID_RESPONSE)
            }
        }
    }

    /**
     * Pull the catalog for local caching. Throws on network/HTTP failure.
     *
     * Reads /items rather than /products: the legacy route reports a large
     * sentinel stock for services so that older builds can still sell them, and
     * carries no GST rate, HSN, entry code or image. This client needs all of
     * those, and gets an honest null stock for a service.
     */
    fun fetchProducts(): List<ProductEntity> {
        val req = Request.Builder().url("$BASE/items").auth().build()

        http.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            require(res.isSuccessful) { "items ${res.code}: $body" }

            val arr = JSONArray(body)
            return List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ProductEntity(
                    companyId = cacheCompanyId,
                    id = o.getString("id"),
                    name = o.getString("name"),
                    pricePaise = o.getInt("price_paise"),
                    // null, not 0: a service has no stock rather than none left.
                    stock = if (o.isNull("stock")) null else o.getInt("stock"),
                    kind = o.optString("kind", "good"),
                    taxCode = o.optString("tax_code", ""),
                    gstRateBps = o.optInt("gst_rate_bps", 0),
                    unit = o.optString("unit", "PCS"),
                    priceMode = o.optStringOrNull("price_mode"),
                    code = o.optStringOrNull("code"),
                    barcode = o.optStringOrNull("barcode"),
                    imageKey = o.optStringOrNull("image_key"),
                )
            }
        }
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
    fun imageUrl(imageKey: String): String = "$BASE/images/$imageKey?t=${activeToken()}"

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
        val req = Request.Builder().url("$BASE/shop").auth().build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val o = JSONObject(res.body?.string().orEmpty())
            Shop(
                priceMode = o.optString("price_mode", "inclusive"),
                roundOff = o.optBoolean("round_off_enabled", true),
                registration = o.optString("gst_registration", "regular"),
                billFormat = o.optString("bill_format", "58mm"),
            )
        }
    }

    /**
     * Reads private-distribution update metadata. This never downloads or
     * installs an APK; the caller only opens the validated HTTPS URL in a
     * browser after showing the operator a confirmation dialog.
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
    )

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
    fun fetchBill(clientRef: String, format: String): Bill? {
        val req = Request.Builder()
            .url("$BASE/sales/$clientRef?format=$format").auth().build()

        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val html = res.body?.string() ?: return@use null
            val title = Regex("<title>([^<]*)</title>").find(html)?.groupValues?.get(1)
            Bill(html, title?.trim()?.substringAfterLast(' ')?.ifBlank { null })
        }
    }

    /**
     * Push one queued sale.
     *
     * @return true if the sale is stored server-side. That includes the
     *   duplicate case: the API returns 200 with `duplicate: true` when this
     *   client_ref already exists, which means an earlier attempt succeeded
     *   and only its response was lost. Either way the local row is done.
     *   Returns false for anything worth retrying (network down, 408/425/429, 5xx).
     * @throws AuthenticationRequired for an expired or revoked named session.
     * @throws PermanentRejection for other 4xx responses, which retrying will
     *   not fix without operator action.
     */
    fun pushSale(sale: SaleEntity): Boolean {
        val context = syncContext() ?: return false
        return pushSale(sale, context.bearer)
    }

    fun pushSale(sale: SaleEntity, bearer: String): Boolean {
        val payload = JSONObject()
            .put("client_ref", sale.clientRef)
            .put("source", "android")
            .put("total", sale.totalPaise)
            .put("items", JSONArray(sale.itemsJson))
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
            .header("Authorization", "Bearer $bearer")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON))
            .build()

        return http.newCall(req).execute().use { res ->
            when (syncOutcomeForHttpStatus(res.code)) {
                SyncOutcome.STORED -> true                // 201 new, or 200 duplicate
                SyncOutcome.AUTH_REQUIRED -> throw AuthenticationRequired(
                    res.code,
                    "sale ${res.code}: session requires sign-in",
                )
                SyncOutcome.PERMANENT_REJECTION -> throw PermanentRejection(
                    res.code,
                    "sale ${res.code}: ${res.body?.string()?.take(240)}",
                )
                SyncOutcome.RETRY -> false               // temporary response
            }
        }
    }

    class PermanentRejection(val status: Int, message: String) : Exception(message)
    class AuthenticationRequired(val status: Int, message: String) : Exception(message)
}
