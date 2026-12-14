package com.example.pos

import com.example.pos.ui.shell.OrderDraftPolicy
import com.example.pos.ui.shell.OrderLineDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrderDraftPolicyTest {
    @Test fun parsesExactMilliQuantitiesAndPaise() {
        assertEquals(1_333L, OrderDraftPolicy.quantityMilli("1.333"))
        assertNull(OrderDraftPolicy.quantityMilli("1.0001"))
        assertNull(OrderDraftPolicy.quantityMilli("0"))
        assertEquals(12_345L, OrderDraftPolicy.unitPricePaise("123.45"))
        assertNull(OrderDraftPolicy.unitPricePaise("1.001"))
        assertNull(OrderDraftPolicy.unitPricePaise("-1"))
    }

    @Test fun validatesPartyTypeDatesAndNonEmptyLines() {
        val line = OrderLineDraft("item-1", 1_000, 101)
        assertEquals("sale", OrderDraftPolicy.validate("sale", 1, "customer", "2026-12-08", null, listOf(line))?.orderType)
        assertNull(OrderDraftPolicy.validate("sale", 1, "supplier", "2026-12-08", null, listOf(line)))
        assertNull(OrderDraftPolicy.validate("purchase", 1, "supplier", "2026-02-30", null, listOf(line)))
        assertNull(OrderDraftPolicy.validate("purchase", 1, "supplier", "2026-12-08", "2026-12-07", listOf(line)))
        assertNull(OrderDraftPolicy.validate("purchase", 1, "supplier", "2026-12-08", null, emptyList()))
    }

    @Test fun estimatesAndProformasAreSaleSideNonPostingDrafts() {
        val line = OrderLineDraft("item-1", 1_000, 101)
        for (kind in listOf("estimate", "proforma_invoice")) {
            val draft = OrderDraftPolicy.validate(
                "sale", 1, "customer", "2026-12-08", null, listOf(line), documentKind = kind,
            )
            assertEquals("sale", draft?.orderType)
            assertEquals(kind, draft?.documentKind)
        }
        assertNull(OrderDraftPolicy.validate(
            "purchase", 1, "supplier", "2026-12-08", null, listOf(line), documentKind = "estimate",
        ))
        assertNull(OrderDraftPolicy.validate(
            "sale", 1, "customer", "2026-12-08", null, listOf(line), documentKind = "delivery_challan",
        ))
    }
}
