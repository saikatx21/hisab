package com.example.pos

import com.example.pos.stock.StockItemExportPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class StockItemExportPolicyTest {
    @Test fun `writes the expected import-compatible columns and values`() {
        assertEquals(
            "\"Unique ID\",\"Item Name\",\"Sale Price\",\"Purchase Price\",\"Item Stock Qty\",\"Item Stock Value\",\"Item Category\"\n" +
                "\"hisab-1\",\"Tea, Assam\",\"12.50\",\"9.25\",\"3.125\",\"28.91\",\"Beverages\"\n",
            StockItemExportPolicy.csv(listOf(StockItemExportPolicy.Item(
                id = "hisab-1", name = "Tea, Assam", salePricePaise = 1250,
                purchasePricePaise = 925, stockQuantity = "3.125",
                stockValuePaise = 2891, category = "Beverages",
            ))),
        )
    }

    @Test fun `quotes spreadsheet punctuation and keeps absent purchase price blank`() {
        assertEquals(
            "\"Unique ID\",\"Item Name\",\"Sale Price\",\"Purchase Price\",\"Item Stock Qty\",\"Item Stock Value\",\"Item Category\"\n" +
                "\"id\",\"A \"\"quoted\"\" item\",\"0.00\",\"\",\"0\",\"0.00\",\"general\"\n",
            StockItemExportPolicy.csv(listOf(StockItemExportPolicy.Item(
                id = "id", name = "A \"quoted\" item", salePricePaise = 0,
                purchasePricePaise = null, stockQuantity = "0.000",
                stockValuePaise = 0, category = "general",
            ))),
        )
    }
}
