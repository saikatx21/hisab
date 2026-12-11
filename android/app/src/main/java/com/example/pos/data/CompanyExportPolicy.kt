package com.example.pos.data

enum class CompanyExportBlockReason {
    SIGN_IN_REQUIRED,
    ADMIN_REQUIRED,
    QUEUE_STATUS_UNAVAILABLE,
    PENDING_SALES,
    FAILED_SALES,
}

fun companyExportBlockReason(
    signedIn: Boolean,
    isAdmin: Boolean,
    pendingSales: Int?,
    failedSales: Int?,
): CompanyExportBlockReason? = when {
    !signedIn -> CompanyExportBlockReason.SIGN_IN_REQUIRED
    !isAdmin -> CompanyExportBlockReason.ADMIN_REQUIRED
    pendingSales == null || failedSales == null -> CompanyExportBlockReason.QUEUE_STATUS_UNAVAILABLE
    failedSales > 0 -> CompanyExportBlockReason.FAILED_SALES
    pendingSales > 0 -> CompanyExportBlockReason.PENDING_SALES
    else -> null
}
