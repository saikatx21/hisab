package com.example.pos

import com.example.pos.stock.StockItemExportLoadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StockItemExportLoadPolicyTest {
    @Test fun `keeps a successful export payload`() = runBlocking {
        assertEquals("csv", StockItemExportLoadPolicy.load { "csv" })
    }

    @Test fun `maps an ordinary fetch failure to the export error state`() = runBlocking {
        assertNull(StockItemExportLoadPolicy.load { throw IllegalStateException("offline") })
    }

    @Test fun `preserves an unavailable response for the export error state`() = runBlocking {
        assertNull(StockItemExportLoadPolicy.load { null })
    }

    @Test fun `propagates lifecycle cancellation`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            StockItemExportLoadPolicy.load { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
