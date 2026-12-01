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
}
