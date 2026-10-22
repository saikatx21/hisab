package com.example.pos

import com.example.pos.stock.StockAdjustPolicy
import com.example.pos.stock.StockAdjustPolicy.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StockAdjustPolicyTest {

    @Test fun reasonsMatchTheServerSets() {
        assertEquals(listOf("found", "recount_up", "production_in"), StockAdjustPolicy.reasonsFor(Direction.IN))
        assertEquals(listOf("recount_down", "shrinkage"), StockAdjustPolicy.reasonsFor(Direction.OUT))
    }

    @Test fun validInRequestPasses() {
        assertNull(StockAdjustPolicy.validate("espresso", Direction.IN, 5, "found", 1000))
    }

    @Test fun validOutRequestPassesWithoutCost() {
        assertNull(StockAdjustPolicy.validate("espresso", Direction.OUT, 2, "shrinkage", null))
    }

    @Test fun rejectsBadInputs() {
        assertTrue(StockAdjustPolicy.validate("", Direction.IN, 5, "found", 1000) != null)      // no item
        assertTrue(StockAdjustPolicy.validate("x", Direction.IN, 0, "found", 1000) != null)     // qty 0
        assertTrue(StockAdjustPolicy.validate("x", Direction.IN, 5, "shrinkage", 1000) != null) // wrong reason for IN
        assertTrue(StockAdjustPolicy.validate("x", Direction.IN, 5, "found", null) != null)     // IN needs cost
        assertTrue(StockAdjustPolicy.validate("x", Direction.OUT, 5, "found", null) != null)    // wrong reason for OUT
    }

    @Test fun inBodyIncludesCostOutBodyDoesNot() {
        val inBody = StockAdjustPolicy.requestBody("esp", Direction.IN, 5, "found", 1000, "ref-1")
        assertTrue(inBody.contains("\"direction\":\"in\""))
        assertTrue(inBody.contains("\"cost_paise\":1000"))
        assertTrue(inBody.contains("\"client_ref\":\"ref-1\""))

        val outBody = StockAdjustPolicy.requestBody("esp", Direction.OUT, 2, "shrinkage", null, "ref-2")
        assertTrue(outBody.contains("\"direction\":\"out\""))
        assertTrue(!outBody.contains("cost_paise"))
    }

    @Test fun bodyEscapesStrings() {
        val body = StockAdjustPolicy.requestBody("a\"b", Direction.IN, 1, "found", 0, "r", "line\nbreak")
        assertTrue(body.contains("a\\\"b"))
        assertTrue(body.contains("line\\nbreak"))
    }
}
