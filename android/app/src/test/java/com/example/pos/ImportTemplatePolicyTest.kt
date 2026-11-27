package com.example.pos

import com.example.pos.ui.shell.ImportTemplatePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportTemplatePolicyTest {
    @Test fun `party template includes customer and supplier type column`() {
        assertEquals(
            "Name*,Party Type,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy),Shipping Address\r\n",
            ImportTemplatePolicy.parties(),
        )
    }

    @Test fun `stock templates use the worker accepted headers`() {
        assertEquals(
            "Item Code,Item Name,Actual Quantity,Purchase Price,Count Date\r\n",
            ImportTemplatePolicy.stockReconciliation(),
        )
        assertEquals("product_id,qty,cost_paise\r\n", ImportTemplatePolicy.stockAddition())
    }
}
