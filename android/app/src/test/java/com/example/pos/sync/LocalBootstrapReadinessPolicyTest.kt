package com.example.pos.sync

import com.example.pos.ledger.LocalSaleVoucherPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalBootstrapReadinessPolicyTest {
    private val saleAccountCodes by lazy {
        listOf(
            LocalSaleVoucherPolicy.build(22_000, 10_000, 10_000, 1_000, 1_000, 0, 0, 5_000, "cash"),
            LocalSaleVoucherPolicy.build(22_001, 10_000, 10_000, 0, 0, 2_000, 1, 5_000, "bank"),
            LocalSaleVoucherPolicy.build(22_000, 10_000, 10_000, 1_000, 1_000, 0, 0, 5_000, "cheque"),
            LocalSaleVoucherPolicy.build(22_000, 10_000, 10_000, 1_000, 1_000, 0, 0, 5_000, "credit"),
            LocalSaleVoucherPolicy.build(
                21_999, 10_000, 10_000, 1_000, 1_000, 0, -1, 5_000, "split",
                listOf("cash" to 10_000, "credit" to 11_999),
            ),
        ).flatten().map { it.accountCode }.toSet()
    }
    private val saleAccountTypes by lazy { saleAccountCodes.associateWith(::expectedType) }

    @Test
    fun completeCompanySnapshotIsReadyEvenWhenCatalogStockAndPartiesAreEmpty() {
        assertTrue(
            LocalBootstrapReadinessPolicy.isReady(
                shopSettingsValid = true,
                catalogSnapshotAvailable = true,
                gstRateSnapshotAvailable = true,
                chartAccountTypes = saleAccountTypes,
                fifoSnapshotAvailable = true,
                partySnapshotAvailable = true,
                invoiceCounterAvailable = true,
                openingVouchersAvailable = true,
            ),
        )
    }

    @Test
    fun missingRequiredSnapshotOrChartKeepsBootstrapIncomplete() {
        assertFalse(LocalBootstrapReadinessPolicy.isReady(true, false, false, saleAccountTypes, true, true, true, true))
        assertFalse(LocalBootstrapReadinessPolicy.isReady(true, true, false, emptyMap(), true, true, true, true))
        assertFalse(LocalBootstrapReadinessPolicy.isReady(true, true, false, saleAccountTypes, false, true, true, true))
        assertFalse(LocalBootstrapReadinessPolicy.isReady(true, true, false, saleAccountTypes, true, true, false, true))
        assertFalse(LocalBootstrapReadinessPolicy.isReady(true, true, false, saleAccountTypes, true, true, true, false))
    }

    @Test
    fun missingEffectiveDatedProductRatesKeepBootstrapIncomplete() {
        assertFalse(
            LocalBootstrapReadinessPolicy.isReady(
                shopSettingsValid = true, catalogSnapshotAvailable = true, gstRateSnapshotAvailable = false,
                chartAccountTypes = saleAccountTypes, fifoSnapshotAvailable = true, partySnapshotAvailable = true,
                invoiceCounterAvailable = true, openingVouchersAvailable = true,
            ),
        )
    }

    @Test
    fun incompleteSeededSalesChartDoesNotCountAsBootstrapped() {
        assertFalse(LocalBootstrapReadinessPolicy.hasRequiredSaleAccounts(setOf("1000", "4000")))
        assertTrue(LocalBootstrapReadinessPolicy.hasRequiredSaleAccounts(saleAccountCodes))
        assertFalse(LocalBootstrapReadinessPolicy.isReady(true, true, false, saleAccountTypes - "2120", true, true, true, true))
    }

    @Test
    fun wrongAccountTypesDoNotSatisfyBootstrapReadiness() {
        assertFalse(
            LocalBootstrapReadinessPolicy.hasRequiredSaleAccountTypes(
                saleAccountTypes + ("1000" to "income"),
            ),
        )
    }

    private fun expectedType(code: String): String = when (code) {
        "1000", "1010", "1020", "1100", "1200" -> "asset"
        "2100", "2110", "2120" -> "liability"
        "4000", "4100" -> "income"
        "5000", "5900" -> "expense"
        else -> error("Unexpected sale voucher account $code")
    }
}
