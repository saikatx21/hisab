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

    @Test fun `item and reconciliation templates match the sample workbook layout and include Product ID`() {
        assertEquals(
            "Product ID,Item Code,Item Name,HSN,Sale Price,Purchase Price,Discount Type,Sale Discount,Opening Stock Quantity,Minimum Stock Quantity,Item Location,Tax Rate,Tax Inclusive\r\n",
            ImportTemplatePolicy.stockReconciliation(),
        )
        assertEquals(
            "Product ID,Item Code,Item Name,HSN,Sale Price,Purchase Price,Discount Type,Sale Discount,Opening Stock Quantity,Minimum Stock Quantity,Item Location,Tax Rate,Tax Inclusive\r\n",
            ImportTemplatePolicy.items(),
        )
    }

    @Test fun `stock addition template uses worker accepted headers`() {
        assertEquals("product_id,qty,cost_paise\r\n", ImportTemplatePolicy.stockAddition())
    }
}
