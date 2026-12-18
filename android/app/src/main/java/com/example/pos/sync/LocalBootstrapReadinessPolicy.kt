package com.example.pos.sync

/** Required local masters for the first company login; empty catalogs/lots/parties are valid. */
object LocalBootstrapReadinessPolicy {
    /** Accounts the offline sale voucher builder can reference for supported payment/GST cases. */
    private val requiredSaleAccountTypes = mapOf(
        "1000" to "asset", "1010" to "asset", "1020" to "asset", "1100" to "asset", "1200" to "asset",
        "2100" to "liability", "2110" to "liability", "2120" to "liability",
        "4000" to "income", "4100" to "income", "5000" to "expense", "5900" to "expense",
    )

    fun hasRequiredSaleAccounts(accountCodes: Set<String>): Boolean =
        accountCodes.containsAll(requiredSaleAccountTypes.keys)

    fun hasRequiredSaleAccountTypes(accountTypes: Map<String, String>): Boolean =
        requiredSaleAccountTypes.all { (code, type) -> accountTypes[code] == type }

    fun isReady(
        shopSettingsValid: Boolean,
        catalogSnapshotAvailable: Boolean,
        gstRateSnapshotAvailable: Boolean,
        chartAccountTypes: Map<String, String>,
        fifoSnapshotAvailable: Boolean,
        partySnapshotAvailable: Boolean,
        invoiceCounterAvailable: Boolean,
        openingVouchersAvailable: Boolean,
    ): Boolean = shopSettingsValid && catalogSnapshotAvailable && gstRateSnapshotAvailable && hasRequiredSaleAccountTypes(chartAccountTypes) &&
        fifoSnapshotAvailable && partySnapshotAvailable && invoiceCounterAvailable && openingVouchersAvailable
}
