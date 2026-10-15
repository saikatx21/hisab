package com.example.pos.net

import com.example.pos.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Read-only Phase 3 service client. It uses the existing inventory.read till
 * credential and is intentionally separate from the beta session-auth client.
 * None of these calls creates or changes a ledger record.
 */
object ServiceApi {
    private val base = BuildConfig.API_BASE.trimEnd('/')
    private val token = BuildConfig.API_TOKEN

    val configured: Boolean get() = base.isNotBlank() && token.isNotBlank()

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun read(path: String): String? {
        if (!configured) return null
        val request = Request.Builder()
            .url("$base$path")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull()
    }

    private fun JSONObject.optionalString(key: String): String? =
        if (isNull(key)) null else optString(key).trim().ifEmpty { null }

    private fun <T> readList(path: String, parse: (JSONObject) -> T): List<T>? {
        val body = read(path) ?: return null
        return runCatching {
            val array = JSONArray(body)
            List(array.length()) { index -> parse(array.getJSONObject(index)) }
        }.getOrNull()
    }

    fun fetchServiceItems(): List<ServiceItem>? = readList("/services") { item ->
        ServiceItem(
            id = item.getString("id"),
            name = item.getString("name"),
            pricePaise = item.getInt("price_paise"),
            taxCode = item.optString("tax_code", ""),
            gstRateBps = item.optInt("gst_rate_bps", 0),
            unit = item.optString("unit", "NA"),
            billingBasis = item.optionalString("billing_basis"),
            category = item.optionalString("category"),
            isActive = item.optInt("is_active", 1) == 1,
        )
    }

    fun fetchServiceRateCards(): List<ServiceRateCard>? = readList("/service-rate-cards") { card ->
        ServiceRateCard(
            id = card.getInt("id"),
            productId = card.getString("product_id"),
            clientTier = card.optionalString("client_tier"),
            ratePaise = card.getInt("rate_paise"),
            rateUnit = card.getString("rate_unit"),
            effectiveFrom = card.getString("effective_from"),
            effectiveTo = card.optionalString("effective_to"),
            isActive = card.optInt("is_active", 1) == 1,
        )
    }

    fun fetchServiceProjects(): List<ServiceProject>? = readList("/projects") { project ->
        ServiceProject(
            id = project.getInt("id"),
            code = project.getString("code"),
            name = project.getString("name"),
            clientRef = project.optionalString("client_ref"),
            engagementTypeCode = project.optionalString("engagement_type_code"),
            budgetPaise = if (project.isNull("budget_paise")) null else project.getInt("budget_paise"),
            startDate = project.optionalString("start_date"),
            endDate = project.optionalString("end_date"),
            status = project.getString("status"),
            costCenter = project.optionalString("cost_center"),
        )
    }

    fun fetchServiceTimesheets(): List<ServiceTimesheet>? = readList("/timesheets") { timesheet ->
        ServiceTimesheet(
            id = timesheet.getInt("id"),
            projectId = timesheet.getInt("project_id"),
            serviceItemId = timesheet.optionalString("service_item_id"),
            actorId = timesheet.optionalString("actor_id"),
            workDate = timesheet.getString("work_date"),
            minutes = timesheet.getInt("minutes"),
            billable = timesheet.optInt("billable", 0) == 1,
            ratePaise = if (timesheet.isNull("rate_paise")) null else timesheet.getInt("rate_paise"),
            narration = timesheet.optionalString("narration"),
            billed = timesheet.optInt("billed", 0) == 1,
        )
    }
}
