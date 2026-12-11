package com.example.pos

import com.example.pos.data.CompanyExportBlockReason
import com.example.pos.data.companyExportBlockReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompanyExportPolicyTest {
    @Test fun exportRequiresAnAdminSession() {
        assertEquals(CompanyExportBlockReason.SIGN_IN_REQUIRED, companyExportBlockReason(false, false, 0, 0))
        assertEquals(CompanyExportBlockReason.ADMIN_REQUIRED, companyExportBlockReason(true, false, 0, 0))
    }

    @Test fun exportWaitsUntilLocalSalesAreResolved() {
        assertEquals(CompanyExportBlockReason.FAILED_SALES, companyExportBlockReason(true, true, 0, 1))
        assertEquals(CompanyExportBlockReason.PENDING_SALES, companyExportBlockReason(true, true, 2, 0))
        assertNull(companyExportBlockReason(true, true, 0, 0))
    }

    @Test fun exportIsBlockedWhenLocalQueueStatusCannotBeRead() {
        assertEquals(CompanyExportBlockReason.QUEUE_STATUS_UNAVAILABLE, companyExportBlockReason(true, true, null, 0))
        assertEquals(CompanyExportBlockReason.QUEUE_STATUS_UNAVAILABLE, companyExportBlockReason(true, true, 0, null))
    }
}
