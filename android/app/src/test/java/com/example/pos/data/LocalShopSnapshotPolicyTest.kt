package com.example.pos.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalShopSnapshotPolicyTest {
    @Test
    fun acceptsOnlyAValidSnapshotForTheRequestedCompany() {
        val snapshot = LocalShopSnapshotEntity(
            scope = "company-1",
            companyId = "company-1",
            settingsJson = "{\"company_id\":\"company-1\"}",
            capturedAtMillis = 1L,
        )

        assertEquals(snapshot, LocalShopSnapshotPolicy.validate("company-1", snapshot))
    }

    @Test
    fun rejectsCrossCompanyAndUnscopedSnapshots() {
        val snapshot = LocalShopSnapshotEntity(
            scope = "company-2",
            companyId = "company-2",
            settingsJson = "{\"company_id\":\"company-2\"}",
            capturedAtMillis = 1L,
        )

        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.validate("company-1", snapshot)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.validate(" ", snapshot)
        }
    }

    @Test
    fun rejectsMalformedMetadataAndOversizedPayloads() {
        val base = LocalShopSnapshotEntity(
            scope = "company-1",
            companyId = "company-1",
            settingsJson = "{}",
            capturedAtMillis = 1L,
        )

        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.validate("company-1", base.copy(settingsJson = " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.validate("company-1", base.copy(capturedAtMillis = 0L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.validate("company-1", base.copy(settingsJson = "x".repeat(65_537)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.validate("company-1", base.copy(companyId = "company-2"))
        }
    }

    @Test
    fun addsValidatedInvoiceSettingsWithoutChangingSnapshotScope() {
        val base = LocalShopSnapshotEntity(
            scope = "company-1",
            companyId = "company-1",
            settingsJson = "{\"company_id\":\"company-1\"}",
            capturedAtMillis = 1L,
        )

        val enriched = LocalShopSnapshotPolicy.withOfflineInvoiceConfiguration(
            scope = "company-1",
            snapshot = base,
            series = "AB",
            financialYearStart = "07-01",
        )

        assertEquals(
            "{\"company_id\":\"company-1\",\"offline_invoice_series\":\"AB\",\"financial_year_start\":\"07-01\"}",
            enriched.settingsJson,
        )
        assertEquals("company-1", enriched.scope)
    }

    @Test
    fun rejectsInvalidInvoiceConfiguration() {
        val base = LocalShopSnapshotEntity(
            scope = "company-1",
            companyId = "company-1",
            settingsJson = "{\"company_id\":\"company-1\"}",
            capturedAtMillis = 1L,
        )

        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.withOfflineInvoiceConfiguration("company-1", base, "TOO-LONG", "04-01")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.withOfflineInvoiceConfiguration("company-1", base, "A", "13-01")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalShopSnapshotPolicy.withOfflineInvoiceConfiguration("company-2", base, "A", "04-01")
        }
    }

    @Test
    fun storesAdminFetchedBillIdentityInTheCompanyScopedSnapshot() {
        val base = LocalShopSnapshotEntity("company-1", "company-1", "{\"company_id\":\"company-1\"}", 1L)
        val billSettings = OfflineBillSettings(
            legalName = "Navi \"Stores\"", address = "Kolkata\nMain Road", phone = "9000000000", gstin = "19abcde1234f1z5",
            registration = "regular", format = "a4", printTimeOnInvoices = true,
            printPartyName = true, printPlaceOfSupply = true, countLabel = "Pcs/Pack", footer = "Thank you\nVisit again",
            footerEnabled = true,
        )

        val enriched = LocalShopSnapshotPolicy.withOfflineInvoiceConfiguration(
            scope = "company-1",
            snapshot = base,
            series = "A",
            financialYearStart = "04-01",
            billSettings = billSettings,
        )

        assertTrue(enriched.settingsJson.contains("\"offline_bill_settings\":{\"legal_name\":\"Navi \\\"Stores\\\"\""))
        assertTrue(enriched.settingsJson.contains("\"address\":\"Kolkata\\nMain Road\""))
        assertTrue(enriched.settingsJson.contains("\"bill_footer\":\"Thank you\\nVisit again\""))
        assertTrue(enriched.settingsJson.contains("\"gstin\":\"19ABCDE1234F1Z5\""))
    }
}
