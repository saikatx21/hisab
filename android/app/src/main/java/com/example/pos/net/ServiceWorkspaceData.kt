package com.example.pos.net

/**
 * Read-only Phase 3 service workspace records returned by the Worker. These
 * are operational snapshots for display; loading them never posts a voucher.
 */
data class ServiceItem(
    val id: String,
    val name: String,
    val pricePaise: Int,
    val taxCode: String,
    val gstRateBps: Int,
    val unit: String,
    val billingBasis: String?,
    val category: String?,
    val isActive: Boolean,
)

data class ServiceRateCard(
    val id: Int,
    val productId: String,
    val clientTier: String?,
    val ratePaise: Int,
    val rateUnit: String,
    val effectiveFrom: String,
    val effectiveTo: String?,
    val isActive: Boolean,
)

data class ServiceProject(
    val id: Int,
    val code: String,
    val name: String,
    val clientRef: String?,
    val engagementTypeCode: String?,
    val budgetPaise: Int?,
    val startDate: String?,
    val endDate: String?,
    val status: String,
    val costCenter: String?,
)

data class ServiceTimesheet(
    val id: Int,
    val projectId: Int,
    val serviceItemId: String?,
    val actorId: String?,
    val workDate: String,
    val minutes: Int,
    val billable: Boolean,
    val ratePaise: Int?,
    val narration: String?,
    val billed: Boolean,
)
