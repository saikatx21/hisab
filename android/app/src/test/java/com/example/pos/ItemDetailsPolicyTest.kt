package com.example.pos

import com.example.pos.item.ItemDetailsPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemDetailsPolicyTest {
    @Test fun stockSummaryDistinguishesServicesUnknownAndCachedStock() {
        assertEquals("Non-stock item", ItemDetailsPolicy.stockSummary("service", null, "NA"))
        assertEquals("Quantity unknown", ItemDetailsPolicy.stockSummary("good", null, "PCS"))
        assertEquals("12 PCS cached", ItemDetailsPolicy.stockSummary("good", 12_000L, "PCS"))
        assertEquals("0.9 KG cached", ItemDetailsPolicy.stockSummary("good", 900L, "KG"))
    }

    @Test fun gstRateUsesFixedScaleFormatting() {
        assertEquals("18%", ItemDetailsPolicy.gstRateLabel(1800))
        assertEquals("2.5%", ItemDetailsPolicy.gstRateLabel(250))
    }

    @Test fun liveStockSummaryAndPaiseFormattingAreExact() {
        assertEquals("12.375 PCS", ItemDetailsPolicy.liveStockSummary("good", "12.375", "PCS"))
        assertEquals("Non-stock item", ItemDetailsPolicy.liveStockSummary("service", "0", "NA"))
        assertEquals("1,234.56", ItemDetailsPolicy.rupees(123456))
    }

    @Test fun locationSnapshotResultsAreDiscardedAfterCompanyOrSessionSwitch() {
        assertEquals(true, ItemDetailsPolicy.isCurrentLocationRequest("company-a", "session-a", "company-a", "session-a"))
        assertEquals(false, ItemDetailsPolicy.isCurrentLocationRequest("company-a", "session-a", "company-b", "session-b"))
        assertEquals(false, ItemDetailsPolicy.isCurrentLocationRequest(null, "session-a", null, "session-a"))
        assertEquals(false, ItemDetailsPolicy.isCurrentLocationRequest("company-a", null, "company-a", null))
        assertEquals(false, ItemDetailsPolicy.isCurrentLocationRequest(" ", "session-a", " ", "session-a"))
    }

    @Test fun locationChangeRequiresAReadableEmptySalesQueue() {
        assertEquals(ItemDetailsPolicy.LocationChangeState.CLEAR, ItemDetailsPolicy.locationChangeState(0))
        assertEquals(ItemDetailsPolicy.LocationChangeState.PENDING_SALES, ItemDetailsPolicy.locationChangeState(1))
        assertEquals(ItemDetailsPolicy.LocationChangeState.UNAVAILABLE, ItemDetailsPolicy.locationChangeState(null))
        assertEquals(ItemDetailsPolicy.LocationChangeState.UNAVAILABLE, ItemDetailsPolicy.locationChangeState(-1))
    }

    @Test fun photoUploadScopeIsInvalidatedByCompanyOrSessionSwitch() {
        assertEquals(true, ItemDetailsPolicy.isCurrentScopedRequest("company-a", "session-a", "company-a", "session-a"))
        assertEquals(false, ItemDetailsPolicy.isCurrentScopedRequest("company-a", "session-a", "company-b", "session-b"))
        assertEquals(false, ItemDetailsPolicy.isCurrentScopedRequest(null, "session-a", null, "session-a"))
        assertEquals(false, ItemDetailsPolicy.isCurrentScopedRequest("company-a", null, "company-a", null))
    }
}
