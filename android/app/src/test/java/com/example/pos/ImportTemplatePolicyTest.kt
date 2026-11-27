package com.example.pos

import com.example.pos.ui.shell.ImportTemplatePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportTemplatePolicyTest {
    @Test fun `party template includes customer and supplier type column`() {
        assertEquals(
            "Name*,Dr/Cr,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy),Shipping Address\r\n",
            ImportTemplatePolicy.parties(),
        )
    }

    @Test fun `item import and reconciliation use the unified seven column layout`() {
        assertEquals(
            "Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category\r\n",
            ImportTemplatePolicy.stockReconciliation(),
        )
        assertEquals(
            "Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category\r\n",
            ImportTemplatePolicy.items(),
        )
    }

    @Test fun `stock addition template uses worker accepted headers`() {
        assertEquals("product_id,qty,cost_paise\r\n", ImportTemplatePolicy.stockAddition())
    }
}
